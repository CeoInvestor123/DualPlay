// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include "audio-decoder.h"

#include <jni.h>

#include <media/NdkMediaCodec.h>
#include <media/NdkMediaFormat.h>

#include <string.h>
#include <unistd.h>
#include <chiaki/time.h>

#define INPUT_BUFFER_TIMEOUT_MS 4

static void *android_chiaki_audio_decoder_output_thread_func(void *user);
static void android_chiaki_audio_decoder_header(ChiakiAudioHeader *header, void *user);
static void android_chiaki_audio_decoder_frame(uint8_t *buf, size_t buf_size, void *user);
static void audio_decoder_configure(ChiakiAudioHeader *header, AndroidChiakiAudioDecoder *decoder);
static void audio_decoder_submit(uint8_t *buf, size_t buf_size, AndroidChiakiAudioDecoder *decoder, uint64_t arrived_us);
static void *audio_decoder_input_worker(void *user);

ChiakiErrorCode android_chiaki_audio_decoder_init(AndroidChiakiAudioDecoder *decoder, ChiakiLog *log)
{
	decoder->log = log;
	memset(&decoder->audio_header, 0, sizeof(decoder->audio_header));
	decoder->codec = NULL;
	decoder->timestamp_cur = 0;
	__atomic_store_n(&decoder->shutdown_output, false, __ATOMIC_RELEASE);

	decoder->cb_user = NULL;
	decoder->settings_cb = NULL;
	decoder->frame_cb = NULL;

	decoder->async_input = false;
    __atomic_store_n(&decoder->input_stop, false, __ATOMIC_RELEASE);
    decoder->input_header_pending = decoder->input_header_seen = false;
    memset(&decoder->input_queue, 0, sizeof(decoder->input_queue));
    decoder->input_max_wait_us = decoder->input_last_log_us = decoder->input_misses = decoder->input_busy_drops = 0;
    memset(decoder->trace, 0, sizeof(decoder->trace));
    decoder->trace_samples = decoder->trace_queue_sum_us = decoder->trace_codec_sum_us = decoder->trace_total_max_us = 0;
    ChiakiErrorCode err = chiaki_mutex_init(&decoder->codec_mutex, true);
    if(err != CHIAKI_ERR_SUCCESS) return err;
    err = chiaki_mutex_init(&decoder->input_mutex, false);
    if(err != CHIAKI_ERR_SUCCESS) goto fail_codec;
    err = chiaki_cond_init(&decoder->input_cond);
    if(err != CHIAKI_ERR_SUCCESS) goto fail_mutex;
    err = chiaki_thread_create(&decoder->input_thread, audio_decoder_input_worker, decoder);
    if(err != CHIAKI_ERR_SUCCESS) goto fail_cond;
    chiaki_thread_set_name(&decoder->input_thread, "Audio input");
    return CHIAKI_ERR_SUCCESS;
fail_cond:
    chiaki_cond_fini(&decoder->input_cond);
fail_mutex:
    chiaki_mutex_fini(&decoder->input_mutex);
fail_codec:
    chiaki_mutex_fini(&decoder->codec_mutex);
    return err;
}

