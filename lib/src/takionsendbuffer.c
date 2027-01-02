// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#ifndef CHIAKI_UNIT_TEST

#include <chiaki/takionsendbuffer.h>
#include <chiaki/takion.h>
#include <chiaki/time.h>
#include <chiaki/controlrtt.h>

#include <string.h>
#include <assert.h>
#ifdef __ANDROID__
#include <sys/resource.h>
#endif

#define TAKION_DATA_RESEND_TIMEOUT_MS 200
#define TAKION_DATA_RESEND_WAKEUP_TIMEOUT_MS (TAKION_DATA_RESEND_TIMEOUT_MS/2)
#define TAKION_DATA_RESEND_TRIES_MAX 25
#define TAKION_SEND_BUFFER_SIZE 16

#endif

struct chiaki_takion_send_buffer_packet_t
{
	ChiakiSeqNum32 seq_num;
	uint64_t tries;
	uint64_t last_send_ms; // chiaki_time_now_monotonic_ms()
	uint64_t first_send_us;
	uint64_t mac_lock_wait_us;
	uint8_t *buf;
	size_t buf_size;
}; // ChiakiTakionSendBufferPacket

#ifndef CHIAKI_UNIT_TEST

static void *takion_send_buffer_thread_func(void *user);

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_buffer_init(ChiakiTakionSendBuffer *send_buffer, ChiakiTakion *takion, size_t size)
{
	send_buffer->takion = takion;
	send_buffer->log = takion ? takion->log : NULL;

	send_buffer->packets = calloc(size, sizeof(ChiakiTakionSendBufferPacket));
	if(!send_buffer->packets)
		return CHIAKI_ERR_MEMORY;
	send_buffer->packets_size = size;
	send_buffer->packets_count = 0;

	send_buffer->should_stop = false;

	ChiakiErrorCode err = chiaki_mutex_init(&send_buffer->mutex, false);
	if(err != CHIAKI_ERR_SUCCESS)
		goto error_packets;

	err = chiaki_cond_init(&send_buffer->cond);
	if(err != CHIAKI_ERR_SUCCESS)
		goto error_mutex;

	err = chiaki_thread_create(&send_buffer->thread, takion_send_buffer_thread_func, send_buffer);
	if(err != CHIAKI_ERR_SUCCESS)
		goto error_cond;

	chiaki_thread_set_name(&send_buffer->thread, "Chiaki Takion Send Buffer");

	return CHIAKI_ERR_SUCCESS;
error_cond:
	chiaki_cond_fini(&send_buffer->cond);
error_mutex:
	chiaki_mutex_fini(&send_buffer->mutex);
error_packets:
	free(send_buffer->packets);
	return err;
}

