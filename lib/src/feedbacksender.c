// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include <chiaki/feedbacksender.h>
#include <chiaki/time.h>

#include <string.h>
#ifdef __ANDROID__
#include <sys/resource.h>
#endif

#define FEEDBACK_STATE_TIMEOUT_MIN_MS 4 // minimum time to wait between sending 2 packets
#define FEEDBACK_STATE_TIMEOUT_MAX_MS 200 // maximum time to wait between sending 2 packets

static unsigned int local_feedback_interval_ms = 1;
CHIAKI_EXPORT void chiaki_feedback_sender_set_local_interval(unsigned int ms)
{
    __atomic_store_n(&local_feedback_interval_ms, ms == 4 ? 4u : 1u, __ATOMIC_RELAXED);
}

#define FEEDBACK_HISTORY_BUFFER_SIZE 0x10
#define FEEDBACK_HISTORY_RESEND_EVENT_COUNT 0x4

static void *feedback_sender_thread_func(void *user);
static ChiakiErrorCode feedback_sender_send_state(ChiakiFeedbackSender *feedback_sender, const ChiakiControllerState *state);
static ChiakiErrorCode feedback_sender_send_history_packet(ChiakiFeedbackSender *feedback_sender, const uint8_t *buf, size_t buf_size);
static void feedback_sender_flush_history_locked(ChiakiFeedbackSender *feedback_sender);
static void feedback_sender_record_history(ChiakiFeedbackSender *feedback_sender, const ChiakiControllerState *state_prev, const ChiakiControllerState *state_now);

CHIAKI_EXPORT ChiakiErrorCode chiaki_feedback_sender_init(ChiakiFeedbackSender *feedback_sender, ChiakiTakion *takion)
{
	feedback_sender->log = takion->log;
	feedback_sender->takion = takion;

	chiaki_controller_state_set_idle(&feedback_sender->controller_state_prev);
	chiaki_controller_state_set_idle(&feedback_sender->controller_state_history_prev);
	chiaki_controller_state_set_idle(&feedback_sender->controller_state);

	feedback_sender->state_seq_num = 0;

	feedback_sender->history_seq_num = 0;
	feedback_sender->history_packet_begin = 0;
	feedback_sender->history_packet_len = 0;
	feedback_sender->should_stop = false;
	feedback_sender->controller_state_changed = false;
	feedback_sender->history_dirty = false;
	feedback_sender->lat_pending_since_us = 0;
	feedback_sender->lat_last_change_us = 0;
    feedback_sender->source_state_submitted_us = feedback_sender->source_state_us = feedback_sender->source_delay_sum_us = feedback_sender->source_delay_max_us = 0;
    feedback_sender->source_sends = 0;
    memset(feedback_sender->source_delay_histogram, 0, sizeof(feedback_sender->source_delay_histogram));
	feedback_sender->lat_stat_start_us = 0;
	feedback_sender->lat_changes = 0;
	feedback_sender->lat_interval_sum_us = 0;
	feedback_sender->lat_interval_max_us = 0;
	feedback_sender->lat_sends = 0;
	feedback_sender->lat_delay_sum_us = 0;
	feedback_sender->lat_delay_max_us = 0;
	ChiakiErrorCode err = chiaki_feedback_history_buffer_init(&feedback_sender->history_buf, FEEDBACK_HISTORY_BUFFER_SIZE);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	err = chiaki_mutex_init(&feedback_sender->state_mutex, false);
	if(err != CHIAKI_ERR_SUCCESS)
		goto error_history_buffer;

	err = chiaki_cond_init(&feedback_sender->state_cond);
	if(err != CHIAKI_ERR_SUCCESS)
		goto error_mutex;

	err = chiaki_thread_create(&feedback_sender->thread, feedback_sender_thread_func, feedback_sender);
	if(err != CHIAKI_ERR_SUCCESS)
		goto error_cond;

	chiaki_thread_set_name(&feedback_sender->thread, "Chiaki Feedback Sender");

	return CHIAKI_ERR_SUCCESS;
error_cond:
	chiaki_cond_fini(&feedback_sender->state_cond);
error_mutex:
	chiaki_mutex_fini(&feedback_sender->state_mutex);
error_history_buffer:
	chiaki_feedback_history_buffer_fini(&feedback_sender->history_buf);
	return err;
}

