// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include <chiaki/audioreceiver.h>
#include <chiaki/session.h>

#include <stdlib.h>
#include <string.h>

#define CHIAKI_AUDIO_JITTER_PREFILL 3
#define CHIAKI_AUDIO_JITTER_BUFFER_SIZE 8
#define CHIAKI_AUDIO_LOCAL_LOOKAHEAD 2 // actual media frames, not packet-index gaps

static void chiaki_audio_receiver_frame(ChiakiAudioReceiver *audio_receiver, ChiakiSeqNum16 frame_index, bool is_haptics, bool redundant, uint8_t *buf, size_t buf_size);
static void chiaki_audio_receiver_clear_jitter_buffer(ChiakiAudioReceiver *audio_receiver);
static bool chiaki_audio_receiver_store_audio_frame_locked(ChiakiAudioReceiver *audio_receiver, ChiakiSeqNum16 frame_index, const uint8_t *buf, size_t buf_size);
static int chiaki_audio_receiver_find_audio_slot(const ChiakiAudioReceiver *audio_receiver, ChiakiSeqNum16 frame_index);
static int chiaki_audio_receiver_find_oldest_audio_slot(const ChiakiAudioReceiver *audio_receiver);
static int chiaki_audio_receiver_find_newest_audio_slot(const ChiakiAudioReceiver *audio_receiver);
static void chiaki_audio_receiver_drain_local(ChiakiAudioReceiver *audio_receiver);


CHIAKI_EXPORT ChiakiErrorCode chiaki_audio_receiver_init(ChiakiAudioReceiver *audio_receiver, ChiakiSession *session, ChiakiPacketStats *packet_stats)
{
	audio_receiver->session = session;
	audio_receiver->log = session->log;
	audio_receiver->packet_stats = packet_stats;

	audio_receiver->frame_index_prev = 0;
	audio_receiver->next_frame_index = 0;
	audio_receiver->next_frame_index_valid = false;
	audio_receiver->playback_started = false;
	audio_receiver->frame_index_startup = true;
	audio_receiver->jitter_buffer_count = 0;
	memset(&audio_receiver->haptic_stats, 0, sizeof(audio_receiver->haptic_stats));
	memset(audio_receiver->jitter_buffer, 0, sizeof(audio_receiver->jitter_buffer));

	ChiakiErrorCode err = chiaki_mutex_init(&audio_receiver->mutex, false);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	return CHIAKI_ERR_SUCCESS;
}

CHIAKI_EXPORT void chiaki_audio_receiver_fini(ChiakiAudioReceiver *audio_receiver)
{
    if(audio_receiver->haptic_stats.datagrams) {
        #define HS(name) (unsigned long long)audio_receiver->haptic_stats.name
        CHIAKI_LOGI(audio_receiver->log, "Haptics native totals: datagrams=%llu malformed_datagrams=%llu source_units=%llu fec_units=%llu startup_fec=%llu source_duplicate=%llu source_late=%llu fec_duplicate=%llu fec_late=%llu invalid_pcm=%llu missing_sink=%llu lock_failed=%llu delivered_frames=%llu stereo_samples=%llu silent_frames=%llu",
            HS(datagrams), HS(malformed_datagrams), HS(source_units), HS(fec_units), HS(startup_fec),
            HS(source_duplicate), HS(source_late), HS(fec_duplicate), HS(fec_late), HS(invalid_pcm), HS(missing_sink),
            HS(lock_failed), HS(delivered), HS(delivered_samples), HS(silent));
        #undef HS
    }
	chiaki_audio_receiver_clear_jitter_buffer(audio_receiver);
	chiaki_mutex_fini(&audio_receiver->mutex);
}

