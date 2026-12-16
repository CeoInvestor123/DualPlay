// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include "video-decoder.h"

#include <jni.h>

#include <media/NdkMediaCodec.h>
#include <media/NdkMediaFormat.h>
#include <android/native_window_jni.h>

#include <string.h>
#include <unistd.h>
#include <stdlib.h>
#include <stdio.h>
#include <chiaki/time.h>

static volatile bool nixani_low_latency = true;

void android_chiaki_set_low_latency(bool enabled)
{
	nixani_low_latency = enabled;
}

bool android_chiaki_low_latency(void)
{
	return nixani_low_latency;
}

static int lat_cmp_u32(const void *a, const void *b)
{
	uint32_t x = *(const uint32_t *)a, y = *(const uint32_t *)b;
	return x < y ? -1 : (x > y ? 1 : 0);
}

/** NIXANI: Latency: decode latency = time from the sample being queued into the codec to its output buffer being released. Every 5 s. */
static void lat_record(AndroidChiakiVideoDecoder *decoder, int64_t pts, uint64_t now_us)
{
	size_t idx = (size_t)pts & 255;
	if(pts >= 0 && decoder->submit_pts[idx] == (uint64_t)pts && decoder->submit_us[idx] && now_us >= decoder->submit_us[idx])
	{
		if(decoder->lat_count < 1024)
			decoder->lat_us[decoder->lat_count++] = (uint32_t)(now_us - decoder->submit_us[idx]);
	}
	decoder->lat_total_frames++;
}

static void lat_report(AndroidChiakiVideoDecoder *decoder, uint64_t now_us, bool force)
{
	if(decoder->lat_report_us == 0)
		decoder->lat_report_us = now_us;
	if(!force && now_us - decoder->lat_report_us < 5000000)
		return;
	if(decoder->lat_count > 0)
	{
		uint64_t sum = 0;
		for(uint32_t i = 0; i < decoder->lat_count; i++)
			sum += decoder->lat_us[i];
		qsort(decoder->lat_us, decoder->lat_count, sizeof(uint32_t), lat_cmp_u32);
		// NIXANI v36: keep the window's numbers for the status overlay
		{
			uint32_t i95 = (decoder->lat_count * 95) / 100 >= decoder->lat_count ? decoder->lat_count - 1 : (decoder->lat_count * 95) / 100;
			__atomic_store_n(&decoder->nixani_lat_avg_us, (uint32_t)(sum / decoder->lat_count), __ATOMIC_RELAXED);
			__atomic_store_n(&decoder->nixani_lat_p95_us, decoder->lat_us[i95], __ATOMIC_RELAXED);
		}
		uint32_t p95 = decoder->lat_us[(decoder->lat_count * 95) / 100 >= decoder->lat_count ? decoder->lat_count - 1 : (decoder->lat_count * 95) / 100];
		uint32_t max = decoder->lat_us[decoder->lat_count - 1];
		CHIAKI_LOGI(decoder->log, "Latency: decode (input queued -> output released): avg %.1f ms, p95 %.1f ms, max %.1f ms over %u frames, %u late frame(s) dropped (low latency mode %s)",
			(double)sum / decoder->lat_count / 1000.0, p95 / 1000.0, max / 1000.0, (unsigned)decoder->lat_count,
			(unsigned)decoder->lat_dropped, nixani_low_latency ? "on" : "off");
	}
	decoder->lat_count = 0;
	decoder->lat_dropped = 0;
	decoder->lat_report_us = now_us;
}

#define INPUT_BUFFER_TIMEOUT_US 10000
#define INPUT_RETRY_SLEEP_US 1000
#define OUTPUT_POLL_SLEEP_US 1000 // Poll without blocking input or surface changes under codec_mutex.

static void *android_chiaki_video_decoder_output_thread_func(void *user);

