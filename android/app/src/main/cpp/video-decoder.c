// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include "video-decoder.h"
#include "video-pacing-policy.h"
#include "video-annexb-config.h"
#include <chiaki/awayjitter.h>
#include <chiaki/beta49_recovery.h>
#include <sched.h>
#ifdef __ANDROID__
#include <sys/resource.h>
#include <android/data_space.h>
#include <android/native_window.h>
#endif

#include <jni.h>

#include <media/NdkMediaCodec.h>
#include <media/NdkMediaFormat.h>
#include <android/native_window_jni.h>

#include <string.h>
#include <unistd.h>
#include <stdlib.h>
#include <stdio.h>
#include <chiaki/time.h>

static bool nixani_low_latency = true;
static unsigned away_jitter_frames = 0;
static unsigned pacing_mode = 0;

void android_chiaki_video_decoder_set_away_jitter(unsigned frames)
{
	__atomic_store_n(&away_jitter_frames, frames > 2 ? 2u : frames, __ATOMIC_RELAXED);
}
#ifdef __ANDROID__


JNIEXPORT void JNICALL Java_com_hdrdualcontroller_app_session_StreamSession_setPacingMode(
        JNIEnv *env, jobject self, jint mode)
{
    (void)env;
    (void)self;
    __atomic_store_n(&pacing_mode, mode >= 0 && mode <= 3 ? (unsigned)mode : 0u, __ATOMIC_RELAXED);
}

#endif
void android_chiaki_set_low_latency(bool enabled)
{
	__atomic_store_n(&nixani_low_latency, enabled, __ATOMIC_RELAXED);
}

bool android_chiaki_low_latency(void)
{
	return __atomic_load_n(&nixani_low_latency, __ATOMIC_RELAXED);
}

static int lat_cmp_u32(const void *a, const void *b)
{
	uint32_t x = *(const uint32_t *)a, y = *(const uint32_t *)b;
	return x < y ? -1 : (x > y ? 1 : 0);
}

/** Decode age: timestamp immediately before the final input queue call to the matching successful
 * output dequeue, before release/pacing. Includes codec queue/worker scheduling, not display scanout. */
static void decode_live_reset(AndroidChiakiVideoDecoder *decoder)
{
    decoder->startup_first_release_us = 0;
    decoder->startup_decode_count = decoder->startup_decode_max_us = 0;
    decoder->recent_decode_count = decoder->recent_decode_cursor = 0;
    decoder->recent_decode_sum_us = 0;
    __atomic_store_n(&decoder->recent_decode_avg_us, 0, __ATOMIC_RELAXED);
    __atomic_store_n(&decoder->recent_decode_published_count, 0, __ATOMIC_RELAXED);
    __atomic_store_n(&decoder->recent_decode_at_us, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&decoder->hdr_output_state, 0, __ATOMIC_RELAXED);
}
static void hdr_surface_hint(AndroidChiakiVideoDecoder *decoder, ANativeWindow *window)
{
#ifdef __ANDROID__
    if(window && chiaki_codec_is_hdr(decoder->target_codec)) {
        int32_t result = ANativeWindow_setBuffersDataSpace(window, ADATASPACE_BT2020_ITU_PQ);
        CHIAKI_LOGI(decoder->log, "HDR10 surface: BT2020/PQ limited dataspace request result=%d (0=accepted; physical display HDR not verified)", (int)result);
    }
#else
    (void)decoder; (void)window;
#endif
}
static void lat_record(AndroidChiakiVideoDecoder *decoder, int64_t pts, uint64_t now_us)
{
	size_t idx = (size_t)pts & 255;
	if(pts >= 0 && decoder->submit_pts[idx] == (uint64_t)pts && decoder->submit_us[idx] && now_us >= decoder->submit_us[idx])
	{
		uint64_t age = now_us - decoder->submit_us[idx];
        uint32_t sample = age > UINT32_MAX ? UINT32_MAX : (uint32_t)age;
        if(!decoder->startup_first_release_us || decoder->submit_us[idx] <= decoder->startup_first_release_us) {
            if(!decoder->startup_decode_count)
                CHIAKI_LOGI(decoder->log, "Video startup first decode: %.1f ms (excluded from steady decode statistics)", sample / 1000.0);
            decoder->startup_decode_count++;
            if(sample > decoder->startup_decode_max_us) decoder->startup_decode_max_us = sample;
            decoder->lat_total_frames++;
            return;
        }
        if(decoder->lat_count < 1024)
            decoder->lat_us[decoder->lat_count++] = sample;
        uint32_t slot = decoder->recent_decode_cursor;
        if(decoder->recent_decode_count == 60) decoder->recent_decode_sum_us -= decoder->recent_decode_us[slot];
        else decoder->recent_decode_count++;
        decoder->recent_decode_us[slot] = sample;
        decoder->recent_decode_sum_us += sample;
        decoder->recent_decode_cursor = (slot + 1) % 60;
        __atomic_store_n(&decoder->recent_decode_avg_us, (uint32_t)(decoder->recent_decode_sum_us / decoder->recent_decode_count), __ATOMIC_RELAXED);
        __atomic_store_n(&decoder->recent_decode_published_count, decoder->recent_decode_count, __ATOMIC_RELAXED);
        __atomic_store_n(&decoder->recent_decode_at_us, now_us, __ATOMIC_RELEASE);
	}
	decoder->lat_total_frames++;
}