void android_chiaki_audio_decoder_shutdown_codec(AndroidChiakiAudioDecoder *decoder)
{
	chiaki_mutex_lock(&decoder->codec_mutex);
	// NIXANI: bounded waits. The input wait used to be infinite (-1) and the output thread had no way out when the codec never
	// delivered the EOS buffer, so closing the app could hang on a decoder in an error state.
	__atomic_store_n(&decoder->shutdown_output, true, __ATOMIC_RELEASE);
	ssize_t codec_buf_index = AMediaCodec_dequeueInputBuffer(decoder->codec, 100000);
	if(codec_buf_index >= 0)
	{
		CHIAKI_LOGI(decoder->log, "Audio Decoder sending EOS buffer");
		AMediaCodec_queueInputBuffer(decoder->codec, (size_t)codec_buf_index, 0, 0, decoder->timestamp_cur++, AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
	}
	else
		CHIAKI_LOGE(decoder->log, "Failed to get input buffer for shutting down Audio Decoder!");
	chiaki_mutex_unlock(&decoder->codec_mutex);
	chiaki_thread_join(&decoder->output_thread, NULL);
	AMediaCodec_stop(decoder->codec);
	AMediaCodec_delete(decoder->codec);
	decoder->codec = NULL;
	__atomic_store_n(&decoder->shutdown_output, false, __ATOMIC_RELEASE);
}

void android_chiaki_audio_decoder_fini(AndroidChiakiAudioDecoder *decoder)
{
    // The session has stopped delivering sink callbacks. Discard pending work
    // and join before stopping the codec or freeing the PCM output.
    chiaki_mutex_lock(&decoder->input_mutex);
    __atomic_store_n(&decoder->input_stop, true, __ATOMIC_RELEASE);
    audio_input_queue_reset(&decoder->input_queue);
    chiaki_cond_signal(&decoder->input_cond);
    chiaki_mutex_unlock(&decoder->input_mutex);
    chiaki_thread_join(&decoder->input_thread, NULL);
    if(decoder->codec)
        android_chiaki_audio_decoder_shutdown_codec(decoder);
    chiaki_cond_fini(&decoder->input_cond);
    chiaki_mutex_fini(&decoder->input_mutex);
    chiaki_mutex_fini(&decoder->codec_mutex);
}

void android_chiaki_audio_decoder_get_sink(AndroidChiakiAudioDecoder *decoder, ChiakiAudioSink *sink)
{
	sink->user = decoder;
	sink->header_cb = android_chiaki_audio_decoder_header;
	sink->frame_cb = android_chiaki_audio_decoder_frame;
}

static void *android_chiaki_audio_decoder_output_thread_func(void *user)
{
	AndroidChiakiAudioDecoder *decoder = user;

	while(1)
	{
		AMediaCodecBufferInfo info;
		ssize_t codec_buf_index = AMediaCodec_dequeueOutputBuffer(decoder->codec, &info, 100000);
		if(codec_buf_index >= 0)
		{
			if(decoder->frame_cb)
			{
				size_t codec_buf_size;
				uint8_t *codec_buf = AMediaCodec_getOutputBuffer(decoder->codec, (size_t)codec_buf_index, &codec_buf_size);
				size_t samples_count = 0;
				if(codec_buf && info.offset >= 0 && info.size > 0 && (size_t)info.offset <= codec_buf_size && (size_t)info.size <= codec_buf_size - (size_t)info.offset)
				{
					codec_buf += info.offset;
					samples_count = info.size / sizeof(int16_t);
				}
				//CHIAKI_LOGD(decoder->log, "Got %llu samples => %f ms of audio", (unsigned long long)samples_count, 1000.0f * (float)(samples_count / 2) / (float)decoder->audio_header.rate);
				if(samples_count > 0) {
                    if(decoder->async_input && info.presentationTimeUs >= 0 && ((uint64_t)info.presentationTimeUs % 8u) == 0u) {
                        uint64_t pts = (uint64_t)info.presentationTimeUs;
                        size_t slot = (pts / 8u) % 64u;
                        uint64_t now = chiaki_time_now_monotonic_us();
                        chiaki_mutex_lock(&decoder->input_mutex);
                        if(decoder->trace[slot].arrived_us && decoder->trace[slot].pts == pts &&
                           now >= decoder->trace[slot].submitted_us && decoder->trace[slot].submitted_us >= decoder->trace[slot].arrived_us) {
                            uint64_t total = now - decoder->trace[slot].arrived_us;
                            ++decoder->trace_samples;
                            decoder->trace_queue_sum_us += decoder->trace[slot].submitted_us - decoder->trace[slot].arrived_us;
                            decoder->trace_codec_sum_us += now - decoder->trace[slot].submitted_us;
                            if(total > decoder->trace_total_max_us) decoder->trace_total_max_us = total;
                            decoder->trace[slot].arrived_us = 0;
                        }
                        chiaki_mutex_unlock(&decoder->input_mutex);
                    }
                    decoder->frame_cb((int16_t *)codec_buf, samples_count, decoder->cb_user);
                }
			}
			AMediaCodec_releaseOutputBuffer(decoder->codec, (size_t)codec_buf_index, false);
			if(info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM)
			{
				CHIAKI_LOGI(decoder->log, "AMediaCodec for Audio Decoder reported EOS");
				break;
			}
		}
		else if(codec_buf_index != AMEDIACODEC_INFO_TRY_AGAIN_LATER && codec_buf_index != AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED &&
				codec_buf_index != AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED)
		{
			// NIXANI: the codec reported an error; leave once shutdown was requested instead of spinning forever
			if(__atomic_load_n(&decoder->shutdown_output, __ATOMIC_ACQUIRE))
			{
				CHIAKI_LOGI(decoder->log, "Audio Decoder Output Thread detected shutdown after reported error");
				break;
			}
			usleep(2000);
		}
		else if(__atomic_load_n(&decoder->shutdown_output, __ATOMIC_ACQUIRE) && codec_buf_index == AMEDIACODEC_INFO_TRY_AGAIN_LATER)
		{
			CHIAKI_LOGI(decoder->log, "Audio Decoder Output Thread detected shutdown (no EOS received)");
			break;
		}
	}

	CHIAKI_LOGI(decoder->log, "Audio Decoder Output Thread exiting");

	return NULL;
}

static void audio_decoder_configure(ChiakiAudioHeader *header, AndroidChiakiAudioDecoder *decoder)
{
	chiaki_mutex_lock(&decoder->codec_mutex);
	memcpy(&decoder->audio_header, header, sizeof(decoder->audio_header));

	if(decoder->codec)
	{
		CHIAKI_LOGI(decoder->log, "Audio decoder already initialized, shutting down the old one");
		android_chiaki_audio_decoder_shutdown_codec(decoder);
	}

	const char *mime = "audio/opus";
	decoder->codec = AMediaCodec_createDecoderByType(mime);
	if(!decoder->codec)
	{
		CHIAKI_LOGE(decoder->log, "Failed to create AMediaCodec for mime type %s", mime);
		goto beach;
	}

	AMediaFormat *format = AMediaFormat_new();
	AMediaFormat_setString(format, AMEDIAFORMAT_KEY_MIME, mime);
	AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_CHANNEL_COUNT, header->channels);
	AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_SAMPLE_RATE, header->rate);
	// AMediaFormat_setInt32(format, AMEDIAFORMAT_KEY_PCM_ENCODING)

	media_status_t configured = AMediaCodec_configure(decoder->codec, format, NULL, NULL, 0);
	AMediaFormat_delete(format);
	if(configured != AMEDIA_OK || AMediaCodec_start(decoder->codec) != AMEDIA_OK)
	{
		CHIAKI_LOGE(decoder->log, "Audio decoder configure/start failed");
		AMediaCodec_delete(decoder->codec);
		decoder->codec = NULL;
		goto beach;
	}

	ChiakiErrorCode err = chiaki_thread_create(&decoder->output_thread, android_chiaki_audio_decoder_output_thread_func, decoder);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(decoder->log, "Failed to create output thread for AMediaCodec");
		AMediaCodec_delete(decoder->codec);
		decoder->codec = NULL;
		goto beach;
	}

	uint8_t opus_id_head[0x13];
	memcpy(opus_id_head, "OpusHead", 8);
	opus_id_head[0x8] = 1; // version
	opus_id_head[0x9] = header->channels;
	uint16_t pre_skip = 3840;
	opus_id_head[0xa] = (uint8_t)(pre_skip & 0xff);
	opus_id_head[0xb] = (uint8_t)(pre_skip >> 8);
	opus_id_head[0xc] = (uint8_t)(header->rate & 0xff);
	opus_id_head[0xd] = (uint8_t)((header->rate >> 0x8) & 0xff);
	opus_id_head[0xe] = (uint8_t)((header->rate >> 0x10) & 0xff);
	opus_id_head[0xf] = (uint8_t)(header->rate >> 0x18);
	uint16_t output_gain = 0;
	opus_id_head[0x10] = (uint8_t)(output_gain & 0xff);
	opus_id_head[0x11] = (uint8_t)(output_gain >> 8);
	opus_id_head[0x12] = 0; // channel map
	//AMediaFormat_setBuffer(format, AMEDIAFORMAT_KEY_CSD_0, opus_id_head, sizeof(opus_id_head));
	audio_decoder_submit(opus_id_head, sizeof(opus_id_head), decoder, 0);

	uint64_t pre_skip_ns = 0;
	uint8_t csd1[8] = { (uint8_t)(pre_skip_ns & 0xff), (uint8_t)((pre_skip_ns >> 0x8) & 0xff), (uint8_t)((pre_skip_ns >> 0x10) & 0xff), (uint8_t)((pre_skip_ns >> 0x18) & 0xff),
						(uint8_t)((pre_skip_ns >> 0x20) & 0xff), (uint8_t)((pre_skip_ns >> 0x28) & 0xff), (uint8_t)((pre_skip_ns >> 0x30) & 0xff), (uint8_t)(pre_skip_ns >> 0x38)};
	audio_decoder_submit(csd1, sizeof(csd1), decoder, 0);

	uint64_t pre_roll_ns = 0;
	uint8_t csd2[8] = { (uint8_t)(pre_roll_ns & 0xff), (uint8_t)((pre_roll_ns >> 0x8) & 0xff), (uint8_t)((pre_roll_ns >> 0x10) & 0xff), (uint8_t)((pre_roll_ns >> 0x18) & 0xff),
						(uint8_t)((pre_roll_ns >> 0x20) & 0xff), (uint8_t)((pre_roll_ns >> 0x28) & 0xff), (uint8_t)((pre_roll_ns >> 0x30) & 0xff), (uint8_t)(pre_roll_ns >> 0x38)};
	audio_decoder_submit(csd2, sizeof(csd2), decoder, 0);

	if(decoder->settings_cb)
		decoder->settings_cb(header->channels, header->rate, decoder->cb_user);