CHIAKI_EXPORT void chiaki_audio_receiver_stream_info(ChiakiAudioReceiver *audio_receiver, ChiakiAudioHeader *audio_header)
{
	ChiakiAudioSinkHeader header_cb = NULL;
	void *header_cb_user = NULL;

	ChiakiErrorCode err = chiaki_mutex_lock(&audio_receiver->mutex);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(audio_receiver->log, "Failed to lock audio receiver mutex: %s", chiaki_error_string(err));
		return;
	}

	CHIAKI_LOGI(audio_receiver->log, "Audio Header:");
	CHIAKI_LOGI(audio_receiver->log, "  channels = %d", audio_header->channels);
	CHIAKI_LOGI(audio_receiver->log, "  bits = %d", audio_header->bits);
	CHIAKI_LOGI(audio_receiver->log, "  rate = %d", audio_header->rate);
	CHIAKI_LOGI(audio_receiver->log, "  frame size = %d", audio_header->frame_size);
	CHIAKI_LOGI(audio_receiver->log, "  unknown = %d", audio_header->unknown);

	header_cb = audio_receiver->session->audio_sink.header_cb;
	header_cb_user = audio_receiver->session->audio_sink.user;

	audio_receiver->frame_index_prev = 0;
	audio_receiver->next_frame_index = 0;
	audio_receiver->next_frame_index_valid = false;
	audio_receiver->playback_started = false;
	audio_receiver->frame_index_startup = true;
	chiaki_audio_receiver_clear_jitter_buffer(audio_receiver);

	if(header_cb)
		header_cb(audio_header, header_cb_user);

	err = chiaki_mutex_unlock(&audio_receiver->mutex);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(audio_receiver->log, "Failed to unlock audio receiver mutex: %s", chiaki_error_string(err));
		return;
	}
}

CHIAKI_EXPORT void chiaki_audio_receiver_av_packet(ChiakiAudioReceiver *audio_receiver, ChiakiTakionAVPacket *packet)
{
	if(packet->is_haptics) audio_receiver->haptic_stats.datagrams++;
	if(packet->codec != 5)
	{
		if(packet->is_haptics) audio_receiver->haptic_stats.malformed_datagrams++;
		CHIAKI_LOGE(audio_receiver->log, "Received Audio Packet with unknown Codec");
		return;
	}

	uint8_t source_units_count = chiaki_takion_av_packet_audio_source_units_count(packet);
	uint8_t fec_units_count = chiaki_takion_av_packet_audio_fec_units_count(packet);
	uint8_t unit_size = chiaki_takion_av_packet_audio_unit_size(packet);

	if(!packet->data_size)
	{
		if(packet->is_haptics) audio_receiver->haptic_stats.malformed_datagrams++;
		CHIAKI_LOGE(audio_receiver->log, "Audio AV Packet is empty");
		return;
	}

	if((uint16_t)fec_units_count + (uint16_t)source_units_count != packet->units_in_frame_total)
	{
		if(packet->is_haptics) audio_receiver->haptic_stats.malformed_datagrams++;
		CHIAKI_LOGE(audio_receiver->log, "Source Units + FEC Units != Total Units in Audio AV Packet");
		return;
	}

	if(packet->data_size != (size_t)unit_size * (size_t)packet->units_in_frame_total)
	{
		if(packet->is_haptics) audio_receiver->haptic_stats.malformed_datagrams++;
		CHIAKI_LOGE(audio_receiver->log, "Audio AV Packet size mismatch %#llx vs %#llx",
			(unsigned long long)packet->data_size,
			(unsigned long long)(unit_size * packet->units_in_frame_total));
		return;
	}

	if(packet->frame_index > (1 << 15))
		audio_receiver->frame_index_startup = false;

    // Stereo source units are followed by redundant older frames on the wire.
    // Deliver the older redundancy first, otherwise a new source unit may
    // trigger concealment before the missing frame in this very packet is
    // offered to the jitter buffer. Haptic FEC is also offered before source so
    // missing recent haptic frames can be recovered before advancing the cursor.
    size_t units = (size_t)source_units_count + fec_units_count;
    if(packet->is_haptics) {
        audio_receiver->haptic_stats.source_units += source_units_count;
        audio_receiver->haptic_stats.fec_units += fec_units_count;
    }
    bool local_frames = packet->audio_frame_ordered && !packet->is_haptics;
    // In the direct Local path, ingest every source and redundancy unit in a
    // datagram before considering a missing frame. This protects FEC and true
    // out-of-order arrivals without the redundant mixed packet-index queue.
    if(local_frames && chiaki_mutex_lock(&audio_receiver->mutex) != CHIAKI_ERR_SUCCESS) {
        return;
    }
    for(size_t order = 0; order < units; order++)
	{
        size_t i = (order + source_units_count) % units;
		ChiakiSeqNum16 frame_index;
		if(i < source_units_count)
			frame_index = packet->frame_index + i;
		else
		{
			size_t fec_index = i - source_units_count;
			if(audio_receiver->frame_index_startup && packet->frame_index + fec_index < fec_units_count + 1) {
                if(packet->is_haptics) audio_receiver->haptic_stats.startup_fec++;
                continue;
            }
			frame_index = packet->frame_index - fec_units_count + fec_index;
		}

        if(local_frames) {
            // A datagram may contain more units than the frame window.
            // Drain available ordered frames before ingesting more, keeping
            // the fixed eight-slot window instead of discarding a valid burst.
            if(audio_receiver->jitter_buffer_count == CHIAKI_AUDIO_JITTER_BUFFER_SIZE) {
                if(chiaki_mutex_unlock(&audio_receiver->mutex) != CHIAKI_ERR_SUCCESS)
                    return;
                chiaki_audio_receiver_drain_local(audio_receiver);
                if(chiaki_mutex_lock(&audio_receiver->mutex) != CHIAKI_ERR_SUCCESS)
                    return;
            }
            if(!audio_receiver->next_frame_index_valid || frame_index == audio_receiver->next_frame_index ||
                chiaki_seq_num_16_gt(frame_index, audio_receiver->next_frame_index))
                chiaki_audio_receiver_store_audio_frame_locked(audio_receiver, frame_index, packet->data + unit_size * i, unit_size);
        } else {
            chiaki_audio_receiver_frame(audio_receiver, frame_index, packet->is_haptics, i >= source_units_count, packet->data + unit_size * i, unit_size);
        }
    }
    if(local_frames) {
        if(chiaki_mutex_unlock(&audio_receiver->mutex) != CHIAKI_ERR_SUCCESS)
            return;
        chiaki_audio_receiver_drain_local(audio_receiver);
    }

	// Audio frame_index advances by source units, not by datagrams. Count each
    // original unit once; redundant FEC units are not new network arrivals.
    if(audio_receiver->packet_stats && !packet->is_haptics)
        for(uint8_t i = 0; i < source_units_count; i++)
            chiaki_packet_stats_push_seq(audio_receiver->packet_stats, (ChiakiSeqNum16)(packet->frame_index + i));
}