ChiakiErrorCode android_chiaki_video_decoder_init(AndroidChiakiVideoDecoder *decoder, ChiakiLog *log, int32_t target_width, int32_t target_height, ChiakiCodec codec)
{
	decoder->log = log;
	decoder->codec = NULL;
	decoder->output_codec = NULL;
	decoder->timestamp_cur = 0;
	decoder->codec_generation = 0;
	decoder->frames_decoded = 0;
	decoder->frames_submitted = 0;
	decoder->input_rejected = 0;
	decoder->target_width = target_width;
	decoder->target_height = target_height;
	decoder->target_codec = codec;
	decoder->shutdown_output = false;
	__atomic_store_n(&decoder->stopping, false, __ATOMIC_RELAXED);
	memset(decoder->submit_us, 0, sizeof(decoder->submit_us));
	memset(decoder->submit_pts, 0, sizeof(decoder->submit_pts));
	decoder->lat_count = 0;
	decoder->lat_report_us = 0;
	decoder->lat_dropped = 0;
	decoder->lat_dropped_total = 0;
	decoder->lat_total_frames = 0;
	decoder->nixani_lat_avg_us = 0;
	decoder->nixani_lat_p95_us = 0;
	decoder->nixani_out_width = 0;
	decoder->nixani_out_height = 0;
	ChiakiErrorCode merr = chiaki_mutex_init(&decoder->lifecycle_mutex, false);
	if(merr != CHIAKI_ERR_SUCCESS)
		return merr;
	merr = chiaki_mutex_init(&decoder->codec_mutex, false);
	if(merr != CHIAKI_ERR_SUCCESS)
		chiaki_mutex_fini(&decoder->lifecycle_mutex);
	return merr;
}

/**
 * NIXANI v42: stops and frees the codec. Called with lifecycle_mutex and codec_mutex HELD; returns with codec_mutex RELEASED
 * (lifecycle_mutex stays held by the caller).
 *
 * Root cause of the SIGABRT in ~MediaCodec (v40 log): the old version unlocked codec_mutex and then joined the output thread and
 * called AMediaCodec_delete(decoder->codec) while decoder->codec was still set. The input thread (video_sample, ~60 calls/s) takes
 * that mutex, saw a codec, and kept calling dequeueInputBuffer/getInputBuffer/queueInputBuffer on a stopped codec, concurrently with
 * (or after) the delete on the UI thread: use after free, which corrupts the heap and aborts in the MediaCodec destructor
 * (mediametrics::Item::~Item). The pause path (surface lost, set_surface(NULL)) is the only one that runs while frames keep arriving,
 * so it crashed only when a frame landed in that window.
 *
 * Now the codec pointer is taken out of the decoder under the lock first, so the input path sees "no decoder" from then on and can
 * never touch the codec again; only this function (and the output thread, which is joined before the delete) still use it.
 */
static void kill_decoder_locked(AndroidChiakiVideoDecoder *decoder)
{
	AMediaCodec *codec = decoder->codec;
	decoder->codec_generation++;
	ANativeWindow *window = decoder->window;
	decoder->codec = NULL;
	decoder->window = NULL;
	decoder->shutdown_output = true;
	// Both input and output paths are now disabled. Never stop while an output
	// dequeue or activity notification may still be in flight.
	chiaki_mutex_unlock(&decoder->codec_mutex);
	chiaki_thread_join(&decoder->output_thread, NULL);
	decoder->output_codec = NULL;
	AMediaCodec_stop(codec);
	AMediaCodec_delete(codec);
	if(window)
		ANativeWindow_release(window);
	chiaki_mutex_lock(&decoder->codec_mutex);
	decoder->shutdown_output = false;
	chiaki_mutex_unlock(&decoder->codec_mutex);
	CHIAKI_LOGI(decoder->log, "Video decoder detach: codec deleted, window released");
}