CHIAKI_EXPORT void chiaki_feedback_sender_fini(ChiakiFeedbackSender *feedback_sender)
{
	chiaki_mutex_lock(&feedback_sender->state_mutex);
	feedback_sender->should_stop = true;
	chiaki_mutex_unlock(&feedback_sender->state_mutex);
	chiaki_cond_signal(&feedback_sender->state_cond);
	chiaki_thread_join(&feedback_sender->thread, NULL);
	chiaki_cond_fini(&feedback_sender->state_cond);
	chiaki_mutex_fini(&feedback_sender->state_mutex);
	chiaki_feedback_history_buffer_fini(&feedback_sender->history_buf);
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_feedback_sender_set_controller_state(ChiakiFeedbackSender *feedback_sender, ChiakiControllerState *state)
{
    return chiaki_feedback_sender_set_controller_state_timed(feedback_sender, state, 0);
}
CHIAKI_EXPORT ChiakiErrorCode chiaki_feedback_sender_set_controller_state_timed(ChiakiFeedbackSender *feedback_sender, ChiakiControllerState *state, uint64_t source_us)
{
	ChiakiErrorCode err = chiaki_mutex_lock(&feedback_sender->state_mutex);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	if(chiaki_controller_state_equals(&feedback_sender->controller_state, state))
	{
		chiaki_mutex_unlock(&feedback_sender->state_mutex);
		return CHIAKI_ERR_SUCCESS;
	}

	{
		// NIXANI: Latency: interval between controller state changes handed to the sender, and when the oldest unsent one arrived
		uint64_t now_us = chiaki_time_now_monotonic_us();
		if(feedback_sender->lat_last_change_us)
		{
			uint64_t d = now_us - feedback_sender->lat_last_change_us;
			feedback_sender->lat_interval_sum_us += d;
			if(d > feedback_sender->lat_interval_max_us)
				feedback_sender->lat_interval_max_us = d;
		}
		feedback_sender->lat_last_change_us = now_us;
		feedback_sender->lat_changes++;
		if(feedback_sender->lat_pending_since_us == 0)
			feedback_sender->lat_pending_since_us = now_us;
	}
	feedback_sender->source_state_us = source_us;
	feedback_sender->source_state_submitted_us = source_us ? chiaki_time_now_monotonic_us() : 0;
	feedback_sender->controller_state = *state;
	feedback_sender_record_history(feedback_sender, &feedback_sender->controller_state_history_prev, &feedback_sender->controller_state);
	feedback_sender_flush_history_locked(feedback_sender);
	feedback_sender->controller_state_history_prev = feedback_sender->controller_state;
	feedback_sender->controller_state_changed = true;

	chiaki_mutex_unlock(&feedback_sender->state_mutex);
	chiaki_cond_signal(&feedback_sender->state_cond);

	return CHIAKI_ERR_SUCCESS;
}

static bool controller_state_equals_for_feedback_state(ChiakiControllerState *a, ChiakiControllerState *b)
{
	if(!(a->left_x == b->left_x
		&& a->left_y == b->left_y
		&& a->right_x == b->right_x
		&& a->right_y == b->right_y))
		return false;
#define CHECKF(n) if(a->n < b->n - 0.0000001f || a->n > b->n + 0.0000001f) return false
	CHECKF(gyro_x);
	CHECKF(gyro_y);
	CHECKF(gyro_z);
	CHECKF(accel_x);
	CHECKF(accel_y);
	CHECKF(accel_z);
	CHECKF(orient_x);
	CHECKF(orient_y);
	CHECKF(orient_z);
	CHECKF(orient_w);
#undef CHECKF
	return true;
}

static ChiakiErrorCode feedback_sender_send_state(ChiakiFeedbackSender *feedback_sender, const ChiakiControllerState *state)
{
	ChiakiFeedbackState feedback_state;
	feedback_state.left_x = state->left_x;
	feedback_state.left_y = state->left_y;
	feedback_state.right_x = state->right_x;
	feedback_state.right_y = state->right_y;
	feedback_state.gyro_x = state->gyro_x;
	feedback_state.gyro_y = state->gyro_y;
	feedback_state.gyro_z = state->gyro_z;
	feedback_state.accel_x = state->accel_x;
	feedback_state.accel_y = state->accel_y;
	feedback_state.accel_z = state->accel_z;

	feedback_state.orient_x = state->orient_x;
	feedback_state.orient_y = state->orient_y;
	feedback_state.orient_z = state->orient_z;
	feedback_state.orient_w = state->orient_w;

	ChiakiErrorCode err = chiaki_takion_send_feedback_state(feedback_sender->takion, feedback_sender->state_seq_num++, &feedback_state);
	if(err != CHIAKI_ERR_SUCCESS)
		CHIAKI_LOGE(feedback_sender->log, "FeedbackSender failed to send Feedback State");
	return err;
}

static ChiakiErrorCode feedback_sender_send_history_packet(ChiakiFeedbackSender *feedback_sender, const uint8_t *buf, size_t buf_size)
{
	//CHIAKI_LOGD(feedback_sender->log, "Feedback History:");
	//chiaki_log_hexdump(feedback_sender->log, CHIAKI_LOG_DEBUG, buf, buf_size);
	ChiakiErrorCode err = chiaki_takion_send_feedback_history(feedback_sender->takion, feedback_sender->history_seq_num++, (uint8_t *)buf, buf_size);
	if(err != CHIAKI_ERR_SUCCESS)
		CHIAKI_LOGE(feedback_sender->log, "FeedbackSender failed to send Feedback History");
	return err;
}

static void feedback_sender_flush_history_locked(ChiakiFeedbackSender *feedback_sender)
{
	if(!feedback_sender->history_dirty)
		return;

	size_t packet_index = (feedback_sender->history_packet_begin + feedback_sender->history_packet_len)
		% CHIAKI_FEEDBACK_HISTORY_PACKET_QUEUE_SIZE;
	size_t packet_size = CHIAKI_FEEDBACK_HISTORY_PACKET_BUF_SIZE;
	ChiakiErrorCode err = chiaki_feedback_history_buffer_format(
			&feedback_sender->history_buf,
			feedback_sender->history_packets[packet_index],
			&packet_size);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(feedback_sender->log, "Feedback Sender failed to format history buffer");
		return;
	}

	if(feedback_sender->history_packet_len < CHIAKI_FEEDBACK_HISTORY_PACKET_QUEUE_SIZE)
	{
		feedback_sender->history_packet_sizes[packet_index] = packet_size;
		feedback_sender->history_packet_len++;
	}
	else
	{
		feedback_sender->history_packet_sizes[feedback_sender->history_packet_begin] = packet_size;
		memcpy(
			feedback_sender->history_packets[feedback_sender->history_packet_begin],
			feedback_sender->history_packets[packet_index],
			packet_size);
		feedback_sender->history_packet_begin = (feedback_sender->history_packet_begin + 1)
			% CHIAKI_FEEDBACK_HISTORY_PACKET_QUEUE_SIZE;
		CHIAKI_LOGW(feedback_sender->log, "Feedback Sender history packet queue overflow");
	}

	if(feedback_sender->history_buf.len > FEEDBACK_HISTORY_RESEND_EVENT_COUNT)
		feedback_sender->history_buf.len = FEEDBACK_HISTORY_RESEND_EVENT_COUNT;
	feedback_sender->history_dirty = false;
}