static void lat_report(AndroidChiakiVideoDecoder *decoder, uint64_t now_us, bool force)
{
	if(decoder->lat_report_us == 0)
		decoder->lat_report_us = now_us;
	if(!force && now_us - decoder->lat_report_us < 5000000)
		return;
	if(decoder->startup_decode_count) {
        CHIAKI_LOGI(decoder->log, "Video startup decode: %u samples, max %.1f ms (excluded from steady statistics)",
            decoder->startup_decode_count, decoder->startup_decode_max_us / 1000.0);
        decoder->startup_decode_count = decoder->startup_decode_max_us = 0;
    }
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
		CHIAKI_LOGI(decoder->log, "Latency: decode (input queued -> output dequeued): avg %.1f ms, p95 %.1f ms, max %.1f ms over %u frames, %u late frame(s) dropped (low latency mode %s)",
			(double)sum / decoder->lat_count / 1000.0, p95 / 1000.0, max / 1000.0, (unsigned)decoder->lat_count,
			(unsigned)decoder->lat_dropped, android_chiaki_low_latency() ? "on" : "off");
	}
	if(decoder->gap_count > 0)
	{
		qsort(decoder->release_gaps_us, decoder->gap_count, sizeof(uint32_t), lat_cmp_u32);
		uint32_t max_gap = decoder->release_gaps_us[decoder->gap_count - 1];
		uint32_t low1 = video_pacing_low1_millifps(decoder->release_gaps_us, decoder->gap_count);
		__atomic_store_n(&decoder->release_gap_max_us, max_gap, __ATOMIC_RELAXED);
		__atomic_store_n(&decoder->release_low1_millifps, low1, __ATOMIC_RELAXED);
		CHIAKI_LOGI(decoder->log, "Pacing: surface release gaps %u, max %.2f ms, slowest 1%% cadence %.2f fps, stutter gaps total %llu (not display presentation)",
			decoder->gap_count, max_gap / 1000.0, low1 / 1000.0,
			(unsigned long long)__atomic_load_n(&decoder->release_stutters, __ATOMIC_RELAXED));
	}
	__atomic_store_n(&decoder->pipeline_max_us, decoder->pipeline_max_window_us, __ATOMIC_RELAXED);
	if(decoder->startup_gaps.count >= 100)
        CHIAKI_LOGI(decoder->log, "Pacing: startup release cadence samples=%llu low1_millifps=%u (first two seconds of release, not display presentation)",
            (unsigned long long)decoder->startup_gaps.count, video_gap_histogram_low(&decoder->startup_gaps, 100));
    else if(force) CHIAKI_LOGI(decoder->log, "Pacing: startup release cadence unavailable (insufficient samples=%llu)", (unsigned long long)decoder->startup_gaps.count);
    if(decoder->session_gaps.count >= 100 && (decoder->gap_count || force))
        CHIAKI_LOGI(decoder->log, "Pacing: session release cadence samples=%llu low1_millifps=%u low01_millifps=%u (histogram estimate, not display presentation)",
            (unsigned long long)decoder->session_gaps.count,
            video_gap_histogram_low(&decoder->session_gaps, 100),
            video_gap_histogram_low(&decoder->session_gaps, 1000));
    else if(force) CHIAKI_LOGI(decoder->log, "Pacing: steady release cadence unavailable (insufficient samples=%llu)", (unsigned long long)decoder->session_gaps.count);
	if(!decoder->gap_count)
	{
		__atomic_store_n(&decoder->release_gap_max_us, 0, __ATOMIC_RELAXED);
		__atomic_store_n(&decoder->release_low1_millifps, 0, __ATOMIC_RELAXED);
	}
	decoder->pipeline_max_window_us = 0;
	decoder->gap_count = 0;
	decoder->lat_count = 0;
	decoder->lat_dropped = 0;
	decoder->lat_report_us = now_us;
}

#define INPUT_BUFFER_TIMEOUT_US 0
#define INPUT_RETRY_SLEEP_US 0
#define PENDING_INPUT_MAX 24
_Static_assert(PENDING_INPUT_MAX <= 24, "pending input arrays in video-decoder.h are smaller than PENDING_INPUT_MAX");
#define OUTPUT_POLL_SLEEP_US 1000 // Poll without blocking input or surface changes under codec_mutex.

#ifndef AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG
#define AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG 2
#endif

