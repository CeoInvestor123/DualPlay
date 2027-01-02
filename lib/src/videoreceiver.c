// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include <chiaki/videoreceiver.h>
#include <chiaki/time.h>
#include <chiaki/recoverypolicy.h>
#include "../include/chiaki/session.h"

#include <string.h>

static ChiakiErrorCode chiaki_video_receiver_flush_frame(ChiakiVideoReceiver *video_receiver);
static bool nixani_request_idr(ChiakiVideoReceiver *video_receiver, const char *why);
static bool away_video_path(const ChiakiVideoReceiver *vr)
{
    return vr && vr->session && (vr->session->holepunch_session != NULL || vr->session->rudp != NULL);
}


CHIAKI_EXPORT uint32_t chiaki_video_receiver_get_recovery_skipped_total(ChiakiVideoReceiver *vr)
{
	return __atomic_load_n(&vr->recovery_skipped_total, __ATOMIC_RELAXED);
}

CHIAKI_EXPORT void chiaki_video_receiver_set_decode_paused(ChiakiVideoReceiver *video_receiver, bool paused)
{
	if(!video_receiver)
		return;
	__atomic_store_n(&video_receiver->decode_paused, paused, __ATOMIC_RELAXED);
	if(paused)
		chiaki_video_receiver_set_waiting_for_idr(video_receiver, true);
}

CHIAKI_EXPORT bool chiaki_video_receiver_get_decode_paused(ChiakiVideoReceiver *video_receiver)
{
	return video_receiver && __atomic_load_n(&video_receiver->decode_paused, __ATOMIC_RELAXED);
}

static void note_missing_reference(ChiakiVideoReceiver *video_receiver, int ref_frame, int frame, int changed_to, bool recovered)
{
	uint64_t now = chiaki_time_now_monotonic_ms();
	video_receiver->missing_ref_events++;
	if(video_receiver->missing_ref_log_ms != 0 && now - video_receiver->missing_ref_log_ms < 5000)
		return;
	if(video_receiver->missing_ref_events <= 1 && recovered)
		CHIAKI_LOGW(video_receiver->log, "Missing reference frame %d for decoding frame %d -> changed to %d", ref_frame, frame, changed_to);
	else if(video_receiver->missing_ref_events <= 1)
		CHIAKI_LOGW(video_receiver->log, "Missing reference frame %d for decoding frame %d", ref_frame, frame);
	else
		CHIAKI_LOGW(video_receiver->log, "Missing reference frame summary: %u events in 5 s (latest frame %d%s)",
			video_receiver->missing_ref_events, frame, recovered ? ", rewritten" : "");
	video_receiver->missing_ref_log_ms = now;
	video_receiver->missing_ref_events = 0;
}

static void count_lost_frames(ChiakiVideoReceiver *vr, uint16_t lost)
{
	chiaki_mutex_lock(&vr->frames_lost_mutex);
	vr->frames_lost += lost;
	vr->frames_lost_total += lost;
	chiaki_mutex_unlock(&vr->frames_lost_mutex);
}

static void add_ref_frame(ChiakiVideoReceiver *video_receiver, int32_t frame)
{
	if(video_receiver->reference_frames[0] != -1)
	{
		memmove(&video_receiver->reference_frames[1], &video_receiver->reference_frames[0], sizeof(int32_t) * 15);
		video_receiver->reference_frames[0] = frame;
		return;
	}
	for(int i=15; i>=0; i--)
	{
		if(video_receiver->reference_frames[i] == -1)
		{
			video_receiver->reference_frames[i] = frame;
			return;
		}
	}
}

static bool have_ref_frame(ChiakiVideoReceiver *video_receiver, int32_t frame)
{
	for(int i=0; i<16; i++)
		if(video_receiver->reference_frames[i] == frame)
			return true;
	return false;
}

