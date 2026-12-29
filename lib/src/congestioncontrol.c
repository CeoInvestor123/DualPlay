// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include <chiaki/congestioncontrol.h>
#include <chiaki/congestionpolicy.h>

#define CONGESTION_CONTROL_INTERVAL_MS 200

static void *congestion_control_thread_func(void *user)
{
	ChiakiCongestionControl *control = user;
	chiaki_thread_set_affinity(CHIAKI_THREAD_NAME_CONGESTION);

	ChiakiErrorCode err = chiaki_bool_pred_cond_lock(&control->stop_cond);
	if(err != CHIAKI_ERR_SUCCESS)
		return NULL;

	uint64_t pending_received = 0, pending_lost = 0;
	uint64_t report_received = 0, report_lost = 0;
	unsigned successful = 0, failed = 0, intervals = 0, stale_intervals = 0;
	uint64_t wire_received = 0, wire_lost = 0;
	uint64_t last_client_skips = 0;
	unsigned expired = 0;
	bool severe_loss = false;
	unsigned clean_intervals = 0;
	uint64_t baseline_rtt_us = 0;
	bool logged_flat_loss = false;
	bool saw_burst = false;
	bool logged_recovery = false;
	while(true)
	{
		err = chiaki_bool_pred_cond_timedwait(&control->stop_cond, CONGESTION_CONTROL_INTERVAL_MS);
		if(err != CHIAKI_ERR_TIMEOUT)
			break;

		uint64_t received;
		uint64_t lost;
		chiaki_packet_stats_get(control->stats, true, &received, &lost);
		// DUALPLAY: reorder timeouts are client-side drops. Do not report them to the console as network loss.
		uint64_t skips = control->takion->av_reorder_skips;
		uint64_t client_skips = skips >= last_client_skips ? skips - last_client_skips : 0;
		last_client_skips = skips;
		if(lost > client_skips)
			lost -= client_skips;
		else
			lost = 0;
		// Preserve real counts across failed sends; leave local interval loss unchanged.
		report_received += received;
		report_lost += lost;
		uint64_t measured_received = received + pending_received;
		uint64_t measured_lost = lost + pending_lost;
		ChiakiTakionCongestionPacket packet = { 0 };
		uint64_t total = received + lost;
		control->packet_loss = total > 0 ? (double)lost / total : 0;
		// Detect the first severe interval at the actual 200 ms feedback cadence,
		// not at the five-second Android summary. Keep the protocol cadence intact.
		if(total && control->packet_loss >= 0.10)
			clean_intervals = 0;
		if(total && control->packet_loss >= 0.10 && !severe_loss)
		{
			severe_loss = true;
			CHIAKI_LOGI(control->takion->log, "Congestion burst: %.1f%% loss in current 200 ms interval", control->packet_loss * 100.0);
		}
		else if(total && severe_loss)
		{
			// Debounce diagnostic clear messages only; never smooth or falsify wire packet counts.
			if(control->packet_loss < 0.03) clean_intervals++;
			else clean_intervals = 0;
			if(clean_intervals >= 3) {
				severe_loss = false;
				clean_intervals = 0;
				CHIAKI_LOGI(control->takion->log, "Congestion burst cleared after 3 populated clean intervals");
			}
		}
		received = measured_received;
		lost = measured_lost;
		total = received + lost;
		double report_loss = total > 0 ? (double)lost / total : 0;
		uint64_t rtt_us = __atomic_load_n(&control->takion->control_rtt_us, __ATOMIC_RELAXED);
		if(rtt_us && (!baseline_rtt_us || rtt_us < baseline_rtt_us))
			baseline_rtt_us = rtt_us;
		bool rtt_known = rtt_us && baseline_rtt_us;
		bool rtt_rising = chiaki_congestion_rtt_congested(rtt_us, baseline_rtt_us);
		if(lost && rtt_rising)
			saw_burst = true;
		if(lost && !chiaki_congestion_should_report_loss(rtt_known, rtt_rising))
		{
			if(!logged_flat_loss)
			{
				CHIAKI_LOGI(control->takion->log, "Congestion: network loss %.1f%% with flat RTT %llu us; not reported as congestion",
					report_loss * 100.0, (unsigned long long)rtt_us);
				logged_flat_loss = true;
			}
			saw_burst = true;
			received = total;
			lost = 0;
			report_loss = 0;
		}
		else if(chiaki_congestion_flat_rtt_recovered(saw_burst, rtt_known, rtt_rising))
		{
			if(!logged_recovery)
			{
				CHIAKI_LOGI(control->takion->log, "Congestion: flat RTT recovered after a burst; reporting no loss so the console target can rise");
				logged_recovery = true;
			}
			received = total;
			lost = 0;
			report_loss = 0;
			logged_flat_loss = false;
		}
		else if(rtt_rising)
		{
			logged_flat_loss = false;
			logged_recovery = false;
		}
		if(report_loss > control->packet_loss_max)
		{
			CHIAKI_LOGD(control->takion->log, "Clamping reported packet loss: measured=%.1f%% reported_max=%.1f%%",
				report_loss * 100.0, control->packet_loss_max * 100.0);
			lost = total * control->packet_loss_max;
			received = total - lost;
		}
		// Keep the loss ratio intact if counters exceed the packet's 16-bit fields.
		uint64_t max_count = received > lost ? received : lost;
		if(max_count > UINT16_MAX)
		{
			received = (uint64_t)((double)received * UINT16_MAX / max_count);
			lost = (uint64_t)((double)lost * UINT16_MAX / max_count);
		}
		packet.received = (uint16_t)received;
		packet.lost = (uint16_t)lost;
		CHIAKI_LOGV(control->takion->log, "Sending Congestion Control Packet, received: %u, lost: %u",
			(unsigned int)packet.received, (unsigned int)packet.lost);
		// The protocol accepts packet counts, not a direct encoder bitrate command.
		ChiakiErrorCode send_err = chiaki_takion_send_congestion(control->takion, &packet);
		if(send_err == CHIAKI_ERR_SUCCESS)
		{
			successful++;
			wire_received += packet.received;
			wire_lost += packet.lost;
			stale_intervals = 0;
			pending_received = 0;
			pending_lost = 0;
		}
		else
		{
			failed++;
			pending_received = measured_received;
			pending_lost = measured_lost;
			// Retain at most 600 ms of feedback; stale counts from a previous
			// cellular path must not dominate a recovered path.
			if(++stale_intervals >= 3)
			{
				pending_received = pending_lost = 0;
				stale_intervals = 0;
				expired++;
			}
			CHIAKI_LOGW(control->takion->log, "Congestion feedback send failed: %s", chiaki_error_string(send_err));
		}
		if(++intervals >= 25) {
			CHIAKI_LOGI(control->takion->log, "Congestion feedback: %u sent / %u failed; measured received=%llu lost=%llu; wire received=%llu lost=%llu; expired batches=%u (not an encoder command)", successful, failed, (unsigned long long)report_received, (unsigned long long)report_lost, (unsigned long long)wire_received, (unsigned long long)wire_lost, expired);
			intervals = successful = failed = 0;
			report_received = report_lost = wire_received = wire_lost = 0;
			expired = 0;
		}
	}

	chiaki_bool_pred_cond_unlock(&control->stop_cond);
	return NULL;
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_congestion_control_start(ChiakiCongestionControl *control, ChiakiTakion *takion, ChiakiPacketStats *stats, double packet_loss_max)
{
	control->takion = takion;
	control->stats = stats;
	control->packet_loss_max = packet_loss_max;
	control->packet_loss = 0;

	ChiakiErrorCode err = chiaki_bool_pred_cond_init(&control->stop_cond);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	err = chiaki_thread_create(&control->thread, congestion_control_thread_func, control);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		chiaki_bool_pred_cond_fini(&control->stop_cond);
		return err;
	}

	chiaki_thread_set_name(&control->thread, "Chiaki Congestion Control");

	return CHIAKI_ERR_SUCCESS;
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_congestion_control_stop(ChiakiCongestionControl *control)
{
	ChiakiErrorCode err = chiaki_bool_pred_cond_signal(&control->stop_cond);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	err = chiaki_thread_join(&control->thread, NULL);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;
	control->thread.thread = 0;

	return chiaki_bool_pred_cond_fini(&control->stop_cond);
}
