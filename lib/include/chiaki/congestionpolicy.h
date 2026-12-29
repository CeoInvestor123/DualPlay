// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_CONGESTION_POLICY_H
#define CHIAKI_CONGESTION_POLICY_H

#include <stdbool.h>
#include <stdint.h>

// DUALPLAY: burst loss with a flat RTT is network loss, not congestion.
// Report that loss to the console only when ACK RTT is rising.
static inline bool chiaki_congestion_rtt_rising(uint64_t rtt_us, uint64_t baseline_us)
{
	if(!rtt_us || !baseline_us)
		return false;
	uint64_t margin = baseline_us / 4;
	if(margin < 8000)
		margin = 8000;
	return rtt_us > baseline_us + margin;
}

static inline bool chiaki_congestion_should_report_loss(bool rtt_known, bool rtt_rising)
{
	return !rtt_known || rtt_rising;
}

// Local Wi-Fi keeps ACK RTT well under 15 ms. A short spike below 40 ms is radio
// delay, not a filled queue, and must not keep the console target clamped.
static inline bool chiaki_congestion_rtt_congested(uint64_t rtt_us, uint64_t baseline_us)
{
	if(!chiaki_congestion_rtt_rising(rtt_us, baseline_us))
		return false;
	if(baseline_us > 0 && baseline_us < 15000 && rtt_us < 40000)
		return false;
	return true;
}

// After a burst, flat RTT means the path recovered. Report no loss so the console
// can raise the target again instead of holding the reduced rate.
static inline bool chiaki_congestion_flat_rtt_recovered(bool saw_burst, bool rtt_known, bool rtt_congested)
{
	return saw_burst && rtt_known && !rtt_congested;
}

#endif