/** Queue cached parameter sets with BUFFER_FLAG_CODEC_CONFIG. Caller holds codec_mutex. */
static bool replay_codec_config_locked(AndroidChiakiVideoDecoder *decoder)
{
	uint8_t config[sizeof(decoder->codec_config)];
    chiaki_mutex_lock(&decoder->pending_mutex);
    size_t config_size = decoder->codec_config_size;
    memcpy(config, decoder->codec_config, config_size);
    chiaki_mutex_unlock(&decoder->pending_mutex);
    if(!decoder->codec || config_size == 0)
		return config_size == 0;
	ssize_t index = AMediaCodec_dequeueInputBuffer(decoder->codec, 10000);
	if(index < 0)
	{
		CHIAKI_LOGW(decoder->log, "Video decoder: no input buffer to replay cached codec config (%zu bytes)", config_size);
		return false;
	}
	size_t cap = 0;
	uint8_t *dst = AMediaCodec_getInputBuffer(decoder->codec, (size_t)index, &cap);
	if(!dst || cap < config_size)
	{
		CHIAKI_LOGE(decoder->log, "Video decoder: input buffer too small for cached codec config (%zu > %zu)", config_size, cap);
		// Return the acquired slot; otherwise startup permanently loses an input buffer.
		AMediaCodec_queueInputBuffer(decoder->codec, (size_t)index, 0, 0, 0, 0);
		return false;
	}
	memcpy(dst, config, config_size);
	media_status_t queued = AMediaCodec_queueInputBuffer(decoder->codec, (size_t)index, 0, config_size, 0, AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG);
	if(queued != AMEDIA_OK)
	{
		CHIAKI_LOGE(decoder->log, "Video decoder: failed to queue cached codec config: %d", (int)queued);
		return false;
	}
	CHIAKI_LOGI(decoder->log, "Video decoder: replayed cached codec config (%zu bytes) after decoder recreation", config_size);
	return true;
}

static void *android_chiaki_video_decoder_output_thread_func(void *user);