static void feedback_sender_record_history(ChiakiFeedbackSender *feedback_sender, const ChiakiControllerState *state_prev, const ChiakiControllerState *state_now)
{
	for(size_t i=0; i<CHIAKI_CONTROLLER_TOUCHES_MAX; i++)
	{
		if(state_prev->touches[i].id != state_now->touches[i].id && state_prev->touches[i].id >= 0)
		{
			ChiakiFeedbackHistoryEvent event;
			chiaki_feedback_history_event_set_touchpad(&event, false, (uint8_t)state_prev->touches[i].id,
					state_prev->touches[i].x, state_prev->touches[i].y);
			chiaki_feedback_history_buffer_push(&feedback_sender->history_buf, &event);
			feedback_sender->history_dirty = true;
		}
		else if(state_now->touches[i].id >= 0
				&& (state_prev->touches[i].id != state_now->touches[i].id
					|| state_prev->touches[i].x != state_now->touches[i].x
					|| state_prev->touches[i].y != state_now->touches[i].y))
		{
			ChiakiFeedbackHistoryEvent event;
			chiaki_feedback_history_event_set_touchpad(&event, true, (uint8_t)state_now->touches[i].id,
					state_now->touches[i].x, state_now->touches[i].y);
			chiaki_feedback_history_buffer_push(&feedback_sender->history_buf, &event);
			feedback_sender->history_dirty = true;
		}
	}

	uint64_t buttons_prev = state_prev->buttons;
	uint64_t buttons_now = state_now->buttons;
	for(uint8_t i=0; i<CHIAKI_CONTROLLER_BUTTONS_COUNT; i++)
	{
		uint64_t button_id = 1 << i;
		bool prev = buttons_prev & button_id;
		bool now = buttons_now & button_id;
		if(prev != now)
		{
			ChiakiFeedbackHistoryEvent event;
			ChiakiErrorCode err = chiaki_feedback_history_event_set_button(&event, button_id, now ? 0xff : 0);
			if(err != CHIAKI_ERR_SUCCESS)
			{
				CHIAKI_LOGE(feedback_sender->log, "Feedback Sender failed to format button history event for button id %llu", (unsigned long long)button_id);
				continue;
			}
			chiaki_feedback_history_buffer_push(&feedback_sender->history_buf, &event);
			feedback_sender->history_dirty = true;
		}
	}

	if(state_prev->l2_state != state_now->l2_state)
	{
		ChiakiFeedbackHistoryEvent event;
		ChiakiErrorCode err = chiaki_feedback_history_event_set_button(&event, CHIAKI_CONTROLLER_ANALOG_BUTTON_L2, state_now->l2_state);
		if(err == CHIAKI_ERR_SUCCESS)
		{
			chiaki_feedback_history_buffer_push(&feedback_sender->history_buf, &event);
			feedback_sender->history_dirty = true;
		}
		else
			CHIAKI_LOGE(feedback_sender->log, "Feedback Sender failed to format button history event for L2");
	}

	if(state_prev->r2_state != state_now->r2_state)
	{
		ChiakiFeedbackHistoryEvent event;
		ChiakiErrorCode err = chiaki_feedback_history_event_set_button(&event, CHIAKI_CONTROLLER_ANALOG_BUTTON_R2, state_now->r2_state);
		if(err == CHIAKI_ERR_SUCCESS)
		{
			chiaki_feedback_history_buffer_push(&feedback_sender->history_buf, &event);
			feedback_sender->history_dirty = true;
		}
		else
			CHIAKI_LOGE(feedback_sender->log, "Feedback Sender failed to format button history event for R2");
	}
}

