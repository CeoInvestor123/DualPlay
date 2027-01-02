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
	unsigned successful = 0, failed = 0, intervals = 0;
	uint64_t wire_received = 0, wire_lost = 0;
	bool severe_loss = false;
	unsigned clean_intervals = 0;
	while(true)
	{
		err = chiaki_bool_pred_cond_timedwait(&control->stop_cond, CONGESTION_CONTROL_INTERVAL_MS);
		if(err != CHIAKI_ERR_TIMEOUT)
			break;

		uint64_t received;
		uint64_t lost;
		chiaki_packet_stats_get(control->stats, true, &received, &lost);
		// Receiver sequence observations are the protocol feedback source. Reorder skips
		// are a separate diagnostic, not a credit against measured loss.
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
		// Never mask loss based on RTT, mode, or prior recovery. Carry unsent
		// counts forward, including any excess over the protocol's 16-bit fields.
		packet.received = chiaki_congestion_wire_count(measured_received);
		packet.lost = chiaki_congestion_wire_count(measured_lost);
		CHIAKI_LOGV(control->takion->log, "Sending Congestion Control Packet, received: %u, lost: %u",
			(unsigned int)packet.received, (unsigned int)packet.lost);
		// The protocol accepts packet counts, not a direct encoder bitrate command.
		ChiakiErrorCode send_err = chiaki_takion_send_congestion(control->takion, &packet);
		if(send_err == CHIAKI_ERR_SUCCESS)
		{
			successful++;
			wire_received += packet.received;
			wire_lost += packet.lost;
			pending_received = measured_received - packet.received;
			pending_lost = measured_lost - packet.lost;
		}
		else
		{
			failed++;
			pending_received = measured_received;
			pending_lost = measured_lost;
			CHIAKI_LOGW(control->takion->log, "Congestion feedback send failed: %s", chiaki_error_string(send_err));
		}
		if(++intervals >= 25) {
			CHIAKI_LOGI(control->takion->log, "Congestion feedback: %u sent / %u failed; measured received=%llu lost=%llu; wire received=%llu lost=%llu; pending received=%llu lost=%llu (not an encoder command)", successful, failed, (unsigned long long)report_received, (unsigned long long)report_lost, (unsigned long long)wire_received, (unsigned long long)wire_lost, (unsigned long long)pending_received, (unsigned long long)pending_lost);
			intervals = successful = failed = 0;
			report_received = report_lost = wire_received = wire_lost = 0;
		}
	}

	chiaki_bool_pred_cond_unlock(&control->stop_cond);
	return NULL;
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_congestion_control_start(ChiakiCongestionControl *control, ChiakiTakion *takion, ChiakiPacketStats *stats, double packet_loss_max)
{
	control->takion = takion;
	control->stats = stats;
	(void)packet_loss_max; // retained for ABI compatibility; feedback is always truthful
	control->packet_loss_max = 1.0;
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