CHIAKI_EXPORT void chiaki_video_receiver_init(ChiakiVideoReceiver *video_receiver, struct chiaki_session_t *session, ChiakiPacketStats *packet_stats)
{
	video_receiver->session = session;
	video_receiver->log = session->log;
	memset(video_receiver->profiles, 0, sizeof(video_receiver->profiles));
	video_receiver->profiles_count = 0;
	video_receiver->profile_cur = -1;

	video_receiver->frame_index_cur = -1;
	video_receiver->frame_index_prev = -1;
	video_receiver->frame_index_prev_complete = 0;

	chiaki_frame_processor_init(&video_receiver->frame_processor, video_receiver->log);
	video_receiver->packet_stats = packet_stats;

	video_receiver->frames_lost = 0;
	video_receiver->frames_lost_total = 0;
	video_receiver->recovery_skipped_total = 0;
	video_receiver->nixani_fec_recovered_total = 0;
	video_receiver->nixani_fec_failed_total = 0;
	video_receiver->nixani_bytes_total = 0;
	video_receiver->nixani_frames_total = 0;
	video_receiver->nixani_idr_requests = 0;
	video_receiver->nixani_idr_request_ms = 0;
	video_receiver->last_video_packet_ms = chiaki_time_now_monotonic_ms();
	video_receiver->last_silence_probe_ms = 0;
	video_receiver->nixani_idr_wait_retries = 0;
	video_receiver->decode_paused = false;
	video_receiver->missing_ref_log_ms = 0;
	video_receiver->missing_ref_events = 0;
	memset(video_receiver->reference_frames, -1, sizeof(video_receiver->reference_frames));
	chiaki_bitstream_init(&video_receiver->bitstream, video_receiver->log, video_receiver->session->connect_info.video_profile.codec);
	chiaki_mutex_init(&video_receiver->waiting_for_idr_mutex, false);
	video_receiver->waiting_for_idr = false;
	chiaki_mutex_init(&video_receiver->frames_lost_mutex, false);
}

CHIAKI_EXPORT void chiaki_video_receiver_fini(ChiakiVideoReceiver *video_receiver)
{
	for(size_t i=0; i<video_receiver->profiles_count; i++)
		free(video_receiver->profiles[i].header);
	chiaki_mutex_fini(&video_receiver->waiting_for_idr_mutex);
	chiaki_mutex_fini(&video_receiver->frames_lost_mutex);
	chiaki_frame_processor_fini(&video_receiver->frame_processor);
}

CHIAKI_EXPORT void chiaki_video_receiver_set_waiting_for_idr(ChiakiVideoReceiver *video_receiver, bool waiting_for_idr)
{
	chiaki_mutex_lock(&video_receiver->waiting_for_idr_mutex);
	video_receiver->waiting_for_idr = waiting_for_idr;
	if(away_video_path(video_receiver))
		__atomic_store_n(&video_receiver->session->stream_connection.takion.away_video_recovery, waiting_for_idr, __ATOMIC_RELAXED);
	chiaki_mutex_unlock(&video_receiver->waiting_for_idr_mutex);
}

CHIAKI_EXPORT bool chiaki_video_receiver_get_waiting_for_idr(ChiakiVideoReceiver *video_receiver)
{
	bool waiting_for_idr;
	chiaki_mutex_lock(&video_receiver->waiting_for_idr_mutex);
	waiting_for_idr = video_receiver->waiting_for_idr;
	chiaki_mutex_unlock(&video_receiver->waiting_for_idr_mutex);
	return waiting_for_idr;
}

CHIAKI_EXPORT int32_t chiaki_video_receiver_get_frames_lost_total(ChiakiVideoReceiver *video_receiver)
{
	int32_t total;
	chiaki_mutex_lock(&video_receiver->frames_lost_mutex);
	total = video_receiver->frames_lost_total;
	chiaki_mutex_unlock(&video_receiver->frames_lost_mutex);
	return total;
}

CHIAKI_EXPORT void chiaki_video_receiver_stream_info(ChiakiVideoReceiver *video_receiver, ChiakiVideoProfile *profiles, size_t profiles_count)
{
	if(video_receiver->profiles_count > 0)
	{
		CHIAKI_LOGE(video_receiver->log, "Video Receiver profiles already set");
		return;
	}

	memcpy(video_receiver->profiles, profiles, profiles_count * sizeof(ChiakiVideoProfile));
	video_receiver->profiles_count = profiles_count;

	CHIAKI_LOGI(video_receiver->log, "Video Profiles:");
	for(size_t i=0; i<video_receiver->profiles_count; i++)
	{
		ChiakiVideoProfile *profile = &video_receiver->profiles[i];
		CHIAKI_LOGI(video_receiver->log, "  %zu: %ux%u", i, profile->width, profile->height);
		//chiaki_log_hexdump(video_receiver->log, CHIAKI_LOG_DEBUG, profile->header, profile->header_sz);
	}
}