static void chiaki_audio_receiver_frame(ChiakiAudioReceiver *audio_receiver, ChiakiSeqNum16 frame_index, bool is_haptics, bool redundant, uint8_t *buf, size_t buf_size)
{
	while(true)
	{
		ChiakiAudioSinkFrame frame_cb = NULL;
		void *frame_cb_user = NULL;
		uint8_t *deliver_buf = NULL;
		size_t deliver_buf_size = 0;
		bool deliver_owned_buf = false;

		ChiakiErrorCode err = chiaki_mutex_lock(&audio_receiver->mutex);
		if(err != CHIAKI_ERR_SUCCESS)
		{
			if(is_haptics) audio_receiver->haptic_stats.lock_failed++;
			CHIAKI_LOGE(audio_receiver->log, "Failed to lock audio receiver mutex: %s", chiaki_error_string(err));
			return;
		}

		if(is_haptics)
		{
			if(!buf_size || buf_size % 4 != 0) {
                audio_receiver->haptic_stats.invalid_pcm++;
            } else if(!audio_receiver->next_frame_index_valid || chiaki_seq_num_16_gt(frame_index, audio_receiver->frame_index_prev))
            {
				if(!audio_receiver->next_frame_index_valid)
					CHIAKI_LOGI(audio_receiver->log, "Haptics: first validated native PCM unit (%zu bytes), sink=%s", buf_size,
						audio_receiver->session->haptics_sink.frame_cb ? "configured" : "missing");
				uint16_t advance = (uint16_t)(frame_index - audio_receiver->frame_index_prev);
                if(!audio_receiver->next_frame_index_valid || advance >= 64)
                    audio_receiver->haptic_stats.recent_frames = 1;
                else
                    audio_receiver->haptic_stats.recent_frames = (audio_receiver->haptic_stats.recent_frames << advance) | 1;
                audio_receiver->next_frame_index_valid = true;
                audio_receiver->frame_index_prev = frame_index;
				frame_cb = audio_receiver->session->haptics_sink.frame_cb;
				frame_cb_user = audio_receiver->session->haptics_sink.user;
				deliver_buf = buf;
				deliver_buf_size = buf_size;
                if(frame_cb) {
                    audio_receiver->haptic_stats.delivered++;
                    audio_receiver->haptic_stats.delivered_samples += buf_size / 4;
                    bool silent = true;
                    for(size_t j = 0; j < buf_size; j++) if(buf[j]) { silent = false; break; }
                    if(silent) audio_receiver->haptic_stats.silent++;
                } else audio_receiver->haptic_stats.missing_sink++;
            } else {
                uint16_t age = (uint16_t)(audio_receiver->frame_index_prev - frame_index);
                bool duplicate = age < 64 && (audio_receiver->haptic_stats.recent_frames & (UINT64_C(1) << age));
                if(redundant) {
                    if(duplicate) audio_receiver->haptic_stats.fec_duplicate++;
                    else audio_receiver->haptic_stats.fec_late++;
                } else {
                    if(duplicate) audio_receiver->haptic_stats.source_duplicate++;
                    else audio_receiver->haptic_stats.source_late++;
                }
            }
            err = chiaki_mutex_unlock(&audio_receiver->mutex);
			if(err != CHIAKI_ERR_SUCCESS)
			{
				CHIAKI_LOGE(audio_receiver->log, "Failed to unlock audio receiver mutex: %s", chiaki_error_string(err));
				return;
			}
			if(frame_cb)
				frame_cb(deliver_buf, deliver_buf_size, frame_cb_user);
			return;
		}

		if(buf)
		{
			if(audio_receiver->next_frame_index_valid && chiaki_seq_num_16_lt(frame_index, audio_receiver->next_frame_index))
				goto unlock_and_exit;

			if(!chiaki_audio_receiver_store_audio_frame_locked(audio_receiver, frame_index, buf, buf_size))
				goto unlock_and_exit;
			buf = NULL;
			buf_size = 0;
		}

		if(!audio_receiver->playback_started && audio_receiver->jitter_buffer_count >= CHIAKI_AUDIO_JITTER_PREFILL)
		{
			int oldest = chiaki_audio_receiver_find_oldest_audio_slot(audio_receiver);
			if(oldest >= 0)
			{
				audio_receiver->next_frame_index = audio_receiver->jitter_buffer[oldest].frame_index;
				audio_receiver->next_frame_index_valid = true;
				audio_receiver->playback_started = true;
			}
		}

		if(audio_receiver->playback_started && audio_receiver->next_frame_index_valid)
		{
			int slot = chiaki_audio_receiver_find_audio_slot(audio_receiver, audio_receiver->next_frame_index);
			if(slot >= 0)
			{
				frame_cb = audio_receiver->session->audio_sink.frame_cb;
				frame_cb_user = audio_receiver->session->audio_sink.user;
				deliver_buf = audio_receiver->jitter_buffer[slot].buf;
				deliver_buf_size = audio_receiver->jitter_buffer[slot].buf_size;
				deliver_owned_buf = true;
				audio_receiver->jitter_buffer[slot].buf = NULL;
				audio_receiver->jitter_buffer[slot].buf_size = 0;
				audio_receiver->jitter_buffer[slot].occupied = false;
				audio_receiver->jitter_buffer_count--;
				audio_receiver->frame_index_prev = audio_receiver->next_frame_index;
				audio_receiver->next_frame_index++;
			}
			else if(audio_receiver->jitter_buffer_count > 0)
			{
				int oldest = chiaki_audio_receiver_find_oldest_audio_slot(audio_receiver);
				int newest = chiaki_audio_receiver_find_newest_audio_slot(audio_receiver);
				bool newer_audio_buffered = oldest >= 0
					&& chiaki_seq_num_16_gt(audio_receiver->jitter_buffer[oldest].frame_index, audio_receiver->next_frame_index);
				bool can_conceal_loss = false;
				if(newer_audio_buffered && newest >= 0)
				{
					if(audio_receiver->jitter_buffer_count >= CHIAKI_AUDIO_JITTER_PREFILL)
					{
						ChiakiSeqNum16 required_lookahead = audio_receiver->next_frame_index + CHIAKI_AUDIO_JITTER_PREFILL;
						can_conceal_loss = chiaki_seq_num_16_gt(audio_receiver->jitter_buffer[newest].frame_index, required_lookahead - 1);
					}
					else
					{
						can_conceal_loss = true;
					}
				}
				if(can_conceal_loss)
				{
					frame_cb = audio_receiver->session->audio_sink.frame_cb;
					frame_cb_user = audio_receiver->session->audio_sink.user;
					deliver_buf = NULL;
					deliver_buf_size = 0;
					audio_receiver->frame_index_prev = audio_receiver->next_frame_index;
					audio_receiver->next_frame_index++;
				}
			}
		}

unlock_and_exit:
		err = chiaki_mutex_unlock(&audio_receiver->mutex);
		if(err != CHIAKI_ERR_SUCCESS)
		{
			CHIAKI_LOGE(audio_receiver->log, "Failed to unlock audio receiver mutex: %s", chiaki_error_string(err));
			if(deliver_owned_buf)
				free(deliver_buf);
			return;
		}

		if(!frame_cb)
			return;

		frame_cb(deliver_buf, deliver_buf_size, frame_cb_user);
		if(deliver_owned_buf)
			free(deliver_buf);
	}
}