beach:
	chiaki_mutex_unlock(&decoder->codec_mutex);
}

static void audio_decoder_submit(uint8_t *buf, size_t buf_size, AndroidChiakiAudioDecoder *decoder, uint64_t arrived_us)
{
	chiaki_mutex_lock(&decoder->codec_mutex);

	if(!decoder->codec)
	{
		CHIAKI_LOGE(decoder->log, "Received audio data, but decoder is not initialized!");
		goto beach;
	}

	while(buf_size > 0)
	{
        // Retain this owned packet across short MediaCodec backpressure. The Local
        // worker is separate from RX and output; never spin or hold the RX queue lock.
        // A permanently wedged codec remains bounded, with explicit loss reporting.
        const uint64_t retry_started = chiaki_time_now_monotonic_us();
        const uint64_t retry_budget = decoder->async_input ? AUDIO_INPUT_MAX_AGE_US : 16000u;
        ssize_t codec_buf_index;
        do {
            codec_buf_index = AMediaCodec_dequeueInputBuffer(decoder->codec, INPUT_BUFFER_TIMEOUT_MS * 1000);
            if(codec_buf_index >= 0) break;
            if(__atomic_load_n(&decoder->input_stop, __ATOMIC_ACQUIRE)) goto beach;
            uint64_t misses = ++decoder->input_misses;
            if(misses == 1 || (misses % 50) == 0)
                CHIAKI_LOGI(decoder->log, "Audio decoder input busy (%llu); retaining packet for retry", (unsigned long long)misses);
        } while(chiaki_time_now_monotonic_us() - retry_started < retry_budget);
        if(codec_buf_index < 0) {
            ++decoder->input_busy_drops;
            CHIAKI_LOGW(decoder->log, "Audio decoder input stalled beyond retry budget; packet drops total=%llu",
                (unsigned long long)decoder->input_busy_drops);
            goto beach;
        }

		size_t codec_buf_size;
		uint8_t *codec_buf = AMediaCodec_getInputBuffer(decoder->codec, (size_t)codec_buf_index, &codec_buf_size);
		if(!codec_buf || !codec_buf_size)
		{
			AMediaCodec_queueInputBuffer(decoder->codec, (size_t)codec_buf_index, 0, 0, decoder->timestamp_cur++, 0);
			goto beach;
		}
		size_t codec_sample_size = buf_size;
		if(codec_sample_size > codec_buf_size)
		{
			CHIAKI_LOGD(decoder->log, "Sample is bigger than audio buffer, splitting");
			codec_sample_size = codec_buf_size;
		}
		memcpy(codec_buf, buf, codec_sample_size);
		uint64_t pts = decoder->timestamp_cur++;
        if(arrived_us && pts % 8u == 0u) {
            uint64_t now = chiaki_time_now_monotonic_us();
            size_t slot = (pts / 8u) % 64u;
            chiaki_mutex_lock(&decoder->input_mutex);
            decoder->trace[slot].pts = pts;
            decoder->trace[slot].arrived_us = arrived_us;
            decoder->trace[slot].submitted_us = now;
            chiaki_mutex_unlock(&decoder->input_mutex);
        }
        if(AMediaCodec_queueInputBuffer(decoder->codec, (size_t)codec_buf_index, 0, codec_sample_size, pts, 0) != AMEDIA_OK)
		{
			CHIAKI_LOGW(decoder->log, "Audio decoder input queue failed");
			goto beach;
		}
		buf += codec_sample_size;
		buf_size -= codec_sample_size;
	}

beach:
	chiaki_mutex_unlock(&decoder->codec_mutex);
}