CHIAKI_EXPORT void chiaki_video_receiver_av_packet(ChiakiVideoReceiver *video_receiver, ChiakiTakionAVPacket *packet)
{
	video_receiver->last_video_packet_ms = chiaki_time_now_monotonic_ms();
	// The reorder queue has finalized packet gaps before delivering video.
	if(video_receiver->packet_stats)
		chiaki_packet_stats_push_video_seq(video_receiver->packet_stats, packet->packet_index);
	// old frame?
	ChiakiSeqNum16 frame_index = packet->frame_index;
	ChiakiErrorCode err = CHIAKI_ERR_SUCCESS;
	if(video_receiver->frame_index_cur >= 0
		&& chiaki_seq_num_16_lt(frame_index, (ChiakiSeqNum16)video_receiver->frame_index_cur))
	{
		CHIAKI_LOGW(video_receiver->log, "Video Receiver received old frame packet");
		return;
	}

	// check adaptive stream index
	if(video_receiver->profile_cur < 0 || video_receiver->profile_cur != packet->adaptive_stream_index)
	{
		if(packet->adaptive_stream_index >= video_receiver->profiles_count)
		{
			CHIAKI_LOGE(video_receiver->log, "Packet has invalid adaptive stream index %u >= %u",
					(unsigned int)packet->adaptive_stream_index,
					(unsigned int)video_receiver->profiles_count);
			return;
		}
		video_receiver->profile_cur = packet->adaptive_stream_index;

		ChiakiVideoProfile *profile = video_receiver->profiles + video_receiver->profile_cur;
		CHIAKI_LOGI(video_receiver->log, "Switched to profile %d, resolution: %ux%u", video_receiver->profile_cur, profile->width, profile->height);
		if(video_receiver->session->video_sample_cb)
			video_receiver->session->video_sample_cb(profile->header, profile->header_sz, 0, false, video_receiver->session->video_sample_cb_user);
		if(!chiaki_bitstream_header(&video_receiver->bitstream, profile->header, profile->header_sz))
			CHIAKI_LOGW(video_receiver->log, "Failed to parse video header");
	}

	// next frame?
	if(video_receiver->frame_index_cur < 0 ||
		chiaki_seq_num_16_gt(frame_index, (ChiakiSeqNum16)video_receiver->frame_index_cur))
	{
		// Do not also count frame generations: packet-index gaps already cover them.

		// last frame not flushed yet?
		if(video_receiver->frame_index_cur >= 0 && video_receiver->frame_index_prev != video_receiver->frame_index_cur)
			err = chiaki_video_receiver_flush_frame(video_receiver);

		if(err != CHIAKI_ERR_SUCCESS)
			CHIAKI_LOGW(video_receiver->log, "Video receiver could not flush frame.");

		ChiakiSeqNum16 next_frame_expected = (ChiakiSeqNum16)(video_receiver->frame_index_prev + 1);
		if(!chiaki_video_receiver_get_waiting_for_idr(video_receiver) && chiaki_seq_num_16_gt(frame_index, next_frame_expected)
			&& !(frame_index == 1 && video_receiver->frame_index_cur < 0)) // ok for frame 1
		{
			CHIAKI_LOGW(video_receiver->log, "Detected missing or corrupt frame(s) from %d to %d", next_frame_expected, (int)frame_index);
			err = stream_connection_send_corrupt_frame(&video_receiver->session->stream_connection, next_frame_expected, frame_index - 1);
			if(err != CHIAKI_ERR_SUCCESS)
				CHIAKI_LOGW(video_receiver->log, "Error sending corrupt frame.");
		}

		// Count only wholly absent frames here; flush failures count their own frame.
		if(video_receiver->frame_index_cur >= 0)
		{
			uint16_t gap = (uint16_t)(frame_index - video_receiver->frame_index_cur - 1);
			if(gap)
			{
				count_lost_frames(video_receiver, gap);
				// A frame gap alone does not prove the next frame's reference is unavailable.
				// Let the verified FEC/parsed-reference checks below trigger IDR recovery.
			}
		}
		video_receiver->frame_index_cur = frame_index;
		err = chiaki_frame_processor_alloc_frame(&video_receiver->frame_processor, packet);
		if(err != CHIAKI_ERR_SUCCESS)
			CHIAKI_LOGW(video_receiver->log, "Video receiver could not allocate frame for packet.");
	}

	err = chiaki_frame_processor_put_unit(&video_receiver->frame_processor, packet);
	if(err != CHIAKI_ERR_SUCCESS)
		CHIAKI_LOGW(video_receiver->log, "Video receiver could not put unit.");

	// if we are currently building up a frame
	if(video_receiver->frame_index_cur != video_receiver->frame_index_prev)
	{
		// if we already have enough for the whole frame, flush it already
		// If the last numbered unit arrives with insufficient data, wait until the next
		// frame boundary so late same-frame FEC units can still complete this frame.
		if(chiaki_frame_processor_flush_possible(&video_receiver->frame_processor))
			err = chiaki_video_receiver_flush_frame(video_receiver);
		if(err != CHIAKI_ERR_SUCCESS)
			CHIAKI_LOGW(video_receiver->log, "Video receiver could not flush frame.");
	}
}

