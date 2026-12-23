// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_RECOVERY_POLICY_H
#define CHIAKI_RECOVERY_POLICY_H
#include <stdbool.h>
#include <stdint.h>
static inline bool chiaki_recovery_request_due(uint64_t now, uint64_t last, bool waiting, unsigned retries)
{
	// DUALPLAY: Beta 43 froze ~1.1 s while waiting for an intra frame. Retry sooner
	// during the wait so a missed IDR request cannot hold the last picture that long.
	// Keep the fresh-request throttle unchanged to avoid keyframe bursts.
	uint64_t cooldown = waiting ? (retries >= 2 ? 400 : retries == 1 ? 220 : 120) : 500;
	return !last || (now >= last && now - last >= cooldown);
}
#endif