// Called before the session starts. Leave the existing synchronous Away path
// untouched in this isolated Local regression build.
void android_chiaki_audio_decoder_set_async(AndroidChiakiAudioDecoder *decoder, bool enabled)
{
    decoder->async_input = enabled;
    CHIAKI_LOGI(decoder->log, "Audio decoder input: %s", enabled ? "Local burst worker (16 frames / 160 ms emergency age; retain busy packet)" : "Away existing synchronous path");
}

static void android_chiaki_audio_decoder_header(ChiakiAudioHeader *header, void *user)
{
    AndroidChiakiAudioDecoder *decoder = user;
    if(!decoder->async_input) {
        audio_decoder_configure(header, decoder);
        return;
    }
    chiaki_mutex_lock(&decoder->input_mutex);
    if(!__atomic_load_n(&decoder->input_stop, __ATOMIC_ACQUIRE)) {
        audio_input_queue_reset(&decoder->input_queue);
        decoder->pending_header = *header;
        decoder->input_header_pending = decoder->input_header_seen = true;
        chiaki_cond_signal(&decoder->input_cond);
    }
    chiaki_mutex_unlock(&decoder->input_mutex);
}

static void android_chiaki_audio_decoder_frame(uint8_t *buf, size_t buf_size, void *user)
{
    AndroidChiakiAudioDecoder *decoder = user;
    if(!buf || !buf_size) return; // Preserve the existing concealment behavior.
    if(!decoder->async_input) {
        audio_decoder_submit(buf, buf_size, decoder, 0);
        return;
    }
    uint64_t now_us = chiaki_time_now_monotonic_us();
    chiaki_mutex_lock(&decoder->input_mutex);
    if(!__atomic_load_n(&decoder->input_stop, __ATOMIC_ACQUIRE) && decoder->input_header_seen) {
        if(audio_input_queue_push(&decoder->input_queue, buf, buf_size, now_us))
            chiaki_cond_signal(&decoder->input_cond);
    }
    chiaki_mutex_unlock(&decoder->input_mutex);
}