CHIAKI_EXPORT void chiaki_video_receiver_get_fec_totals(ChiakiVideoReceiver *video_receiver, uint32_t *recovered, uint32_t *failed)
{
	chiaki_mutex_lock(&video_receiver->frames_lost_mutex);
	*recovered = video_receiver->nixani_fec_recovered_total;
	*failed = video_receiver->nixani_fec_failed_total;
	chiaki_mutex_unlock(&video_receiver->frames_lost_mutex);
}

CHIAKI_EXPORT void chiaki_video_receiver_get_totals(ChiakiVideoReceiver *video_receiver, uint64_t *bytes, uint64_t *frames, uint32_t *idr_requests)
{
	chiaki_mutex_lock(&video_receiver->frames_lost_mutex);
	*bytes = video_receiver->nixani_bytes_total;
	*frames = video_receiver->nixani_frames_total;
	*idr_requests = video_receiver->nixani_idr_requests;
	chiaki_mutex_unlock(&video_receiver->frames_lost_mutex);
}

/**
 * NIXANI v37: asks the console for a keyframe after a frame was lost (FEC could not recover it) and drops the P-frames until it
 * arrives, so the broken reference chain is not decoded (that is what shows as blocky artifacts). Rate limited: only one request
 * is outstanding; retry after 500 ms initially, with bounded backoff while the keyframe has not arrived.
 */
static bool nixani_request_idr(ChiakiVideoReceiver *video_receiver, const char *why)
{
	if(chiaki_video_receiver_get_decode_paused(video_receiver)) return false;
	uint64_t now = chiaki_time_now_monotonic_ms();
	// Retry a missing keyframe with bounded backoff, not every arriving P-frame.
    bool away = away_video_path(video_receiver);
	bool waiting = chiaki_video_receiver_get_waiting_for_idr(video_receiver);
    if(away && !waiting) {
        chiaki_video_receiver_set_waiting_for_idr(video_receiver, true);
        video_receiver->nixani_idr_request_ms = 0;
        video_receiver->nixani_idr_wait_retries = 0;
        waiting = true;
        CHIAKI_LOGI(video_receiver->log, "Away recovery: hold last decoded picture until valid intra");
    }
    if(away ? !chiaki_away_recovery_request_due(now, video_receiver->nixani_idr_request_ms, video_receiver->nixani_idr_wait_retries)
        : !chiaki_recovery_request_due(now, video_receiver->nixani_idr_request_ms, waiting, video_receiver->nixani_idr_wait_retries))
        return false;
	// Throttle failed sends too; a broken path must not retry on every P-frame.
	video_receiver->nixani_idr_request_ms = now;
    if(away && video_receiver->nixani_idr_wait_retries < 3) video_receiver->nixani_idr_wait_retries++;
	ChiakiErrorCode err = stream_connection_send_idr_request(&video_receiver->session->stream_connection);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGW(video_receiver->log, "Quality: IDR request (%s) could not be sent: %s", why, chiaki_error_string(err));
		return false;
	}
	if(!away && waiting && video_receiver->nixani_idr_wait_retries < 2)
		video_receiver->nixani_idr_wait_retries++;
	else if(!away && !waiting)
		video_receiver->nixani_idr_wait_retries = 0;
	if(away || !chiaki_beta49_recovery_enabled())
		chiaki_video_receiver_set_waiting_for_idr(video_receiver, true);
	chiaki_mutex_lock(&video_receiver->frames_lost_mutex);
	video_receiver->nixani_idr_requests++;
	uint32_t n = video_receiver->nixani_idr_requests;
	chiaki_mutex_unlock(&video_receiver->frames_lost_mutex);
	CHIAKI_LOGI(video_receiver->log, "Quality: keyframe (IDR) requested, %s (request %u)", why, (unsigned)n);
	return true;
}

