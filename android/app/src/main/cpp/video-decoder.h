// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#ifndef CHIAKI_JNI_VIDEO_DECODER_H
#define CHIAKI_JNI_VIDEO_DECODER_H

#include <jni.h>

#include <chiaki/thread.h>
#include <chiaki/log.h>
#include "video-pacing-policy.h"

typedef struct AMediaCodec AMediaCodec;
typedef struct ANativeWindow ANativeWindow;

typedef struct android_chiaki_video_decoder_t
{
	ChiakiLog *log;
	ChiakiMutex pending_mutex; // RX queue/cache only; never held across MediaCodec calls
	ChiakiMutex codec_mutex; // guards codec, window, shutdown_output; held only for short calls, never while joining the output thread
	ChiakiMutex lifecycle_mutex; // NIXANI v42: serializes set_surface / fini (a detach spans an unlocked join; nothing else may build or delete a codec meanwhile)
	AMediaCodec *codec; // the codec the input path may use; set to NULL (under codec_mutex) BEFORE the codec is stopped and deleted
	AMediaCodec *output_codec; // NIXANI v42: the codec the output thread uses (valid from thread creation until the thread was joined)
	ANativeWindow *window;
	uint64_t timestamp_cur;
	uint64_t codec_generation; // guarded by codec_mutex; invalidates retries after detach
	ChiakiThread output_thread;
	volatile bool shutdown_output;
	bool stopping; // atomic permanent session stop, not temporary surface detach
	uint64_t input_rejected; // atomic, real codec submission failures
	uint64_t frames_decoded; // codec pictures, including intentionally discarded pictures
	uint64_t frames_surface_released; // successful render=true submissions (not display presentation)
	bool codec_picture_released; // atomic, reset for each new codec; distinct from cumulative session count
	uint64_t release_failures;
	uint32_t target_fps;
	uint64_t last_release_us;
	uint64_t last_present_us;
	uint32_t release_gaps_us[1024];
	uint32_t gap_count;
	uint64_t session_first_release_us;
	VideoGapHistogram startup_gaps;
	VideoGapHistogram session_gaps; // retained across surface detach; no cross-detach gap
	uint64_t release_stutters; // gaps exceeding three requested frame periods
	uint32_t release_gap_max_us;
	uint32_t release_low1_millifps;
	uint64_t sample_arrival_us[256];
	uint32_t pipeline_max_window_us;
	uint32_t pipeline_max_us; // sample received by decoder -> successful surface submission
	uint64_t frames_submitted; // NIXANI: status overlay, frames handed to the decoder (atomic)
	int32_t target_width;
	int32_t target_height;
	ChiakiCodec target_codec;
	// NIXANI: Latency: statistics (output thread only, except submit_us/submit_pts which the input thread writes)
	uint64_t submit_us[256];
	uint64_t submit_pts[256];
	uint32_t lat_us[1024];
	uint32_t lat_count;
	uint64_t lat_report_us;
	uint32_t lat_dropped;
	uint32_t lat_dropped_total;
	uint32_t lat_total_frames;
    uint64_t startup_first_release_us;
    uint32_t startup_decode_count, startup_decode_max_us;
	// NIXANI v36: status overlay: the last reported decode latency (avg / p95, microseconds) and the decoded picture size (atomic)
	uint32_t nixani_lat_avg_us;
	uint32_t nixani_lat_p95_us;
	// Recent matched output dequeues, separate from 5-second/report windows.
	uint32_t recent_decode_us[60], recent_decode_count, recent_decode_cursor;
	uint64_t recent_decode_sum_us, recent_decode_at_us;
	uint32_t recent_decode_avg_us, recent_decode_published_count;
	uint32_t hdr_output_state; // 0 unknown, 1 non-PQ/BT2020 or unconfirmed, 2 BT2020/PQ reported
	int32_t nixani_out_width;
	int32_t nixani_out_height;
	// DUALPLAY: latest HEVC VPS/SPS/PPS or H.264 SPS/PPS. Survives surface detach so a
	// recreated AMediaCodec (Amlogic and similar) can be primed before the recovery IDR.
	uint8_t codec_config[4096];
	size_t codec_config_size;
	// Set when this AMediaCodec instance has not yet seen the cached parameter sets in a picture.
	// Home resume and FSR direct fallback both recreate the codec through set_surface.
	bool codec_config_pending;
	// Frames accepted from the Takion thread while MediaCodec had no input buffer.
	// Drained on the decoder output thread so recv/ACK processing is never stalled.
	uint8_t *pending_input[24];
	size_t pending_input_size[24];
	uint64_t pending_input_arrival_us[24];
	uint32_t pending_input_flags[24];
	bool pending_input_failed;
	bool accepting_input;
	size_t pending_input_bytes;
	size_t pending_head_offset;
	unsigned pending_input_count;
	uint64_t first_input_us; // first input after codec creation, guarded by pending_mutex
} AndroidChiakiVideoDecoder;

/** NIXANI: "Low latency mode" (Settings): vendor decoder keys, late-frame dropping, audio buffer trimming. Default on. */
void android_chiaki_set_low_latency(bool enabled);
bool android_chiaki_low_latency(void);

ChiakiErrorCode android_chiaki_video_decoder_init(AndroidChiakiVideoDecoder *decoder, ChiakiLog *log, int32_t target_width, int32_t target_height, ChiakiCodec codec, uint32_t fps);
void android_chiaki_video_decoder_fini(AndroidChiakiVideoDecoder *decoder);
void android_chiaki_video_decoder_set_surface(AndroidChiakiVideoDecoder *decoder, JNIEnv *env, jobject surface);
void android_chiaki_video_decoder_set_away_jitter(unsigned frames);
bool android_chiaki_video_decoder_has_codec(AndroidChiakiVideoDecoder *decoder);
bool android_chiaki_video_decoder_video_sample(uint8_t *buf, size_t buf_size, int32_t frames_lost, bool frame_recovered, void *user);

#endif
