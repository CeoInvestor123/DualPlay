// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#ifndef CHIAKI_JNI_AUDIO_DECODER_H
#define CHIAKI_JNI_AUDIO_DECODER_H

#include <jni.h>

#include <chiaki/thread.h>
#include <chiaki/log.h>
#include <chiaki/audioreceiver.h>
#include "audio-input-queue.h"

typedef void (*AndroidChiakiAudioDecoderSettingsCallback)(uint32_t channels, uint32_t rate, void *user);
typedef void (*AndroidChiakiAudioDecoderFrameCallback)(int16_t *buf, size_t samples_count, void *user);

typedef struct android_chiaki_audio_decoder_t
{
	ChiakiLog *log;
	ChiakiAudioHeader audio_header;

	ChiakiMutex codec_mutex;
	struct AMediaCodec *codec;
	uint64_t timestamp_cur;
	ChiakiThread output_thread;
	bool shutdown_output; // NIXANI: set while the codec is being shut down, lets the output thread leave

    // Config and encoded frames are queued by the Local audio sink; codec
    // operations run outside this mutex on the input worker.
    bool async_input;
    ChiakiMutex input_mutex;
    ChiakiCond input_cond;
    ChiakiThread input_thread;
    bool input_stop, input_header_pending, input_header_seen;
    ChiakiAudioHeader pending_header;
    AudioInputQueue input_queue;
    uint64_t input_max_wait_us, input_last_log_us;
    uint64_t input_busy_drops;
    uint64_t input_misses; // input worker or synchronous Away path only
    // Sampled compressed-frame arrival at the sink -> codec output association.
    // input_mutex guards the map and aggregates; no lock held over MediaCodec.
    struct { uint64_t pts, arrived_us, submitted_us; } trace[64];
    uint64_t trace_samples, trace_queue_sum_us, trace_codec_sum_us, trace_total_max_us;

	AndroidChiakiAudioDecoderSettingsCallback settings_cb;
	AndroidChiakiAudioDecoderFrameCallback frame_cb;
	void *cb_user;
} AndroidChiakiAudioDecoder;

ChiakiErrorCode android_chiaki_audio_decoder_init(AndroidChiakiAudioDecoder *decoder, ChiakiLog *log);
void android_chiaki_audio_decoder_fini(AndroidChiakiAudioDecoder *decoder);
void android_chiaki_audio_decoder_set_async(AndroidChiakiAudioDecoder *decoder, bool enabled);
void android_chiaki_audio_decoder_poll(AndroidChiakiAudioDecoder *decoder);
void android_chiaki_audio_decoder_get_sink(AndroidChiakiAudioDecoder *decoder, ChiakiAudioSink *sink);

static inline void android_chiaki_audio_decoder_set_cb(AndroidChiakiAudioDecoder *decoder, AndroidChiakiAudioDecoderSettingsCallback settings_cb, AndroidChiakiAudioDecoderFrameCallback frame_cb, void *user)
{
	decoder->settings_cb = settings_cb;
	decoder->frame_cb = frame_cb;
	decoder->cb_user = user;
}

#endif