CHIAKI_EXPORT void chiaki_video_receiver_audio_tick(ChiakiVideoReceiver *vr)
{
    if(!vr || chiaki_video_receiver_get_decode_paused(vr) || !vr->session->connect_info.enable_idr_on_fec_failure || !vr->last_video_packet_ms)
        return;
    uint64_t now = chiaki_time_now_monotonic_ms();
    if(chiaki_video_receiver_get_waiting_for_idr(vr)) {
        nixani_request_idr(vr, "audio continues, recovery picture missing");
        return;
    }
    if(away_video_path(vr) ? !chiaki_away_video_silence_probe_due(now, vr->last_video_packet_ms, vr->last_silence_probe_ms)
        : !chiaki_video_silence_probe_due(now, vr->last_video_packet_ms, vr->last_silence_probe_ms)) return;
    vr->last_silence_probe_ms = now;
    // No reference corruption has been established. Request a refresh without
    // forcing P-frame skips; source silence is different from an IDR wait.
    if(stream_connection_send_idr_request(&vr->session->stream_connection) == CHIAKI_ERR_SUCCESS) {
        chiaki_mutex_lock(&vr->frames_lost_mutex);
        vr->nixani_idr_requests++;
        chiaki_mutex_unlock(&vr->frames_lost_mutex);
        CHIAKI_LOGI(vr->log, "Quality: video packet silence %llu ms while audio continues; keyframe probe",
            (unsigned long long)(now - vr->last_video_packet_ms));
    }
}

CHIAKI_EXPORT bool chiaki_video_receiver_get_current_resolution(ChiakiVideoReceiver *video_receiver, unsigned int *width, unsigned int *height)
{
	if(video_receiver->profile_cur < 0 || (size_t)video_receiver->profile_cur >= video_receiver->profiles_count)
		return false;
	*width = video_receiver->profiles[video_receiver->profile_cur].width;
	*height = video_receiver->profiles[video_receiver->profile_cur].height;
	return true;
}