void android_chiaki_video_decoder_fini(AndroidChiakiVideoDecoder *decoder)
{
	chiaki_mutex_lock(&decoder->lifecycle_mutex);
	chiaki_mutex_lock(&decoder->codec_mutex);
	if(decoder->codec)
		kill_decoder_locked(decoder);
	else
		chiaki_mutex_unlock(&decoder->codec_mutex);
	chiaki_mutex_unlock(&decoder->lifecycle_mutex);
	chiaki_mutex_fini(&decoder->codec_mutex);
	chiaki_mutex_fini(&decoder->lifecycle_mutex);
}

static void set_surface_locked(AndroidChiakiVideoDecoder *decoder, JNIEnv *env, jobject surface);

void android_chiaki_video_decoder_set_surface(AndroidChiakiVideoDecoder *decoder, JNIEnv *env, jobject surface)
{
	chiaki_mutex_lock(&decoder->lifecycle_mutex); // NIXANI v42: one attach/detach at a time
	set_surface_locked(decoder, env, surface);
	chiaki_mutex_unlock(&decoder->lifecycle_mutex);
}

static void set_surface_locked(AndroidChiakiVideoDecoder *decoder, JNIEnv *env, jobject surface)
{
	chiaki_mutex_lock(&decoder->codec_mutex);

	if(!surface || __atomic_load_n(&decoder->stopping, __ATOMIC_ACQUIRE))
	{
		if(decoder->codec)
		{
			kill_decoder_locked(decoder); // releases the mutex
			CHIAKI_LOGI(decoder->log, "Decoder shut down after surface was removed");
		}
		else
			chiaki_mutex_unlock(&decoder->codec_mutex);
		return;
	}

	if(decoder->codec)
	{
#if __ANDROID_API__ >= 23
		CHIAKI_LOGI(decoder->log, "Video decoder already initialized, swapping surface");
		ANativeWindow *new_window = surface ? ANativeWindow_fromSurface(env, surface) : NULL;
		if(new_window == decoder->window && new_window)
		{
			ANativeWindow_release(new_window);
			goto beach;
		}
		if(new_window)
		{
			media_status_t result = AMediaCodec_setOutputSurface(decoder->codec, new_window);
			if(result == AMEDIA_OK)
			{
				if(decoder->window) ANativeWindow_release(decoder->window);
				decoder->window = new_window;
			}
			else
			{
				CHIAKI_LOGE(decoder->log, "Failed to swap decoder output surface: %d", (int)result);
				ANativeWindow_release(new_window);
			}
		}
#else
		CHIAKI_LOGE(decoder->log, "Video Decoder already initialized");
#endif
		goto beach;
	}

	decoder->window = ANativeWindow_fromSurface(env, surface);
	if(!decoder->window)
		goto beach;

	const char *mime = chiaki_codec_is_h265(decoder->target_codec) ? "video/hevc" : "video/avc";
	CHIAKI_LOGI(decoder->log, "Initializing decoder with mime %s (codec %s)", mime, chiaki_codec_name(decoder->target_codec));

	// v50: prefer the dedicated Qualcomm component only in low-latency mode.
	// Every creation/configure/start failure falls back to platform selection.
	const bool low_latency = android_chiaki_low_latency();
	const char *preferred_name = chiaki_codec_is_h265(decoder->target_codec)
		? "c2.qti.hevc.decoder.low_latency" : "c2.qti.avc.decoder.low_latency";
	unsigned attempt = low_latency ? 0 : 3;
	bool vendor_extras;
	char codec_name_buf[96] = { 0 };
create_codec:
	vendor_extras = attempt < 2;
	codec_name_buf[0] = '\0';
	decoder->codec = attempt == 0 ? AMediaCodec_createCodecByName(preferred_name) : AMediaCodec_createDecoderByType(mime);
	if(!decoder->codec)
	{
		CHIAKI_LOGW(decoder->log, "Decoder creation failed (attempt %u, mime %s)", attempt, mime);
		if(attempt < 3) { attempt++; goto create_codec; }
		goto error_surface;
	}
	{
		char *codec_name = NULL;
		if(AMediaCodec_getName(decoder->codec, &codec_name) == AMEDIA_OK && codec_name)
		{
			CHIAKI_LOGI(decoder->log, "Video decoder component: %s", codec_name);
			snprintf(codec_name_buf, sizeof(codec_name_buf), "%s", codec_name);
			AMediaCodec_releaseName(decoder->codec, codec_name);
		}
	}

	AMediaFormat *format = AMediaFormat_new();
	AMediaFormat_setString(format, AMEDIAFORMAT_KEY_MIME, mime);
	AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_WIDTH, decoder->target_width);
	AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_HEIGHT, decoder->target_height);

	// DUALPLAY: baja latencia (docs/ARCHITECTURE.md 2.2). Claves en texto para no depender del API level del NDK;
	// un decoder que no las conozca las ignora.
	if(low_latency && attempt < 3)
	{
		AMediaFormat_setInt32(format, "low-latency", 1);
		AMediaFormat_setInt32(format, "priority", 0);
	}
	if(vendor_extras)
	{
		// NIXANI: Latency: vendor low-latency switches (unknown keys are ignored by other decoders), as used by other
		// game-streaming clients. Qualcomm (Snapdragon, c2.qti.*): no output reordering delay and full clocks;
		// Exynos (c2.exynos.*): same idea with its own key; operating-rate lets the decoder run as fast as it can
		// instead of pacing itself to the nominal frame rate.
		bool qti = strstr(codec_name_buf, ".qti.") != NULL || strncmp(codec_name_buf, "OMX.qcom", 8) == 0;
		bool exynos = strstr(codec_name_buf, "exynos") != NULL || strstr(codec_name_buf, "Exynos") != NULL;
		if(qti)
		{
			AMediaFormat_setInt32(format, "vendor.qti-ext-dec-low-latency.enable", 1);
			AMediaFormat_setInt32(format, "operating-rate", 32767);
		}
		else if(exynos)
			AMediaFormat_setInt32(format, "vendor.rtc-ext-dec-low-latency.enable", 1);
		else
			AMediaFormat_setInt32(format, "operating-rate", 120);
		CHIAKI_LOGI(decoder->log, "Latency: decoder %s configured with low-latency, priority 0 and %s vendor keys",
			codec_name_buf[0] ? codec_name_buf : "?", qti ? "Qualcomm" : (exynos ? "Exynos" : "generic operating-rate"));
	}
	if(chiaki_codec_is_hdr(decoder->target_codec))
	{
		// DUALPLAY: HDR10 = BT.2020 + PQ (SMPTE ST 2084) + rango limitado. Son pistas para el decoder; los valores
		// reales vienen en el VUI/SEI del stream HEVC Main10 de la PS5.
		AMediaFormat_setInt32(format, "color-standard", 6); // MediaFormat.COLOR_STANDARD_BT2020
		AMediaFormat_setInt32(format, "color-transfer", 6); // MediaFormat.COLOR_TRANSFER_ST2084
		AMediaFormat_setInt32(format, "color-range", 2); // MediaFormat.COLOR_RANGE_LIMITED
	}

	media_status_t r = AMediaCodec_configure(decoder->codec, format, decoder->window, NULL, 0);
	if(r != AMEDIA_OK)
	{
		CHIAKI_LOGE(decoder->log, "AMediaCodec_configure() failed: %d", (int)r);
		AMediaFormat_delete(format);
		goto retry_codec;
	}

	r = AMediaCodec_start(decoder->codec);
	AMediaFormat_delete(format);
	if(r != AMEDIA_OK)
	{
		CHIAKI_LOGE(decoder->log, "AMediaCodec_start() failed: %d", (int)r);
		goto retry_codec;
	}

	if(low_latency && attempt < 3)
	{
		// Android 30+ standard runtime low-latency parameter. Rejection is nonfatal.
		AMediaFormat *params = AMediaFormat_new();
		if(params)
		{
			AMediaFormat_setInt32(params, "low-latency", 1);
			media_status_t applied = AMediaCodec_setParameters(decoder->codec, params);
			AMediaFormat_delete(params);
			CHIAKI_LOGI(decoder->log, "Decoder post-start low-latency request: %s (%d)",
				applied == AMEDIA_OK ? "accepted" : "not supported", (int)applied);
		}
	}
	CHIAKI_LOGI(decoder->log, "Decoder selected: %s (attempt %u; low latency requested %s)",
		codec_name_buf[0] ? codec_name_buf : "platform default", attempt, low_latency && attempt < 3 ? "yes" : "no");
	decoder->output_codec = decoder->codec;
	ChiakiErrorCode err = chiaki_thread_create(&decoder->output_thread, android_chiaki_video_decoder_output_thread_func, decoder);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(decoder->log, "Failed to create output thread for AMediaCodec");
		decoder->output_codec = NULL;
		AMediaCodec_stop(decoder->codec);
		goto error_codec;
	}

	CHIAKI_LOGI(decoder->log, "Video decoder attach: codec created and started on the new surface");
	goto beach;