CHIAKI_EXPORT void chiaki_takion_send_buffer_fini(ChiakiTakionSendBuffer *send_buffer)
{
	send_buffer->should_stop = true;
	ChiakiErrorCode err = chiaki_cond_signal(&send_buffer->cond);
	assert(err == CHIAKI_ERR_SUCCESS);
	err = chiaki_thread_join(&send_buffer->thread, NULL);
	assert(err == CHIAKI_ERR_SUCCESS);

	for(size_t i=0; i<send_buffer->packets_count; i++)
		free(send_buffer->packets[i].buf);

	chiaki_cond_fini(&send_buffer->cond);
	chiaki_mutex_fini(&send_buffer->mutex);
	free(send_buffer->packets);
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_buffer_push(ChiakiTakionSendBuffer *send_buffer, ChiakiSeqNum32 seq_num, uint8_t *buf, size_t buf_size)
{
	return chiaki_takion_send_buffer_push_timed(send_buffer, seq_num, buf, buf_size, 0);
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_buffer_push_timed(ChiakiTakionSendBuffer *send_buffer, ChiakiSeqNum32 seq_num, uint8_t *buf, size_t buf_size, uint64_t sent_us)
{
	return chiaki_takion_send_buffer_push_diagnostic(send_buffer, seq_num, buf, buf_size, sent_us, 0);
}

static void publish_control_pending(ChiakiTakionSendBuffer *buffer)
{
    if(!buffer->takion || !buffer->takion->away_path) return;
    uint64_t oldest = 0;
    for(size_t i = 0; i < buffer->packets_count; i++) {
        uint64_t sent = buffer->packets[i].first_send_us;
        if(sent && (!oldest || sent < oldest)) oldest = sent;
    }
    __atomic_store_n(&buffer->takion->control_pending_since_us, oldest, __ATOMIC_RELEASE);
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_buffer_push_diagnostic(ChiakiTakionSendBuffer *send_buffer, ChiakiSeqNum32 seq_num, uint8_t *buf, size_t buf_size, uint64_t sent_us, uint64_t mac_lock_wait_us)
{
	ChiakiErrorCode err = chiaki_mutex_lock(&send_buffer->mutex);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	if(send_buffer->packets_count >= send_buffer->packets_size)
	{
		CHIAKI_LOGE(send_buffer->log, "Takion Send Buffer overflow");
		err = CHIAKI_ERR_OVERFLOW;
		goto beach;
	}

	for(size_t i=0; i<send_buffer->packets_count; i++)
	{
		if(send_buffer->packets[i].seq_num == seq_num)
		{
			CHIAKI_LOGE(send_buffer->log, "Tried to push duplicate seqnum into Takion Send Buffer");
			err = CHIAKI_ERR_INVALID_DATA;
			goto beach;
		}
	}

	ChiakiTakionSendBufferPacket *packet = &send_buffer->packets[send_buffer->packets_count++];
	packet->seq_num = seq_num;
	packet->tries = 0;
	packet->first_send_us = sent_us;
	packet->mac_lock_wait_us = mac_lock_wait_us;
	packet->last_send_ms = chiaki_time_now_monotonic_ms();
	packet->buf = buf;
	packet->buf_size = buf_size;
    publish_control_pending(send_buffer);

	CHIAKI_LOGV(send_buffer->log, "Pushed seq num %#llx into Takion Send Buffer", (unsigned long long)seq_num);

	if(send_buffer->packets_count == 1)
	{
		// buffer was empty before, so it will sleep without timeout => WAKE UP!!
		chiaki_cond_signal(&send_buffer->cond);
	}

beach:
	if(err != CHIAKI_ERR_SUCCESS)
		free(buf);
	chiaki_mutex_unlock(&send_buffer->mutex);
	return err;
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_buffer_ack(ChiakiTakionSendBuffer *send_buffer, ChiakiSeqNum32 seq_num, ChiakiSeqNum32 *acked_seq_nums, size_t *acked_seq_nums_count)
{
    return chiaki_takion_send_buffer_ack_timed(send_buffer, seq_num, acked_seq_nums, acked_seq_nums_count, chiaki_time_now_monotonic_us());
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_buffer_ack_timed(ChiakiTakionSendBuffer *send_buffer, ChiakiSeqNum32 seq_num, ChiakiSeqNum32 *acked_seq_nums, size_t *acked_seq_nums_count, uint64_t ack_observed_us)
{
    // Socket dequeue time in the same monotonic clock as transmit. Does not
    // subtract an estimated delay or claim kernel/NIC arrival time.
	ChiakiErrorCode err = chiaki_mutex_lock(&send_buffer->mutex);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	if(acked_seq_nums_count)
		*acked_seq_nums_count = 0;

	size_t i;
	size_t shift = 0; // amount to shift back
	size_t shift_start = SIZE_MAX;
	for(i=0; i<send_buffer->packets_count; i++)
	{
		if(send_buffer->packets[i].seq_num == seq_num || chiaki_seq_num_32_lt(send_buffer->packets[i].seq_num, seq_num))
		{
			if(acked_seq_nums && acked_seq_nums_count)
				acked_seq_nums[(*acked_seq_nums_count)++] = send_buffer->packets[i].seq_num;

			// Exact cumulative ACK of an original transmission only (Karn's rule).
			ChiakiTakionSendBufferPacket *packet = &send_buffer->packets[i];
			if(send_buffer->takion)
			{
				uint64_t now_us = ack_observed_us;
				uint64_t sample = chiaki_control_rtt_sample(packet->first_send_us, now_us, packet->tries, packet->seq_num == seq_num);
				if(sample)
				{
					__atomic_store_n(&send_buffer->takion->control_rtt_us, sample, __ATOMIC_RELAXED);
					__atomic_store_n(&send_buffer->takion->control_rtt_at_us, now_us, __ATOMIC_RELEASE);
					if(sample > __atomic_load_n(&send_buffer->takion->control_rtt_max_us, __ATOMIC_RELAXED))
						__atomic_store_n(&send_buffer->takion->control_rtt_max_us, sample, __ATOMIC_RELAXED);
					__atomic_add_fetch(&send_buffer->takion->control_rtt_samples, 1, __ATOMIC_RELEASE);
                if(sample > 10000u) {
                    uint64_t dispatched_us = chiaki_time_now_monotonic_us();
                    uint64_t slow_at = send_buffer->takion->last_slow_rx_at_us;
                    bool recent = slow_at && now_us >= slow_at && now_us - slow_at <= 100000u;
                    uint64_t wifi_at = __atomic_load_n(&send_buffer->takion->wifi_snapshot_at_us, __ATOMIC_ACQUIRE);
                    uint64_t wifi = __atomic_load_n(&send_buffer->takion->wifi_snapshot_packed, __ATOMIC_RELAXED);
                    bool wifi_known = wifi_at && now_us >= wifi_at;
                    CHIAKI_LOGI(send_buffer->log, "RTT spike: ACK monotonic_us=%llu rtt_us=%llu pre-send MAC lock wait_us=%llu ACK dequeue-to-handler_us=%llu recent_preceding_RX_slow_us=%llu Wi-Fi cached RSSI=%d dBm link=%d Mbps freq=%d MHz age_us=%lld (RSSI=-32768 or link/freq=-1 means unavailable; RX slow=0 means none >=4ms in preceding 100ms; not kernel arrival or causal attribution)",
                        (unsigned long long)now_us, (unsigned long long)sample, (unsigned long long)packet->mac_lock_wait_us,
                        (unsigned long long)(dispatched_us >= now_us ? dispatched_us - now_us : 0),
                        (unsigned long long)(recent ? send_buffer->takion->last_slow_rx_duration_us : 0),
                        wifi_known ? (int)(int16_t)wifi : -32768, wifi_known ? (int)(int16_t)(wifi >> 16) : -1,
                        wifi_known ? (int)(int16_t)(wifi >> 32) : -1, wifi_known ? (long long)(now_us - wifi_at) : -1LL);
                }
				}
			}
			free(send_buffer->packets[i].buf);
			if(shift_start == SIZE_MAX)
			{
				// first shift
				shift_start = i;
				shift = 1;
			}
			else if(shift_start + shift == i)
			{
				// still in the same gap
				shift++;
			}
			else
			{
				// new gap, do shift
				memmove(send_buffer->packets + shift_start,
						send_buffer->packets + shift_start + shift,
						(i - (shift_start + shift)) * sizeof(ChiakiTakionSendBufferPacket));
				// start new shift
				shift_start = i - shift;
				shift++;
			}
		}
	}

	if(shift_start != SIZE_MAX)
	{
		// do final shift
		if(shift_start + shift < send_buffer->packets_count)
		{
			memmove(send_buffer->packets + shift_start,
					send_buffer->packets + shift_start + shift,
					(send_buffer->packets_count - (shift_start + shift)) * sizeof(ChiakiTakionSendBufferPacket));
		}
		send_buffer->packets_count -= shift;
        if(send_buffer->takion && send_buffer->takion->away_path)
            __atomic_add_fetch(&send_buffer->takion->control_packets_acked, shift, __ATOMIC_RELAXED);
        publish_control_pending(send_buffer);
	}

	CHIAKI_LOGV(send_buffer->log, "Acked seq num %#llx from Takion Send Buffer", (unsigned long long)seq_num);

	chiaki_mutex_unlock(&send_buffer->mutex);
	return err;
}

static void takion_send_buffer_resend(ChiakiTakionSendBuffer *send_buffer);

static bool takion_send_buffer_check_pred_packets(void *user)
{
	ChiakiTakionSendBuffer *send_buffer = user;
	return send_buffer->should_stop;
}

static bool takion_send_buffer_check_pred_no_packets(void *user)
{
	ChiakiTakionSendBuffer *send_buffer = user;
	return send_buffer->should_stop || send_buffer->packets_count;
}

static void *takion_send_buffer_thread_func(void *user)
{
	ChiakiTakionSendBuffer *send_buffer = user;
	chiaki_thread_set_affinity(CHIAKI_THREAD_NAME_TAKION_SEND);
#ifdef __ANDROID__
	setpriority(PRIO_PROCESS, 0, -8);
#endif

	ChiakiErrorCode err = chiaki_mutex_lock(&send_buffer->mutex);
	if(err != CHIAKI_ERR_SUCCESS)
		return NULL;

	while(true)
	{
		if(send_buffer->packets_count) // if there are packets, wait with timeout
			err = chiaki_cond_timedwait_pred(&send_buffer->cond, &send_buffer->mutex, TAKION_DATA_RESEND_WAKEUP_TIMEOUT_MS, takion_send_buffer_check_pred_packets, send_buffer);
		else // if not, wait without timeout, but also wakeup if packets become available
			err = chiaki_cond_wait_pred(&send_buffer->cond, &send_buffer->mutex, takion_send_buffer_check_pred_no_packets, send_buffer);

		if(err != CHIAKI_ERR_SUCCESS && err != CHIAKI_ERR_TIMEOUT)
			break;

		if(send_buffer->should_stop)
			break;

		takion_send_buffer_resend(send_buffer);
	}
	chiaki_mutex_unlock(&send_buffer->mutex);

	return NULL;
}

static void takion_send_buffer_resend(ChiakiTakionSendBuffer *send_buffer)
{
	if(!send_buffer->takion)
		return;

	uint64_t now = chiaki_time_now_monotonic_ms();

	for(size_t i=0; i<send_buffer->packets_count; i++)
	{
		ChiakiTakionSendBufferPacket *packet = &send_buffer->packets[i];
		if(now - packet->last_send_ms > TAKION_DATA_RESEND_TIMEOUT_MS)
		{
			if(packet->tries >= TAKION_DATA_RESEND_TRIES_MAX)
			{
				CHIAKI_LOGI(send_buffer->log, "Hit max retries of %d tries... giving up on packet with seqnum %#llx", TAKION_DATA_RESEND_TRIES_MAX, (unsigned long long)packet->seq_num);
				// Expiry is NOT a cumulative ACK. Remove only this packet under
				// the existing mutex; other outstanding packets still need recovery.
				free(packet->buf);
				memmove(packet, packet + 1, (send_buffer->packets_count - i - 1) * sizeof(*packet));
				send_buffer->packets_count--;
                publish_control_pending(send_buffer);
				i--; // unsigned wrap at zero deliberately revisits index zero
				continue;
			}
			CHIAKI_LOGI(send_buffer->log, "Takion Send Buffer re-sending packet with seqnum %#llx, tries: %llu", (unsigned long long)packet->seq_num, (unsigned long long)packet->tries);
			packet->last_send_ms = now;
			chiaki_takion_send_raw(send_buffer->takion, packet->buf, packet->buf_size);
			packet->tries++;
		}
	}
}

#endif
