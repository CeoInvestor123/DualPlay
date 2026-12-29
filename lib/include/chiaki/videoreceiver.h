// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#ifndef CHIAKI_VIDEORECEIVER_H
#define CHIAKI_VIDEORECEIVER_H

#include "common.h"
#include "log.h"
#include "video.h"
#include "takion.h"
#include "frameprocessor.h"
#include "bitstream.h"
#include "thread.h"

#ifdef __cplusplus
extern "C" {
#endif

#define CHIAKI_VIDEO_PROFILES_MAX 8

typedef struct chiaki_video_receiver_t
{
	struct chiaki_session_t *session;
	ChiakiLog *log;
	ChiakiVideoProfile profiles[CHIAKI_VIDEO_PROFILES_MAX];
	size_t profiles_count;
	int profile_cur; // < 1 if no profile selected yet, else index in profiles

	int32_t frame_index_cur; // frame that is currently being filled
	int32_t frame_index_prev; // last frame that has been at least partially decoded
	int32_t frame_index_prev_complete; // last frame that has been completely decoded
	ChiakiFrameProcessor frame_processor;
	ChiakiPacketStats *packet_stats;

	int32_t frames_lost;
	int32_t frames_lost_total;
	uint32_t recovery_skipped_total; // included in lost total, but not missing packets/frames
	int32_t reference_frames[16];
	ChiakiBitstream bitstream;
	ChiakiMutex waiting_for_idr_mutex;
	bool waiting_for_idr;
	ChiakiMutex frames_lost_mutex;
	// NIXANI v36: status overlay counters (guarded by frames_lost_mutex)
	uint32_t nixani_fec_recovered_total;
	uint32_t nixani_fec_failed_total;
	// NIXANI v37: cumulative video bytes / frames flushed (the frame processor's own ChiakiStreamStats is reset by the
	// console's connection-quality messages, so it cannot be used for the overlay), IDR requests sent because of lost frames
	uint64_t nixani_bytes_total;
	uint64_t nixani_frames_total;
	uint32_t nixani_idr_requests;
	uint32_t nixani_idr_wait_retries;
	uint64_t last_video_packet_ms;
	uint64_t last_silence_probe_ms;
	uint64_t nixani_idr_request_ms; // monotonic ms of the last IDR request sent by the receiver (0 = none)
	bool decode_paused; // no decoder/surface: do not rewrite references or count recovery skips
	uint64_t missing_ref_log_ms;
	uint32_t missing_ref_events;
} ChiakiVideoReceiver;

/** NIXANI v37: video bytes and frames received (after FEC) since the session started, and IDR requests sent because of lost frames. */
CHIAKI_EXPORT void chiaki_video_receiver_get_totals(ChiakiVideoReceiver *video_receiver, uint64_t *bytes, uint64_t *frames, uint32_t *idr_requests);

/** NIXANI v36: frames recovered by FEC / frames that FEC could not recover, since the session started. */
CHIAKI_EXPORT void chiaki_video_receiver_get_fec_totals(ChiakiVideoReceiver *video_receiver, uint32_t *recovered, uint32_t *failed);
/** NIXANI v36: width and height of the stream currently being received (adaptive stream profile), or false if none yet. */
CHIAKI_EXPORT bool chiaki_video_receiver_get_current_resolution(ChiakiVideoReceiver *video_receiver, unsigned int *width, unsigned int *height);

CHIAKI_EXPORT void chiaki_video_receiver_init(ChiakiVideoReceiver *video_receiver, struct chiaki_session_t *session, ChiakiPacketStats *packet_stats);
CHIAKI_EXPORT void chiaki_video_receiver_fini(ChiakiVideoReceiver *video_receiver);

/**
 * Called after receiving the Stream Info Packet.
 *
 * @param video_receiver
 * @param profiles Array of profiles. Ownership of the contained header buffers will be transferred to the ChiakiVideoReceiver!
 * @param profiles_count must be <= CHIAKI_VIDEO_PROFILES_MAX
 */
CHIAKI_EXPORT void chiaki_video_receiver_stream_info(ChiakiVideoReceiver *video_receiver, ChiakiVideoProfile *profiles, size_t profiles_count);

// Called from the same Takion AV thread while audio continues.
CHIAKI_EXPORT void chiaki_video_receiver_audio_tick(ChiakiVideoReceiver *video_receiver);
CHIAKI_EXPORT void chiaki_video_receiver_av_packet(ChiakiVideoReceiver *video_receiver, ChiakiTakionAVPacket *packet);
CHIAKI_EXPORT void chiaki_video_receiver_set_waiting_for_idr(ChiakiVideoReceiver *video_receiver, bool waiting_for_idr);
CHIAKI_EXPORT bool chiaki_video_receiver_get_waiting_for_idr(ChiakiVideoReceiver *video_receiver);
CHIAKI_EXPORT int32_t chiaki_video_receiver_get_frames_lost_total(ChiakiVideoReceiver *video_receiver);
CHIAKI_EXPORT uint32_t chiaki_video_receiver_get_recovery_skipped_total(ChiakiVideoReceiver *video_receiver);
/** While true, frames are not rewritten and recovery skips are not counted. Used when the app has no decoder surface. */
CHIAKI_EXPORT void chiaki_video_receiver_set_decode_paused(ChiakiVideoReceiver *video_receiver, bool paused);
CHIAKI_EXPORT bool chiaki_video_receiver_get_decode_paused(ChiakiVideoReceiver *video_receiver);

static inline ChiakiVideoReceiver *chiaki_video_receiver_new(struct chiaki_session_t *session, ChiakiPacketStats *packet_stats)
{
	ChiakiVideoReceiver *video_receiver = CHIAKI_NEW(ChiakiVideoReceiver);
	if(!video_receiver)
		return NULL;
	chiaki_video_receiver_init(video_receiver, session, packet_stats);
	return video_receiver;
}

static inline void chiaki_video_receiver_free(ChiakiVideoReceiver *video_receiver)
{
	if(!video_receiver)
		return;
	chiaki_video_receiver_fini(video_receiver);
	free(video_receiver);
}

#ifdef __cplusplus
}
#endif

#endif // CHIAKI_VIDEORECEIVER_H