// Direct Local audio has a single ordering owner. All units from this
// datagram (including FEC) are already stored when we enter this function.
// Release callbacks outside the mutex; never build up an unbounded number of
// concealments on a stream discontinuity.
static void chiaki_audio_receiver_drain_local(ChiakiAudioReceiver *r)
{
    for(;;) {
        if(chiaki_mutex_lock(&r->mutex) != CHIAKI_ERR_SUCCESS)
            return;
        if(!r->playback_started && r->jitter_buffer_count >= CHIAKI_AUDIO_JITTER_PREFILL) {
            int oldest = chiaki_audio_receiver_find_oldest_audio_slot(r);
            if(oldest >= 0) {
                r->next_frame_index = r->jitter_buffer[oldest].frame_index;
                r->next_frame_index_valid = true;
                r->playback_started = true;
            }
        }

        ChiakiAudioSinkFrame cb = r->session->audio_sink.frame_cb;
        void *user = r->session->audio_sink.user;
        uint8_t *buf = NULL;
        size_t size = 0;
        bool deliver = false;
        if(r->playback_started && r->next_frame_index_valid) {
            int slot = chiaki_audio_receiver_find_audio_slot(r, r->next_frame_index);
            if(slot < 0 && r->jitter_buffer_count > 0) {
                int oldest = chiaki_audio_receiver_find_oldest_audio_slot(r);
                int newest = chiaki_audio_receiver_find_newest_audio_slot(r);
                if(oldest >= 0 && newest >= 0 &&
                    chiaki_seq_num_16_gt(r->jitter_buffer[oldest].frame_index, r->next_frame_index)) {
                    uint16_t first_distance = (uint16_t)(r->jitter_buffer[oldest].frame_index - r->next_frame_index);
                    uint16_t newest_distance = (uint16_t)(r->jitter_buffer[newest].frame_index - r->next_frame_index);
                    if(first_distance > CHIAKI_AUDIO_JITTER_BUFFER_SIZE) {
                        // A large discontinuity cannot be recovered at this latency.
                        // Re-anchor to the earliest buffered frame instead of
                        // emitting hundreds of missing frames on the RX thread.
                        r->next_frame_index = r->jitter_buffer[oldest].frame_index;
                        slot = oldest;
                    } else if(newest_distance >= CHIAKI_AUDIO_LOCAL_LOOKAHEAD) {
                        // Allow up to two later frame indices for genuine
                        // reordering/FEC; a single later frame is not loss.
                        deliver = true; // existing sink concealment contract
                    }
                }
            }
            if(slot >= 0) {
                buf = r->jitter_buffer[slot].buf;
                size = r->jitter_buffer[slot].buf_size;
                r->jitter_buffer[slot].buf = NULL;
                r->jitter_buffer[slot].buf_size = 0;
                r->jitter_buffer[slot].occupied = false;
                --r->jitter_buffer_count;
                deliver = true;
            }
            if(deliver) {
                r->frame_index_prev = r->next_frame_index;
                ++r->next_frame_index;
            }
        }
        ChiakiErrorCode err = chiaki_mutex_unlock(&r->mutex);
        if(err != CHIAKI_ERR_SUCCESS || !deliver) {
            free(buf);
            return;
        }
        if(cb) cb(buf, size, user);
        free(buf);
    }
}