ChiakiErrorCode android_chiaki_video_decoder_init(AndroidChiakiVideoDecoder *decoder, ChiakiLog *log, int32_t target_width, int32_t target_height, ChiakiCodec codec, uint32_t fps)
{
	decoder->log = log;
	decoder->codec = NULL;
	decoder->output_codec = NULL;
	decoder->timestamp_cur = 0;
	decoder->codec_generation = 0;
	decoder->frames_decoded = 0;
	decoder->frames_surface_released = 0;
	__atomic_store_n(&decoder->codec_picture_released, false, __ATOMIC_RELAXED);
	decoder->release_failures = 0;
	decoder->target_fps = fps >= 1 && fps <= 240 ? fps : 60;
	decoder->last_present_us = 0;
	decoder->last_release_us = 0;
	decoder->gap_count = 0;
	memset(&decoder->session_gaps, 0, sizeof(decoder->session_gaps));
    memset(&decoder->startup_gaps, 0, sizeof(decoder->startup_gaps));
    decoder->session_first_release_us = 0;
	decoder->release_stutters = 0;
	decoder->release_gap_max_us = 0;
	decoder->release_low1_millifps = 0;
	decoder->pipeline_max_window_us = 0;
	decoder->pipeline_max_us = 0;
	memset(decoder->sample_arrival_us, 0, sizeof(decoder->sample_arrival_us));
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
	decode_live_reset(decoder);
	decoder->nixani_out_width = 0;
	decoder->nixani_out_height = 0;
	decoder->codec_config_size = 0;
	decoder->codec_config_pending = false;
	memset(decoder->codec_config, 0, sizeof(decoder->codec_config));
	memset(decoder->pending_input, 0, sizeof(decoder->pending_input));
	memset(decoder->pending_input_size, 0, sizeof(decoder->pending_input_size));
	memset(decoder->pending_input_arrival_us, 0, sizeof(decoder->pending_input_arrival_us));
	decoder->pending_input_count = 0;
	decoder->pending_input_bytes = 0;
	decoder->pending_head_offset = 0;
	decoder->accepting_input = false;
	decoder->first_input_us = 0;
	decoder->pending_input_failed = false;
	memset(decoder->pending_input_flags, 0, sizeof(decoder->pending_input_flags));
	ChiakiErrorCode merr = chiaki_mutex_init(&decoder->lifecycle_mutex, false);
	if(merr != CHIAKI_ERR_SUCCESS)
		return merr;
	merr = chiaki_mutex_init(&decoder->codec_mutex, false);
	if(merr != CHIAKI_ERR_SUCCESS) {
        chiaki_mutex_fini(&decoder->lifecycle_mutex);
        return merr;
    }
    merr = chiaki_mutex_init(&decoder->pending_mutex, false);
    if(merr != CHIAKI_ERR_SUCCESS) {
        chiaki_mutex_fini(&decoder->codec_mutex);
        chiaki_mutex_fini(&decoder->lifecycle_mutex);
    }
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
    chiaki_mutex_lock(&decoder->pending_mutex);
    decoder->accepting_input = false;
	for(unsigned i = 0; i < decoder->pending_input_count; i++)
	{
		free(decoder->pending_input[i]);
		decoder->pending_input[i] = NULL;
	}
	decoder->pending_input_count = 0;
    decoder->pending_input_bytes = 0;
    decoder->pending_head_offset = 0;
	decoder->pending_input_failed = false;
    chiaki_mutex_unlock(&decoder->pending_mutex);
	decoder->last_present_us = 0;
	decoder->last_release_us = 0;
	memset(decoder->submit_us, 0, sizeof(decoder->submit_us));
	// Both input and output paths are now disabled. Never stop while an output
	// dequeue or activity notification may still be in flight.
	chiaki_mutex_unlock(&decoder->codec_mutex);
	chiaki_thread_join(&decoder->output_thread, NULL);
	decoder->output_codec = NULL;
    decode_live_reset(decoder);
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
	chiaki_mutex_fini(&decoder->pending_mutex);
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

bool android_chiaki_video_decoder_has_codec(AndroidChiakiVideoDecoder *decoder)
{
	if(!decoder)
		return false;
	chiaki_mutex_lock(&decoder->codec_mutex);
	bool present = decoder->codec != NULL;
	chiaki_mutex_unlock(&decoder->codec_mutex);
	return present;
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
			hdr_surface_hint(decoder, new_window);
            media_status_t result = AMediaCodec_setOutputSurface(decoder->codec, new_window);
			if(result == AMEDIA_OK)
			{
				if(decoder->window) ANativeWindow_release(decoder->window);
				decoder->window = new_window;
				decoder->last_present_us = 0;
				decoder->last_release_us = 0;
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

	hdr_surface_hint(decoder, decoder->window);
	const char *mime = chiaki_codec_is_h265(decoder->target_codec) ? "video/hevc" : "video/avc";
	CHIAKI_LOGI(decoder->log, "Initializing decoder with mime %s (codec %s)", mime, chiaki_codec_name(decoder->target_codec));

	// v50: prefer the dedicated Qualcomm component only in low-latency mode.
	// Every creation/configure/start failure falls back to platform selection.
	const bool low_latency = android_chiaki_low_latency();
	// DUALPLAY: pick a vendor component that exists on this SoC. Attempt 0 used a
	// Qualcomm-only name, so Exynos/Amlogic always failed the first create on resume.
	const char *preferred_name = chiaki_codec_is_h265(decoder->target_codec)
		? "c2.qti.hevc.decoder.low_latency" : "c2.qti.avc.decoder.low_latency";
	AMediaCodec *probe = AMediaCodec_createCodecByName(preferred_name);
	if(probe)
		AMediaCodec_delete(probe);
	else
		preferred_name = NULL; // named vendor codec is absent; attempt 0 uses the platform decoder
	unsigned attempt = (low_latency && preferred_name) ? 0 : 1;
	bool vendor_extras;
	char codec_name_buf[96] = { 0 };
create_codec:
	vendor_extras = attempt < 2;
	codec_name_buf[0] = '\0';
	decoder->codec = (attempt == 0 && preferred_name) ? AMediaCodec_createCodecByName(preferred_name) : AMediaCodec_createDecoderByType(mime);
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
	uint8_t config_snapshot[sizeof(decoder->codec_config)];
    chiaki_mutex_lock(&decoder->pending_mutex);
    size_t snapshot_size = decoder->codec_config_size;
    memcpy(config_snapshot, decoder->codec_config, snapshot_size);
    chiaki_mutex_unlock(&decoder->pending_mutex);
    if(snapshot_size > 0)
    {
        // DUALPLAY: prime a mid-stream decoder with the last VPS/SPS/PPS (csd-0). Some
		// Amlogic HEVC instances ignore in-band IDR slices until they have seen these.
		AMediaFormat_setBuffer(format, "csd-0", config_snapshot, snapshot_size);
		CHIAKI_LOGI(decoder->log, "Video decoder: configuring with cached codec config csd-0 (%zu bytes)", snapshot_size);
	}

	// DUALPLAY: baja latencia (docs/ARCHITECTURE.md 2.2). Claves en texto para no depender del API level del NDK;
	// un decoder que no las conozca las ignora.
	if(low_latency && attempt < 3)
	{
        // Apply hints to the named or platform low-latency attempt; omit on compatibility fallback.
        // Existing fallback attempts omit the hints if a decoder rejects them.
        if(attempt < 2)
        {
            AMediaFormat_setInt32(format, "max-width", decoder->target_width);
            AMediaFormat_setInt32(format, "max-height", decoder->target_height);
            if(decoder->target_fps) AMediaFormat_setInt32(format, "frame-rate", decoder->target_fps);
            CHIAKI_LOGI(decoder->log, "Latency: requested adaptive size envelope %dx%d at %u fps (decoder acceptance is not proof of adaptive playback)",
                decoder->target_width, decoder->target_height, decoder->target_fps);
        }
		AMediaFormat_setInt32(format, "low-latency", 1);
		AMediaFormat_setInt32(format, "priority", 0);
		if(strstr(codec_name_buf, "amlogic") == NULL && strstr(codec_name_buf, "Amlogic") == NULL)
			AMediaFormat_setInt32(format, "max-output-buffers", 2);
	}
	if(vendor_extras)
	{
		// NIXANI: Latency: vendor low-latency switches (unknown keys are ignored by other decoders), as used by other
		// game-streaming clients. Qualcomm (Snapdragon, c2.qti.*): no output reordering delay and full clocks;
		// Exynos (c2.exynos.*): same idea with its own key; operating-rate lets the decoder run as fast as it can
		// instead of pacing itself to the nominal frame rate.
		bool qti = strstr(codec_name_buf, ".qti.") != NULL || strncmp(codec_name_buf, "OMX.qcom", 8) == 0;
		bool exynos = strstr(codec_name_buf, "exynos") != NULL || strstr(codec_name_buf, "Exynos") != NULL;
		bool amlogic = strstr(codec_name_buf, "amlogic") != NULL || strstr(codec_name_buf, "Amlogic") != NULL;
		if(qti)
		{
			AMediaFormat_setInt32(format, "vendor.qti-ext-dec-low-latency.enable", 1);
			AMediaFormat_setInt32(format, "operating-rate", 32767);
		}
		else if(exynos)
		{
			AMediaFormat_setInt32(format, "vendor.rtc-ext-dec-low-latency.enable", 1);
			AMediaFormat_setInt32(format, "operating-rate", 32767);
		}
		else if(!amlogic)
			AMediaFormat_setInt32(format, "operating-rate", 120);
		// DUALPLAY: Amlogic rejects configure-time operating-rate and max-output-buffers.
		// Keep low-latency and apply the runtime parameter after start, matching a successful try 0.
		if(amlogic)
			CHIAKI_LOGI(decoder->log, "Latency: Amlogic decoder %s; configure without operating-rate or max-output-buffers", codec_name_buf);
		else
			CHIAKI_LOGI(decoder->log, "Latency: decoder %s configured with low-latency, priority 0 and %s vendor keys",
				codec_name_buf[0] ? codec_name_buf : "?", qti ? "Qualcomm" : (exynos ? "Exynos" : "generic operating-rate"));
	}
	if(chiaki_codec_is_hdr(decoder->target_codec))
	{
		// DUALPLAY: HDR10 = BT.2020 + PQ (SMPTE ST 2084) + rango limitado. Son pistas para el decoder; los valores
		// reales vienen en el VUI/SEI del stream HEVC Main10 de la PS5.
		// Main10 hint on normal attempts; compatibility attempt retains HDR color metadata but omits optional profile.
        if(attempt < 3) AMediaFormat_setInt32(format, "profile", 2); // HEVCProfileMain10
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
	__atomic_store_n(&decoder->codec_picture_released, false, __ATOMIC_RELEASE);
	decoder->last_present_us = 0;
	decoder->last_release_us = 0;
	ChiakiErrorCode err = chiaki_thread_create(&decoder->output_thread, android_chiaki_video_decoder_output_thread_func, decoder);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(decoder->log, "Failed to create output thread for AMediaCodec");
		decoder->output_codec = NULL;
		AMediaCodec_stop(decoder->codec);
		goto error_codec;
	}

	chiaki_mutex_lock(&decoder->pending_mutex);
    decoder->first_input_us = 0;
    decoder->codec_config_pending = decoder->codec_config_size > 0;
    bool cached = decoder->codec_config_pending;
    chiaki_mutex_unlock(&decoder->pending_mutex);
    if(cached) replay_codec_config_locked(decoder);
    chiaki_mutex_lock(&decoder->pending_mutex);
    decoder->accepting_input = true;
    chiaki_mutex_unlock(&decoder->pending_mutex);

	CHIAKI_LOGI(decoder->log, "Video decoder attach: codec created and started on the new surface%s",
		cached ? " (cached codec config will also precede the next picture)" : "");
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

// RX thread only admits complete access units. Codec APIs and codec_mutex are
// exclusively used by the decoder worker/lifecycle. No vendor call on RX.
static void enqueue_owned(AndroidChiakiVideoDecoder *d, uint8_t *data, size_t size,
        uint32_t flags, uint64_t arrival)
{
    unsigned i = d->pending_input_count++;
    d->pending_input[i] = data;
    d->pending_input_size[i] = size;
    d->pending_input_flags[i] = flags;
    d->pending_input_arrival_us[i] = arrival;
    d->pending_input_bytes += size;
}

bool android_chiaki_video_decoder_video_sample(uint8_t *buf, size_t buf_size, int32_t frames_lost, bool frame_recovered, void *user)
{
    (void)frames_lost; (void)frame_recovered;
    AndroidChiakiVideoDecoder *d = user;
    uint64_t arrival = chiaki_time_now_monotonic_us();
    if(__atomic_load_n(&d->stopping, __ATOMIC_ACQUIRE)) return true;
    if(!buf_size || buf_size > VIDEO_PENDING_BYTES_MAX) {
        __atomic_add_fetch(&d->input_rejected, 1, __ATOMIC_RELAXED);
        return false;
    }
    // Allocate/copy outside the queue lock. Worker never frees the caller's bytes.
    uint8_t *picture = malloc(buf_size);
    if(picture) memcpy(picture, buf, buf_size);
    // Parse the immutable sample once, outside the decoder FIFO lock. The
    // codec type is fixed at decoder initialization; commit cache under lock.
    uint8_t candidate[sizeof(d->codec_config)];
    size_t candidate_size = 0;
    bool sample_has_ps = video_collect_codec_config(chiaki_codec_is_h265(d->target_codec),
        buf, buf_size, candidate, sizeof(candidate), &candidate_size);
    bool accepted = false, reject = false;
    chiaki_mutex_lock(&d->pending_mutex);
    if(candidate_size) {
        memcpy(d->codec_config, candidate, candidate_size);
        d->codec_config_size = candidate_size;
    }
    if(__atomic_load_n(&d->stopping, __ATOMIC_ACQUIRE)) accepted = true;
    else if(d->accepting_input) {
        if(d->pending_input_failed) {
            d->pending_input_failed = false;
            d->codec_config_pending = d->codec_config_size > 0;
            reject = true;
        } else {
            if(!d->first_input_us) d->first_input_us = arrival;
            unsigned limit = video_pending_limit(__atomic_load_n(&d->codec_picture_released, __ATOMIC_ACQUIRE), arrival - d->first_input_us);
            size_t config_size = 0;
            if(d->codec_config_pending && d->codec_config_size && !sample_has_ps)
                config_size = d->codec_config_size;
            if(d->pending_input_count && d->pending_input_count + (config_size ? 2u : 1u) > limit) {
                uint64_t oldest = d->pending_input_arrival_us[0];
                uint64_t age = arrival >= oldest ? arrival - oldest : UINT64_MAX;
                limit = video_pending_transient_limit(limit, age, d->pending_input_bytes, buf_size);
            }
            if(picture && video_pending_admit(d->pending_input_count, limit, d->pending_input_bytes,
                       buf_size + config_size, config_size ? 2 : 1)) {
                uint8_t *config = config_size ? malloc(config_size) : NULL;
                if(!config_size || config) {
                    if(config) {
                        memcpy(config, d->codec_config, config_size);
                        enqueue_owned(d, config, config_size, AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG, arrival);
                    }
                    enqueue_owned(d, picture, buf_size, 0, arrival);
                    picture = NULL;
                    d->codec_config_pending = false;
                    accepted = true;
                }
            }
            reject = !accepted;
        }
    }
    unsigned queued = d->pending_input_count;
    size_t bytes = d->pending_input_bytes;
    chiaki_mutex_unlock(&d->pending_mutex);
    free(picture);
    if(reject) {
        uint64_t rejected = __atomic_add_fetch(&d->input_rejected, 1, __ATOMIC_RELAXED);
        if(video_ingress_log_rejection(rejected))
            CHIAKI_LOGW(d->log, "Video ingress rejected access unit: total=%llu queued=%u queued_bytes=%zu rejected_unit_bytes=%zu; receiver recovery required",
                (unsigned long long)rejected, queued, bytes, buf_size);
    }
    if(accepted && !__atomic_load_n(&d->stopping, __ATOMIC_ACQUIRE)) __atomic_add_fetch(&d->frames_submitted, 1, __ATOMIC_RELAXED);
    return accepted;
}

static bool codec_picture(const AMediaCodecBufferInfo *info)
{
	return info->size > 0 && !(info->flags & 2u); // BUFFER_FLAG_CODEC_CONFIG
}
static void release_picture(AndroidChiakiVideoDecoder *decoder, AMediaCodec *codec, ssize_t status, const AMediaCodecBufferInfo *info, bool render)
{
	bool picture = codec_picture(info);
	uint64_t now = chiaki_time_now_monotonic_us();
	if(picture)
	{
		__atomic_add_fetch(&decoder->frames_decoded, 1, __ATOMIC_RELAXED);
	}
	bool request_render = picture && render;
	media_status_t released;
#ifdef __ANDROID__
	uint64_t present = request_render && android_chiaki_low_latency()
		? video_present_us(now, decoder->last_present_us, decoder->last_release_us,
            decoder->target_fps, __atomic_load_n(&pacing_mode, __ATOMIC_RELAXED)) : now;
	unsigned hold = chiaki_beta49_recovery_enabled() ? __atomic_load_n(&away_jitter_frames, __ATOMIC_RELAXED) : 0;
	if(request_render && hold)
		present += chiaki_away_jitter_wait_us(hold, decoder->target_fps ? decoder->target_fps : 60);
	if(request_render && present > now)
		released = AMediaCodec_releaseOutputBufferAtTime(codec, (size_t)status, (int64_t)present * 1000);
	else
#endif
		released = AMediaCodec_releaseOutputBuffer(codec, (size_t)status, request_render);
#ifdef __ANDROID__
	if(request_render) decoder->last_present_us = released == AMEDIA_OK ? present : 0;
#endif
	if(released != AMEDIA_OK)
	{
		__atomic_add_fetch(&decoder->release_failures, 1, __ATOMIC_RELAXED);
		return;
	}
	if(!request_render) return;
	now = chiaki_time_now_monotonic_us();
	__atomic_add_fetch(&decoder->frames_surface_released, 1, __ATOMIC_RELAXED);
	__atomic_store_n(&decoder->codec_picture_released, true, __ATOMIC_RELEASE);
	if(decoder->last_release_us && now >= decoder->last_release_us)
	{
		uint64_t gap = now - decoder->last_release_us;
		if(gap > 0 && gap < UINT32_MAX) {
            uint32_t bounded_gap = (uint32_t)gap;
            if (decoder->session_first_release_us && decoder->last_release_us - decoder->session_first_release_us < 2000000) {
                video_gap_histogram_record(&decoder->startup_gaps, bounded_gap);
            } else {
                if(decoder->gap_count < 1024)
                    decoder->release_gaps_us[decoder->gap_count++] = bounded_gap;
                video_gap_histogram_record(&decoder->session_gaps, bounded_gap);
            }
        }
		if(gap < UINT32_MAX && video_pacing_stutter(gap, decoder->target_fps))
			__atomic_add_fetch(&decoder->release_stutters, 1, __ATOMIC_RELAXED);
	}
	if(!decoder->startup_first_release_us) decoder->startup_first_release_us = now;
    if(!decoder->session_first_release_us) decoder->session_first_release_us = now;
    decoder->last_release_us = now;
	size_t idx = (size_t)info->presentationTimeUs & 255;
	uint64_t arrived = decoder->sample_arrival_us[idx];
	if(info->presentationTimeUs >= 0 && decoder->submit_pts[idx] == (uint64_t)info->presentationTimeUs && arrived && now >= arrived)
	{
		uint64_t age = now - arrived;
		if(age > decoder->pipeline_max_window_us)
			decoder->pipeline_max_window_us = age > UINT32_MAX ? UINT32_MAX : (uint32_t)age;
	}
}
static void *android_chiaki_video_decoder_output_thread_func(void *user)
{
	AndroidChiakiVideoDecoder *decoder = user;
	AMediaCodec *codec = decoder->output_codec; // NIXANI v42: its own copy; codec is NULLed as soon as a detach starts
#ifdef __ANDROID__
	setpriority(PRIO_PROCESS, 0, -8);
#endif

	unsigned ready_burst = 0;
	bool pending_format_change = false;
	while(1)
	{
		// Serialize NDK codec API calls (including input dequeue, surface swap, and output).
		// A nonblocking output dequeue avoids holding the mutex across a long codec wait.
		chiaki_mutex_lock(&decoder->codec_mutex);
		if(decoder->shutdown_output)
		{
            lat_report(decoder, chiaki_time_now_monotonic_us(), true);
			chiaki_mutex_unlock(&decoder->codec_mutex);
			break;
		}
		// Bound work per pass so output release and receive/ACK traffic stay responsive.
		uint64_t drain_now = chiaki_time_now_monotonic_us();
        chiaki_mutex_lock(&decoder->pending_mutex);
        uint64_t first_input = decoder->first_input_us;
        unsigned queued = decoder->pending_input_count;
        bool pending = queued != 0;
        chiaki_mutex_unlock(&decoder->pending_mutex);
        uint64_t cold_age = first_input && drain_now >= first_input ? drain_now - first_input : 0;
        unsigned drain_limit = video_pending_burst_drain(video_pending_drain_limit(decoder->last_release_us != 0, cold_age), queued);
        // Amlogic may withhold input credits until output is released. Check for
        // available output before feeding another low-latency input batch.
        AMediaCodecBufferInfo info;
        bool output_checked = pending_format_change || (pending &&
            video_pacing_output_first(android_chiaki_low_latency(), cold_age));
        ssize_t status = AMEDIACODEC_INFO_TRY_AGAIN_LATER;
        if(output_checked)
            status = pending_format_change ? AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED : AMediaCodec_dequeueOutputBuffer(codec, &info, 0);
        pending_format_change = false;
        bool input_progress = false;
        for(unsigned drained = 0; status == AMEDIACODEC_INFO_TRY_AGAIN_LATER && drained < drain_limit && decoder->codec; ++drained)
        {
            chiaki_mutex_lock(&decoder->pending_mutex);
            if(!decoder->pending_input_count) {
                chiaki_mutex_unlock(&decoder->pending_mutex);
                break;
            }
            size_t pending_size = decoder->pending_input_size[0], codec_buf_size = 0;
            size_t offset = decoder->pending_head_offset;
            uint8_t *data = decoder->pending_input[0];
            uint64_t arrival = decoder->pending_input_arrival_us[0];
            uint32_t flags = decoder->pending_input_flags[0];
            chiaki_mutex_unlock(&decoder->pending_mutex);
            ssize_t pending_index = AMediaCodec_dequeueInputBuffer(decoder->codec, 0);
			if(pending_index < 0) break;
			uint8_t *codec_buf = AMediaCodec_getInputBuffer(decoder->codec, (size_t)pending_index, &codec_buf_size);
			bool config = (flags & AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG) != 0;
			size_t chunk = pending_size < codec_buf_size ? pending_size : codec_buf_size;
			bool ok = codec_buf && chunk > 0;
			if(ok) {
				memcpy(codec_buf, data + offset, chunk);
				if(!config) {
					size_t idx = (size_t)decoder->timestamp_cur & 255;
					decoder->submit_us[idx] = chiaki_time_now_monotonic_us();
					decoder->submit_pts[idx] = decoder->timestamp_cur;
					decoder->sample_arrival_us[idx] = arrival;
				}
				ok = AMediaCodec_queueInputBuffer(decoder->codec, (size_t)pending_index, 0, chunk,
					config ? 0 : decoder->timestamp_cur, flags | (chunk < pending_size ? 8u : 0u)) == AMEDIA_OK;
			} else {
				AMediaCodec_queueInputBuffer(decoder->codec, (size_t)pending_index, 0, 0, 0, 0);
			}
			chiaki_mutex_lock(&decoder->pending_mutex);
            if(!ok) {
				for(unsigned i=0;i<decoder->pending_input_count;i++) { free(decoder->pending_input[i]); decoder->pending_input[i]=NULL; }
				decoder->pending_input_count = 0;
				decoder->pending_input_failed = true;
                decoder->pending_input_bytes = 0;
                decoder->pending_head_offset = 0;
                chiaki_mutex_unlock(&decoder->pending_mutex);
				CHIAKI_LOGW(decoder->log, "Video pending FIFO submission failed; requesting recovery on next sample");
				break;
			}
			input_progress = true;
			if(chunk < pending_size) {
				decoder->pending_head_offset += chunk;
                decoder->pending_input_size[0] -= chunk;
                chiaki_mutex_unlock(&decoder->pending_mutex);
                continue;
			}
			if(!config) decoder->timestamp_cur++;
			decoder->pending_input_bytes -= pending_size + offset;
            decoder->pending_head_offset = 0;
            free(decoder->pending_input[0]);
			decoder->pending_input_count--;
			memmove(decoder->pending_input, decoder->pending_input + 1, decoder->pending_input_count * sizeof(decoder->pending_input[0]));
			memmove(decoder->pending_input_size, decoder->pending_input_size + 1, decoder->pending_input_count * sizeof(decoder->pending_input_size[0]));
			memmove(decoder->pending_input_arrival_us, decoder->pending_input_arrival_us + 1, decoder->pending_input_count * sizeof(decoder->pending_input_arrival_us[0]));
			memmove(decoder->pending_input_flags, decoder->pending_input_flags + 1, decoder->pending_input_count * sizeof(decoder->pending_input_flags[0]));
			decoder->pending_input[decoder->pending_input_count] = NULL;
            chiaki_mutex_unlock(&decoder->pending_mutex);
		}

		if(!output_checked || (status == AMEDIACODEC_INFO_TRY_AGAIN_LATER && input_progress))
            status = AMediaCodec_dequeueOutputBuffer(codec, &info, 0);
		if(status >= 0)
		{
            if(codec_picture(&info)) lat_record(decoder, info.presentationTimeUs, chiaki_time_now_monotonic_us());
			if(android_chiaki_low_latency() && decoder->last_release_us)
			{
				// v50: do not discard healthy frames merely because they arrived in a burst.
				// Only drain an older picture when its decode age exceeds two 60fps frame periods
				// and a newer output is actually ready. This is not a fixed two-frame queue.
				for(unsigned int drained = 0; drained < 2 && codec_picture(&info) && !(info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM); drained++)
				{
					size_t idx = (size_t)info.presentationTimeUs & 255;
					uint64_t now_us = chiaki_time_now_monotonic_us();
					if(info.presentationTimeUs < 0 || decoder->submit_pts[idx] != (uint64_t)info.presentationTimeUs
						|| !decoder->submit_us[idx] || now_us < decoder->submit_us[idx]
						|| !video_pacing_pipeline_old_for_mode(now_us - decoder->submit_us[idx],
							decoder->sample_arrival_us[idx] && now_us >= decoder->sample_arrival_us[idx] ? now_us - decoder->sample_arrival_us[idx] : 0,
							decoder->target_fps, __atomic_load_n(&pacing_mode, __ATOMIC_RELAXED)))
						break;
					AMediaCodecBufferInfo next;
					ssize_t next_status = AMediaCodec_dequeueOutputBuffer(codec, &next, 0);
					if(next_status < 0)
					{
						pending_format_change = next_status == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED;
						break;
					}
					if(codec_picture(&next)) lat_record(decoder, next.presentationTimeUs, chiaki_time_now_monotonic_us());
                    // Only replace a stale picture with a genuinely newer picture, never metadata or EOS.
					bool replace = codec_picture(&next) && !(next.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM)
						&& next.presentationTimeUs > info.presentationTimeUs;
					release_picture(decoder, codec, status, &info, !replace);
					if(replace)
					{
						decoder->lat_dropped++;
						__atomic_add_fetch(&decoder->lat_dropped_total, 1, __ATOMIC_RELAXED);
					}
					status = next_status;
					info = next;
					if(!replace) break;
				}
			}
			release_picture(decoder, codec, status, &info, true);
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
                __atomic_store_n(&decoder->hdr_output_state, standard == 6 && transfer == 6 ? 2 : 1, __ATOMIC_RELAXED);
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
                CHIAKI_LOGI(decoder->log, "HDR10 decoder output: requested=%d BT2020/PQ=%d (decoder metadata, not proof of HDMI signaling)", chiaki_codec_is_hdr(decoder->target_codec), standard == 6 && transfer == 6);
				AMediaFormat_delete(out);
			}
		}
		else
		{
			lat_report(decoder, chiaki_time_now_monotonic_us(), false);
		}
		chiaki_mutex_lock(&decoder->pending_mutex);
        pending = decoder->pending_input_count != 0;
        chiaki_mutex_unlock(&decoder->pending_mutex);
        uint32_t idle_poll_us = pending && android_chiaki_low_latency() ? 250u : OUTPUT_POLL_SLEEP_US;
		if(status == AMEDIACODEC_INFO_TRY_AGAIN_LATER && decoder->timestamp_cur > 0)
		{
			const uint64_t pts = decoder->timestamp_cur - 1;
			const size_t idx = (size_t)pts & 255;
			const uint64_t now_us = chiaki_time_now_monotonic_us();
			const uint64_t submitted = decoder->submit_us[idx];
			if(decoder->submit_pts[idx] == pts && submitted && now_us >= submitted && decoder->last_release_us < submitted)
				idle_poll_us = video_pacing_poll_us(android_chiaki_low_latency(), now_us - submitted, decoder->target_fps, pending);
		}
		chiaki_mutex_unlock(&decoder->codec_mutex);
		// Avoid a fixed 1 ms delay between ready pictures; yield after a bounded burst
		// so input and surface changes can proceed. Empty/error queues retain the idle sleep.
		if(status < 0)
		{
			ready_burst = 0;
			if(input_progress && status == AMEDIACODEC_INFO_TRY_AGAIN_LATER)
                sched_yield(); // real bounded progress; do not sleep before giving output a chance
            else
                usleep(idle_poll_us);
		}
		else if(++ready_burst >= 1)
		{
			ready_burst = 0;
			// Ready output does not need another fixed millisecond of delay.
			sched_yield();
		}
	}

	CHIAKI_LOGI(decoder->log, "Video Decoder Output Thread exiting");

	return NULL;
}