static void *audio_decoder_input_worker(void *user)
{
    AndroidChiakiAudioDecoder *decoder = user;
    for(;;) {
        AudioInputFrame frame;
        ChiakiAudioHeader header;
        bool configure = false, have_frame = false;
        chiaki_mutex_lock(&decoder->input_mutex);
        while(!__atomic_load_n(&decoder->input_stop, __ATOMIC_ACQUIRE) && !decoder->input_header_pending && !decoder->input_queue.count)
            chiaki_cond_wait(&decoder->input_cond, &decoder->input_mutex);
        if(__atomic_load_n(&decoder->input_stop, __ATOMIC_ACQUIRE)) {
            chiaki_mutex_unlock(&decoder->input_mutex);
            break;
        }
        if(decoder->input_header_pending) {
            header = decoder->pending_header;
            decoder->input_header_pending = false;
            configure = true;
        } else {
            uint64_t now = chiaki_time_now_monotonic_us();
            have_frame = audio_input_queue_pop(&decoder->input_queue, &frame, now);
            if(have_frame && now >= frame.arrived_us && now - frame.arrived_us > decoder->input_max_wait_us)
                decoder->input_max_wait_us = now - frame.arrived_us;
        }
        chiaki_mutex_unlock(&decoder->input_mutex);
        // Absolutely no MediaCodec calls while the RX queue lock is held.
        if(configure) audio_decoder_configure(&header, decoder);
        else if(have_frame) audio_decoder_submit(frame.data, frame.size, decoder, frame.arrived_us);
    }
    return NULL;
}