static void chiaki_audio_receiver_clear_jitter_buffer(ChiakiAudioReceiver *audio_receiver)
{
	for(size_t i = 0; i < CHIAKI_AUDIO_JITTER_BUFFER_SIZE; i++)
	{
		free(audio_receiver->jitter_buffer[i].buf);
		audio_receiver->jitter_buffer[i].buf = NULL;
		audio_receiver->jitter_buffer[i].buf_size = 0;
		audio_receiver->jitter_buffer[i].occupied = false;
	}
	audio_receiver->jitter_buffer_count = 0;
}

static int chiaki_audio_receiver_find_audio_slot(const ChiakiAudioReceiver *audio_receiver, ChiakiSeqNum16 frame_index)
{
	for(size_t i = 0; i < CHIAKI_AUDIO_JITTER_BUFFER_SIZE; i++)
	{
		if(audio_receiver->jitter_buffer[i].occupied && audio_receiver->jitter_buffer[i].frame_index == frame_index)
			return (int)i;
	}
	return -1;
}

static int chiaki_audio_receiver_find_oldest_audio_slot(const ChiakiAudioReceiver *audio_receiver)
{
	int oldest = -1;
	for(size_t i = 0; i < CHIAKI_AUDIO_JITTER_BUFFER_SIZE; i++)
	{
		if(!audio_receiver->jitter_buffer[i].occupied)
			continue;
		if(oldest < 0 || chiaki_seq_num_16_lt(audio_receiver->jitter_buffer[i].frame_index,
			audio_receiver->jitter_buffer[oldest].frame_index))
			oldest = (int)i;
	}
	return oldest;
}