retry_codec:
	if(attempt < 3)
	{
		AMediaCodec_delete(decoder->codec);
		decoder->codec = NULL;
		attempt++;
		CHIAKI_LOGW(decoder->log, "Retrying decoder with compatibility fallback %u", attempt);
		goto create_codec;
	}
error_codec:
	AMediaCodec_delete(decoder->codec);
	decoder->codec = NULL;

error_surface:
	ANativeWindow_release(decoder->window);
	decoder->window = NULL;

beach:
	chiaki_mutex_unlock(&decoder->codec_mutex);
}

bool android_chiaki_video_decoder_video_sample(uint8_t *buf, size_t buf_size, int32_t frames_lost, bool frame_recovered, void *user)
{
	bool r = true;
	AndroidChiakiVideoDecoder *decoder = user;
	if(__atomic_load_n(&decoder->stopping, __ATOMIC_ACQUIRE))
		return true; // intentional discard during permanent teardown
	chiaki_mutex_lock(&decoder->codec_mutex);
	if(__atomic_load_n(&decoder->stopping, __ATOMIC_ACQUIRE))
		goto beach;

	if(!decoder->codec)
	{
		// NIXANI v34: the decoder is stopped while the app is in the background (no surface); the session keeps running, so this
		// happens for every frame. Log the first one and then one per 600 frames (about 10 s).
		static unsigned int no_decoder_count = 0;
		if(no_decoder_count++ % 600 == 0)
			CHIAKI_LOGW(decoder->log, "Received video data, but there is no video decoder (no surface: app in the background); %u frames skipped so far", no_decoder_count - 1);
		goto beach;
	}

	__atomic_add_fetch(&decoder->frames_submitted, 1, __ATOMIC_RELAXED);
	while(buf_size > 0)
	{
		if(__atomic_load_n(&decoder->stopping, __ATOMIC_ACQUIRE))
			goto beach;
		// Do not hold codec_mutex during an input wait: the output thread must
		// release decoded buffers to free codec capacity. Revalidate after each yield.
		uint64_t generation = decoder->codec_generation;
		uint64_t start_us = chiaki_time_now_monotonic_us();
		ssize_t codec_buf_index = AMediaCodec_dequeueInputBuffer(decoder->codec, 0);
		for(unsigned int retry = 0; codec_buf_index == AMEDIACODEC_INFO_TRY_AGAIN_LATER && retry < 10
			&& chiaki_time_now_monotonic_us() - start_us < INPUT_BUFFER_TIMEOUT_US; retry++)
		{
			chiaki_mutex_unlock(&decoder->codec_mutex);
			usleep(INPUT_RETRY_SLEEP_US);
			chiaki_mutex_lock(&decoder->codec_mutex);
			if(!decoder->codec || decoder->codec_generation != generation || __atomic_load_n(&decoder->stopping, __ATOMIC_ACQUIRE))
				goto beach;
			codec_buf_index = AMediaCodec_dequeueInputBuffer(decoder->codec, 0);
		}
		if(codec_buf_index < 0)
		{
			if(__atomic_load_n(&decoder->stopping, __ATOMIC_ACQUIRE))
				goto beach;
			CHIAKI_LOGW(decoder->log, "Video decoder input buffer unavailable");
			r = false;
			goto beach;
		}

		size_t codec_buf_size;
		uint8_t *codec_buf = AMediaCodec_getInputBuffer(decoder->codec, (size_t)codec_buf_index, &codec_buf_size);
		if(!codec_buf || codec_buf_size == 0) // Do not spin forever on an empty input buffer.
		{
			CHIAKI_LOGE(decoder->log, "AMediaCodec_getInputBuffer() returned NULL");
			r = false;
			goto beach;
		}
		size_t codec_sample_size = buf_size;
		if(codec_sample_size > codec_buf_size)
		{
			//CHIAKI_LOGD(decoder->log, "Sample is bigger than buffer, splitting");
			codec_sample_size = codec_buf_size;
		}
		memcpy(codec_buf, buf, codec_sample_size);
		{
			// NIXANI: Latency: remember when this sample went in (looked up again by its timestamp when the output buffer is released)
			size_t lat_idx = (size_t)decoder->timestamp_cur & 255;
			decoder->submit_us[lat_idx] = chiaki_time_now_monotonic_us();
			decoder->submit_pts[lat_idx] = decoder->timestamp_cur;
		}
		// Buffer fragments of a single access unit must share a PTS and be flagged partial.
		bool partial = codec_sample_size < buf_size;
		const uint32_t partial_frame_flag = 8; // MediaCodec BUFFER_FLAG_PARTIAL_FRAME
		media_status_t queue_result = AMediaCodec_queueInputBuffer(decoder->codec, (size_t)codec_buf_index, 0, codec_sample_size, decoder->timestamp_cur, partial ? partial_frame_flag : 0);
		if(!partial) decoder->timestamp_cur++;
		if(queue_result != AMEDIA_OK)
		{
			CHIAKI_LOGE(decoder->log, "AMediaCodec_queueInputBuffer() failed: %d", (int)queue_result);
			r = false;
			goto beach;
		}
		buf += codec_sample_size;
		buf_size -= codec_sample_size;

	}

beach:
	if(!r) __atomic_add_fetch(&decoder->input_rejected, 1, __ATOMIC_RELAXED);
	chiaki_mutex_unlock(&decoder->codec_mutex);
	return r;
}