static bool state_cond_check(void *user)
{
	ChiakiFeedbackSender *feedback_sender = user;
	return feedback_sender->should_stop
		|| feedback_sender->controller_state_changed;
}

static bool urgent_feedback_pending(void *user)
{
	ChiakiFeedbackSender *sender = user;
	return sender->should_stop || sender->history_packet_len > 0;
}

static void *feedback_sender_thread_func(void *user)
{
	ChiakiFeedbackSender *feedback_sender = user;
	chiaki_thread_set_affinity(CHIAKI_THREAD_NAME_FEEDBACK);
#ifdef __ANDROID__
	setpriority(PRIO_PROCESS, 0, -8);
#endif

	ChiakiErrorCode err = chiaki_mutex_lock(&feedback_sender->state_mutex);
	if(err != CHIAKI_ERR_SUCCESS)
		return NULL;

	// Keep the legacy minimum on Away/high RTT paths. A healthy direct LAN
	// can dispatch changed stick state after a 1 ms guard rather than 4 ms.
	const uint64_t min_state_interval_ms = chiaki_feedback_local_interval(
        feedback_sender->takion->direct_low_rtt_audio && feedback_sender->takion->path_rtt_us > 0 &&
        feedback_sender->takion->path_rtt_us <= 8000,
        __atomic_load_n(&local_feedback_interval_ms, __ATOMIC_RELAXED));
	CHIAKI_LOGI(feedback_sender->log, "Controller feedback minimum state interval: %llu ms (event-driven; history unchanged)", (unsigned long long)min_state_interval_ms);
	uint64_t last_feedback_state_ms = chiaki_time_now_monotonic_ms();
    uint64_t recovery_state_sends = 0;
    uint64_t worst_event_us = 0, worst_before_native_us = 0, worst_native_queue_us = 0, worst_send_us = 0;
    uint64_t ab_state_sends = 0, ab_history_sends = 0, ab_source_sends = 0, ab_source_sum = 0, ab_source_max = 0;
	while(true)
	{
		if(feedback_sender->controller_state_changed && feedback_sender->history_packet_len == 0)
		{
			uint64_t elapsed = chiaki_time_now_monotonic_ms() - last_feedback_state_ms;
			if(elapsed < min_state_interval_ms)
			{
				err = chiaki_cond_timedwait_pred(&feedback_sender->state_cond, &feedback_sender->state_mutex,
					min_state_interval_ms - elapsed, urgent_feedback_pending, feedback_sender);
				if(err != CHIAKI_ERR_SUCCESS && err != CHIAKI_ERR_TIMEOUT)
					break;
			}
		}
		else if(feedback_sender->history_packet_len == 0)
		{
			uint64_t now_ms = chiaki_time_now_monotonic_ms();
			uint64_t next_timeout = FEEDBACK_STATE_TIMEOUT_MAX_MS;
			if(now_ms - last_feedback_state_ms < FEEDBACK_STATE_TIMEOUT_MAX_MS)
				next_timeout = FEEDBACK_STATE_TIMEOUT_MAX_MS - (now_ms - last_feedback_state_ms);
            if(feedback_sender->takion->away_path && next_timeout > 50) next_timeout = 50;

			err = chiaki_cond_timedwait_pred(&feedback_sender->state_cond, &feedback_sender->state_mutex, next_timeout, state_cond_check, feedback_sender);
			if(err != CHIAKI_ERR_SUCCESS && err != CHIAKI_ERR_TIMEOUT)
				break;
		}
		else
		{
			err = CHIAKI_ERR_SUCCESS;
		}

		if(feedback_sender->should_stop)
			break;

		uint64_t now_ms = chiaki_time_now_monotonic_ms();
		uint64_t pending_us = feedback_sender->takion->away_path ?
            __atomic_load_n(&feedback_sender->takion->control_pending_since_us, __ATOMIC_ACQUIRE) : 0;
        uint64_t sample_now_us = chiaki_time_now_monotonic_us();
        bool resend_full = pending_us && sample_now_us >= pending_us &&
            sample_now_us - pending_us >= 200000u && now_ms - last_feedback_state_ms >= 50u;
        bool send_feedback_state = resend_full || now_ms - last_feedback_state_ms >= FEEDBACK_STATE_TIMEOUT_MAX_MS;
		ChiakiControllerState state_now = feedback_sender->controller_state;
		bool send_feedback_history = false;
        uint64_t source_us = 0, submitted_us = 0;
		uint8_t history_buf[CHIAKI_FEEDBACK_HISTORY_PACKET_BUF_SIZE];
		size_t history_buf_size = 0;

		if(feedback_sender->controller_state_changed && now_ms - last_feedback_state_ms >= min_state_interval_ms)
		{
			feedback_sender->controller_state_changed = false;
			send_feedback_state = true;
            source_us = feedback_sender->source_state_us;
            submitted_us = feedback_sender->source_state_submitted_us;
            feedback_sender->source_state_submitted_us = 0;
            feedback_sender->source_state_us = 0;

			// don't need to send feedback state if nothing relevant changed
			if(!resend_full && now_ms - last_feedback_state_ms < FEEDBACK_STATE_TIMEOUT_MAX_MS && controller_state_equals_for_feedback_state(&state_now, &feedback_sender->controller_state_prev))
				send_feedback_state = false;
		} // else: timeout

		if(feedback_sender->history_packet_len > 0)
		{
			size_t packet_index = feedback_sender->history_packet_begin;
			history_buf_size = feedback_sender->history_packet_sizes[packet_index];
			memcpy(history_buf, feedback_sender->history_packets[packet_index], history_buf_size);
			feedback_sender->history_packet_begin = (feedback_sender->history_packet_begin + 1)
				% CHIAKI_FEEDBACK_HISTORY_PACKET_QUEUE_SIZE;
			feedback_sender->history_packet_len--;
			send_feedback_history = true;
		}
		uint64_t lat_pending_us = (send_feedback_state || send_feedback_history) ? feedback_sender->lat_pending_since_us : 0;
		if(feedback_sender->history_packet_len == 0 && !feedback_sender->controller_state_changed)
			feedback_sender->lat_pending_since_us = 0;
		chiaki_mutex_unlock(&feedback_sender->state_mutex);

		uint64_t send_start_us = source_us ? chiaki_time_now_monotonic_us() : 0;
		bool state_sent = send_feedback_state && feedback_sender_send_state(feedback_sender, &state_now) == CHIAKI_ERR_SUCCESS;
        uint64_t state_sent_us = state_sent && source_us ? chiaki_time_now_monotonic_us() : 0;
		bool history_sent = send_feedback_history && feedback_sender_send_history_packet(feedback_sender, history_buf, history_buf_size) == CHIAKI_ERR_SUCCESS;
        if(state_sent) { ++ab_state_sends; if(resend_full) ++recovery_state_sends; }
        if(history_sent) ++ab_history_sends;

		err = chiaki_mutex_lock(&feedback_sender->state_mutex);
		if(err != CHIAKI_ERR_SUCCESS)
			return NULL;
		{
			// NIXANI: Latency: time from the change arriving to the packet having been sent; report every 5 s
			uint64_t now_us = chiaki_time_now_monotonic_us();
			if(state_sent_us && state_sent_us >= source_us) {
                uint64_t elapsed = state_sent_us - source_us;
                if(elapsed > worst_event_us && submitted_us >= source_us && send_start_us >= submitted_us && state_sent_us >= send_start_us) {
                    worst_event_us = elapsed;
                    worst_before_native_us = submitted_us - source_us;
                    worst_native_queue_us = send_start_us - submitted_us;
                    worst_send_us = state_sent_us - send_start_us;
                }
                ab_source_sends++; ab_source_sum += elapsed;
                if(elapsed > ab_source_max) ab_source_max = elapsed;
                feedback_sender->source_sends++;
                feedback_sender->source_delay_sum_us += elapsed;
                uint64_t bin = elapsed / 1000 + (elapsed % 1000 != 0);
                feedback_sender->source_delay_histogram[bin <= 1000 ? bin : 1001]++;
                if(elapsed > feedback_sender->source_delay_max_us) feedback_sender->source_delay_max_us = elapsed;
            }
            if(lat_pending_us && (state_sent || history_sent))
			{
				uint64_t d = now_us - lat_pending_us;
				feedback_sender->lat_sends++;
				feedback_sender->lat_delay_sum_us += d;
				if(d > feedback_sender->lat_delay_max_us)
					feedback_sender->lat_delay_max_us = d;
			}
			if(feedback_sender->lat_stat_start_us == 0)
				feedback_sender->lat_stat_start_us = now_us;
			if(now_us - feedback_sender->lat_stat_start_us >= 5000000)
			{
				if(feedback_sender->lat_changes > 0)
				{
					uint32_t n = feedback_sender->lat_changes;
					CHIAKI_LOGI(feedback_sender->log, "Latency: input send: %u controller change(s) in 5 s, interval between changes avg %.1f ms max %.1f ms; change -> packet sent avg %.2f ms max %.2f ms (%u packet(s))",
						(unsigned)n, n > 1 ? (double)feedback_sender->lat_interval_sum_us / (n - 1) / 1000.0 : 0.0, feedback_sender->lat_interval_max_us / 1000.0,
						feedback_sender->lat_sends ? (double)feedback_sender->lat_delay_sum_us / feedback_sender->lat_sends / 1000.0 : 0.0,
						feedback_sender->lat_delay_max_us / 1000.0, (unsigned)feedback_sender->lat_sends);
				}
				if(feedback_sender->takion->away_path)
                    CHIAKI_LOGI(feedback_sender->log, "Away input recovery: cumulative full states sent=%llu, recovery refresh=%llu, reliable control ACKs=%llu; stick feedback datagrams have no individual ACK",
                        (unsigned long long)ab_state_sends, (unsigned long long)recovery_state_sends,
                        (unsigned long long)__atomic_load_n(&feedback_sender->takion->control_packets_acked, __ATOMIC_RELAXED));
                if(worst_event_us) {
                    CHIAKI_LOGI(feedback_sender->log, "Controller: worst measured event-to-send sample %.2f ms: event timestamp -> native state %.2f ms, native queue %.2f ms, send call %.2f ms (not console latency)",
                        worst_event_us / 1000.0, worst_before_native_us / 1000.0, worst_native_queue_us / 1000.0, worst_send_us / 1000.0);
                    worst_event_us = 0;
                }
                if(feedback_sender->source_sends) {
                    uint64_t rank = ((uint64_t)feedback_sender->source_sends * 99 + 99) / 100;
                    uint64_t count = 0;
                    unsigned int bin = 0;
                    for(; bin < 1001; bin++) {
                        count += feedback_sender->source_delay_histogram[bin];
                        if(count >= rank) break;
                    }
                    CHIAKI_LOGI(feedback_sender->log, "Controller: Android joystick event to state packet sent avg %.2f ms p99 %s%u ms max %.2f ms (%u measured sends; 1 ms histogram upper bound, no wire/console delay)",
                        (double)feedback_sender->source_delay_sum_us / feedback_sender->source_sends / 1000.0,
                        bin == 1001 ? ">" : "<=", bin == 1001 ? 1000 : bin,
                        feedback_sender->source_delay_max_us / 1000.0, feedback_sender->source_sends);
                } else {
                    CHIAKI_LOGI(feedback_sender->log, "Controller: Android event to state packet sent unavailable (0 measured sends)");
                }
                memset(feedback_sender->source_delay_histogram, 0, sizeof(feedback_sender->source_delay_histogram));
                feedback_sender->source_delay_sum_us = feedback_sender->source_delay_max_us = 0;
                feedback_sender->source_sends = 0;
                feedback_sender->lat_stat_start_us = now_us;
                feedback_sender->lat_changes = 0;
				feedback_sender->lat_interval_sum_us = 0;
				feedback_sender->lat_interval_max_us = 0;
				feedback_sender->lat_sends = 0;
				feedback_sender->lat_delay_sum_us = 0;
				feedback_sender->lat_delay_max_us = 0;
			}
		}
		if(send_feedback_state)
		{
			if(state_sent)
				feedback_sender->controller_state_prev = state_now;
			else
				// Retry the latest state on the normal paced worker, not the stale snapshot.
				feedback_sender->controller_state_changed = true;
			last_feedback_state_ms = chiaki_time_now_monotonic_ms();
		}
	}

	chiaki_mutex_unlock(&feedback_sender->state_mutex);
    CHIAKI_LOGI(feedback_sender->log, "Feedback A/B native session: effective guard=%llu ms, state sends=%llu, history sends=%llu, joystick timestamp samples=%llu, event-to-send avg_us=%llu max_us=%llu (0 samples means unavailable)",
        (unsigned long long)min_state_interval_ms, (unsigned long long)ab_state_sends, (unsigned long long)ab_history_sends,
        (unsigned long long)ab_source_sends, (unsigned long long)(ab_source_sends ? ab_source_sum / ab_source_sends : 0), (unsigned long long)ab_source_max);

	return NULL;
}