static int chiaki_audio_receiver_find_newest_audio_slot(const ChiakiAudioReceiver *audio_receiver)
{
	int newest = -1;
	for(size_t i = 0; i < CHIAKI_AUDIO_JITTER_BUFFER_SIZE; i++)
	{
		if(!audio_receiver->jitter_buffer[i].occupied)
			continue;
		if(newest < 0 || chiaki_seq_num_16_gt(audio_receiver->jitter_buffer[i].frame_index,
			audio_receiver->jitter_buffer[newest].frame_index))
			newest = (int)i;
	}
	return newest;
}

static bool chiaki_audio_receiver_store_audio_frame_locked(ChiakiAudioReceiver *audio_receiver, ChiakiSeqNum16 frame_index, const uint8_t *buf, size_t buf_size)
{
	if(chiaki_audio_receiver_find_audio_slot(audio_receiver, frame_index) >= 0)
		return false;

	int free_slot = -1;
	for(size_t i = 0; i < CHIAKI_AUDIO_JITTER_BUFFER_SIZE; i++)
	{
		if(!audio_receiver->jitter_buffer[i].occupied)
		{
			free_slot = (int)i;
			break;
		}
	}

	if(free_slot < 0)
	{
		int newest = chiaki_audio_receiver_find_newest_audio_slot(audio_receiver);
		if(newest < 0)
			return false;
		if(!chiaki_seq_num_16_lt(frame_index, audio_receiver->jitter_buffer[newest].frame_index))
			return false;
		free(audio_receiver->jitter_buffer[newest].buf);
		audio_receiver->jitter_buffer[newest].buf = NULL;
		audio_receiver->jitter_buffer[newest].buf_size = 0;
		audio_receiver->jitter_buffer[newest].occupied = false;
		audio_receiver->jitter_buffer_count--;
		free_slot = newest;
	}

	uint8_t *copy = NULL;
	if(buf_size > 0)
	{
		copy = malloc(buf_size);
		if(!copy)
			return false;
		memcpy(copy, buf, buf_size);
	}

	audio_receiver->jitter_buffer[free_slot].occupied = true;
	audio_receiver->jitter_buffer[free_slot].frame_index = frame_index;
	audio_receiver->jitter_buffer[free_slot].buf = copy;
	audio_receiver->jitter_buffer[free_slot].buf_size = buf_size;
	audio_receiver->jitter_buffer_count++;
	return true;
}