static void *android_chiaki_video_decoder_output_thread_func(void *user)
{
	AndroidChiakiVideoDecoder *decoder = user;
	AMediaCodec *codec = decoder->output_codec; // NIXANI v42: its own copy; codec is NULLed as soon as a detach starts

	while(1)
	{
		// Serialize NDK codec API calls (including input dequeue, surface swap, and output).
		// A nonblocking output dequeue avoids holding the mutex across a long codec wait.
		chiaki_mutex_lock(&decoder->codec_mutex);
		if(decoder->shutdown_output)
		{
			chiaki_mutex_unlock(&decoder->codec_mutex);
			break;
		}
		AMediaCodecBufferInfo info;
		ssize_t status = AMediaCodec_dequeueOutputBuffer(codec, &info, 0);
		if(status >= 0)
		{
			if(android_chiaki_low_latency())
			{
				// v50: do not discard healthy frames merely because they arrived in a burst.
				// Only drain an older picture when its decode age exceeds two 60fps frame periods
				// and a newer output is actually ready. This is not a fixed two-frame queue.
				for(unsigned int drained = 0; drained < 4 && info.size != 0 && !(info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM); drained++)
				{
					size_t idx = (size_t)info.presentationTimeUs & 255;
					uint64_t now_us = chiaki_time_now_monotonic_us();
					if(info.presentationTimeUs < 0 || decoder->submit_pts[idx] != (uint64_t)info.presentationTimeUs
						|| !decoder->submit_us[idx] || now_us < decoder->submit_us[idx]
						|| now_us - decoder->submit_us[idx] <= 33334)
						break;
					AMediaCodecBufferInfo next;
					ssize_t next_status = AMediaCodec_dequeueOutputBuffer(codec, &next, 0);
					if(next_status < 0)
						break;
					uint64_t t = chiaki_time_now_monotonic_us();
					lat_record(decoder, info.presentationTimeUs, t);
					AMediaCodec_releaseOutputBuffer(codec, (size_t)status, false);
					__atomic_add_fetch(&decoder->frames_decoded, 1, __ATOMIC_RELAXED);
					decoder->lat_dropped++;
					__atomic_add_fetch(&decoder->lat_dropped_total, 1, __ATOMIC_RELAXED);
					status = next_status;
					info = next;
				}
			}
			{
				uint64_t t = chiaki_time_now_monotonic_us();
				if(info.size != 0)
					lat_record(decoder, info.presentationTimeUs, t);
			}
			AMediaCodec_releaseOutputBuffer(codec, (size_t)status, info.size != 0);
			if(info.size != 0)
				__atomic_add_fetch(&decoder->frames_decoded, 1, __ATOMIC_RELAXED); // NIXANI: status overlay
			lat_report(decoder, chiaki_time_now_monotonic_us(), false);
			if(info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM)
			{
				CHIAKI_LOGI(decoder->log, "AMediaCodec reported EOS");
				chiaki_mutex_unlock(&decoder->codec_mutex);
				break;
			}
		}
		else if(status == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED)
		{
			// DUALPLAY: formato de salida real del decoder (color-standard 6 / color-transfer 6 = HDR10 activo).
			AMediaFormat *out = AMediaCodec_getOutputFormat(codec);
			if(out)
			{
				int32_t standard = -1, transfer = -1, range = -1, w = 0, h = 0;
				int32_t crop_l = -1, crop_r = -1, crop_t = -1, crop_b = -1;
				AMediaFormat_getInt32(out, "color-standard", &standard);
				AMediaFormat_getInt32(out, "color-transfer", &transfer);
				AMediaFormat_getInt32(out, "color-range", &range);
				AMediaFormat_getInt32(out, AMEDIAFORMAT_KEY_WIDTH, &w);
				AMediaFormat_getInt32(out, AMEDIAFORMAT_KEY_HEIGHT, &h);
				// NIXANI v36: the decoded picture size for the status overlay (the crop rectangle when the decoder reports one)
				{
					int32_t dw = w, dh = h;
					if(AMediaFormat_getInt32(out, "crop-left", &crop_l) && AMediaFormat_getInt32(out, "crop-right", &crop_r) && crop_r >= crop_l)
						dw = crop_r - crop_l + 1;
					if(AMediaFormat_getInt32(out, "crop-top", &crop_t) && AMediaFormat_getInt32(out, "crop-bottom", &crop_b) && crop_b >= crop_t)
						dh = crop_b - crop_t + 1;
					__atomic_store_n(&decoder->nixani_out_width, dw, __ATOMIC_RELAXED);
					__atomic_store_n(&decoder->nixani_out_height, dh, __ATOMIC_RELAXED);
				}
				CHIAKI_LOGI(decoder->log, "Video decoder output format: %dx%d color-standard=%d color-transfer=%d color-range=%d",
						(int)w, (int)h, (int)standard, (int)transfer, (int)range);
				AMediaFormat_delete(out);
			}
		}
		else
		{
			lat_report(decoder, chiaki_time_now_monotonic_us(), false);
		}
		chiaki_mutex_unlock(&decoder->codec_mutex);
		// Yield outside the lock, including during a decoder error or empty output queue.
		usleep(OUTPUT_POLL_SLEEP_US);
	}

	CHIAKI_LOGI(decoder->log, "Video Decoder Output Thread exiting");

	return NULL;
}