static ChiakiErrorCode chiaki_video_receiver_flush_frame(ChiakiVideoReceiver *video_receiver)
{
	uint8_t *frame;
	size_t frame_size;
	ChiakiFrameProcessorFlushResult flush_result = chiaki_frame_processor_flush(&video_receiver->frame_processor, &frame, &frame_size);
	// Failed FEC does not prove usable video payload or capacity.
	if(flush_result != CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FAILED && flush_result != CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FEC_FAILED)
	{
		chiaki_mutex_lock(&video_receiver->frames_lost_mutex);
		video_receiver->nixani_bytes_total += (uint64_t)frame_size;
		video_receiver->nixani_frames_total++;
		chiaki_mutex_unlock(&video_receiver->frames_lost_mutex);
	}
	if(flush_result == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FEC_SUCCESS || flush_result == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FEC_FAILED)
	{
		chiaki_mutex_lock(&video_receiver->frames_lost_mutex);
		if(flush_result == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FEC_SUCCESS)
			video_receiver->nixani_fec_recovered_total++;
		else
			video_receiver->nixani_fec_failed_total++;
		uint32_t recovered_n = video_receiver->nixani_fec_recovered_total;
		uint32_t failed_n = video_receiver->nixani_fec_failed_total;
		chiaki_mutex_unlock(&video_receiver->frames_lost_mutex);
		if(flush_result == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FEC_SUCCESS)
			CHIAKI_LOGI(video_receiver->log, "FEC recovered frame %d (recovered %u, failed %u)",
					(int)video_receiver->frame_index_cur, (unsigned)recovered_n, (unsigned)failed_n);
		else
			CHIAKI_LOGW(video_receiver->log, "FEC failed frame %d (recovered %u, failed %u)",
					(int)video_receiver->frame_index_cur, (unsigned)recovered_n, (unsigned)failed_n);
	}

	if(flush_result == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FAILED
		|| flush_result == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FEC_FAILED)
	{
		if (flush_result == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FEC_FAILED)
		{
			if(!chiaki_video_receiver_get_waiting_for_idr(video_receiver))
				stream_connection_send_corrupt_frame(&video_receiver->session->stream_connection, video_receiver->frame_index_cur, video_receiver->frame_index_cur);
			if(video_receiver->session->connect_info.enable_idr_on_fec_failure)
			{
				// Keep the next P-frames. Reference recovery can continue the picture
				// while a keyframe request is outstanding.
				bool idr_request_sent = nixani_request_idr(video_receiver, "frame lost, FEC could not recover it");
				if(idr_request_sent)
					CHIAKI_LOGI(video_receiver->log, "%s", away_video_path(video_receiver) ? "FEC failed, Away holding last picture pending intra" : "FEC failed, continuing with reference-frame recovery");
				ChiakiEvent event = { 0 };
				event.type = CHIAKI_EVENT_VIDEO_FEC_FAILURE;
				event.video_fec_failure.frame_index = video_receiver->frame_index_cur;
				event.video_fec_failure.idr_request_sent = idr_request_sent;
				chiaki_session_send_event(video_receiver->session, &event);
			}
		}
		count_lost_frames(video_receiver, 1);
		video_receiver->frame_index_prev = video_receiver->frame_index_cur;
		if(flush_result == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FAILED && video_receiver->session->connect_info.enable_idr_on_fec_failure)
			nixani_request_idr(video_receiver, "video frame assembly failed");
		CHIAKI_LOGW(video_receiver->log, "Failed to complete frame %d", (int)video_receiver->frame_index_cur);
		return CHIAKI_ERR_UNKNOWN;
	}

	bool succ = flush_result != CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FEC_FAILED;
	bool recovered = false;

	if(chiaki_video_receiver_get_decode_paused(video_receiver))
	{
		// No decoder or surface. Cache codec config if the callback wants it, but do not rewrite
		// references, count recovery skips, or treat the missing decoder as a reject.
		if(video_receiver->session->video_sample_cb)
			video_receiver->session->video_sample_cb(frame, frame_size, video_receiver->frames_lost, false, video_receiver->session->video_sample_cb_user);
		video_receiver->frame_index_prev = video_receiver->frame_index_cur;
		return CHIAKI_ERR_SUCCESS;
	}

	ChiakiBitstreamSlice slice = { 0 };
    bool parsed = chiaki_bitstream_slice(&video_receiver->bitstream, frame, frame_size, &slice);
    if(away_video_path(video_receiver) && chiaki_video_receiver_get_waiting_for_idr(video_receiver) &&
        (!parsed || slice.slice_type != CHIAKI_BITSTREAM_SLICE_I)) {
        // Retain the last rendered picture. Do not feed dependent or unverified
        // access units into the codec while the reference chain is broken.
        nixani_request_idr(video_receiver, "Away recovery picture missing");
        __atomic_add_fetch(&video_receiver->recovery_skipped_total, 1, __ATOMIC_RELAXED);
        count_lost_frames(video_receiver, 1);
        video_receiver->frame_index_prev = video_receiver->frame_index_cur;
        return CHIAKI_ERR_SUCCESS;
    }
	if(parsed)
	{
		if(!chiaki_beta49_recovery_enabled() && chiaki_video_receiver_get_waiting_for_idr(video_receiver) && slice.slice_type != CHIAKI_BITSTREAM_SLICE_I)
		{
			CHIAKI_LOGV(video_receiver->log, "Skipping P-frame %d while waiting for IDR", (int)video_receiver->frame_index_cur);
			nixani_request_idr(video_receiver, "keyframe still missing");
			__atomic_add_fetch(&video_receiver->recovery_skipped_total, 1, __ATOMIC_RELAXED);
			count_lost_frames(video_receiver, 1);
			video_receiver->frame_index_prev = video_receiver->frame_index_cur;
			return CHIAKI_ERR_SUCCESS;
		}

		if(slice.slice_type == CHIAKI_BITSTREAM_SLICE_P)
		{
			ChiakiSeqNum16 ref_frame_index = video_receiver->frame_index_cur - slice.reference_frame - 1;
			if(slice.reference_frame != 0xff && !have_ref_frame(video_receiver, ref_frame_index))
			{
				for(unsigned i=slice.reference_frame+1; i<16; i++)
				{
					ChiakiSeqNum16 ref_frame_index_new = video_receiver->frame_index_cur - i - 1;
					if(have_ref_frame(video_receiver, ref_frame_index_new))
					{
						if(chiaki_bitstream_slice_set_reference_frame(&video_receiver->bitstream, frame, frame_size, i))
						{
							recovered = true;
							note_missing_reference(video_receiver, (int)ref_frame_index, (int)video_receiver->frame_index_cur, (int)ref_frame_index_new, true);
						}
						break;
					}
				}
				if(!recovered)
				{
					succ = false;
					__atomic_add_fetch(&video_receiver->recovery_skipped_total, 1, __ATOMIC_RELAXED);
					count_lost_frames(video_receiver, 1);
					if(video_receiver->session->connect_info.enable_idr_on_fec_failure)
						nixani_request_idr(video_receiver, "missing unrecoverable reference frame");
					note_missing_reference(video_receiver, (int)ref_frame_index, (int)video_receiver->frame_index_cur, -1, false);
				}
			}
		}
	}

	if(succ && video_receiver->session->video_sample_cb)
	{
		bool cb_succ = video_receiver->session->video_sample_cb(frame, frame_size, video_receiver->frames_lost, recovered, video_receiver->session->video_sample_cb_user);
		chiaki_mutex_lock(&video_receiver->frames_lost_mutex);
		video_receiver->frames_lost = 0;
		chiaki_mutex_unlock(&video_receiver->frames_lost_mutex);
		if(!cb_succ)
		{
			succ = false;
			// Decoder rejection is not network frame loss; decoder counters track it separately.
			if(video_receiver->session->connect_info.enable_idr_on_fec_failure)
			{
				if(!chiaki_beta49_recovery_enabled())
					chiaki_video_receiver_set_waiting_for_idr(video_receiver, true);
				nixani_request_idr(video_receiver, "decoder rejected frame");
			}
			CHIAKI_LOGW(video_receiver->log, "Video callback did not process frame successfully.");
		}
		else
		{
			if(slice.slice_type == CHIAKI_BITSTREAM_SLICE_I && chiaki_video_receiver_get_waiting_for_idr(video_receiver))
			{
				memset(video_receiver->reference_frames, -1, sizeof(video_receiver->reference_frames));
				chiaki_video_receiver_set_waiting_for_idr(video_receiver, false);
				video_receiver->nixani_idr_wait_retries = 0;
                if(away_video_path(video_receiver)) video_receiver->nixani_idr_request_ms = 0;
				CHIAKI_LOGI(video_receiver->log, "Intra frame accepted, resuming decode");
			}
			add_ref_frame(video_receiver, video_receiver->frame_index_cur);
			CHIAKI_LOGV(video_receiver->log, "Added reference %c frame %d", slice.slice_type == CHIAKI_BITSTREAM_SLICE_I ? 'I' : 'P', (int)video_receiver->frame_index_cur);
		}
	}

	video_receiver->frame_index_prev = video_receiver->frame_index_cur;

	if(succ)
		video_receiver->frame_index_prev_complete = video_receiver->frame_index_cur;

	return CHIAKI_ERR_SUCCESS;
}