void android_chiaki_audio_decoder_poll(AndroidChiakiAudioDecoder *decoder)
{
    if(!decoder->async_input) return;
    uint64_t now = chiaki_time_now_monotonic_us();
    if(decoder->input_last_log_us && now - decoder->input_last_log_us < 5000000u) return;
    decoder->input_last_log_us = now;
    if(chiaki_mutex_trylock(&decoder->input_mutex) != CHIAKI_ERR_SUCCESS) return;
    AudioInputQueue *q = &decoder->input_queue;
    size_t count = q->count, peak = q->peak_count;
    q->peak_count = count;
    uint64_t oldest = count && now >= q->frames[q->head].arrived_us ? now - q->frames[q->head].arrived_us : 0;
    uint64_t overflow = q->overflow, stale = q->stale, rejected = q->rejected, reset = q->reset_drops;
    uint64_t max_wait = decoder->input_max_wait_us;
    decoder->input_max_wait_us = 0;
    uint64_t n = decoder->trace_samples, queue_us = decoder->trace_queue_sum_us,
        codec_us = decoder->trace_codec_sum_us, max_us = decoder->trace_total_max_us;
    decoder->trace_samples = decoder->trace_queue_sum_us = decoder->trace_codec_sum_us = decoder->trace_total_max_us = 0;
    chiaki_mutex_unlock(&decoder->input_mutex);
    CHIAKI_LOGI(decoder->log, "Audio encoded queue: %zu frames, oldest %.1f ms, max submitted wait %.1f ms; total overflow=%llu stale=%llu rejected=%llu reset=%llu (client-side, not wire loss); peak %zu frames",
        count, oldest / 1000.0, max_wait / 1000.0, (unsigned long long)overflow, (unsigned long long)stale,
        (unsigned long long)rejected, (unsigned long long)reset, peak);
    if(n) CHIAKI_LOGI(decoder->log, "Audio sink-to-PCM trace: %llu matched samples; queue+input avg %.2f ms, codec output avg %.2f ms, total max %.2f ms (excludes network reorder and output)",
        (unsigned long long)n, queue_us / (1000.0 * n), codec_us / (1000.0 * n), max_us / 1000.0);

}
