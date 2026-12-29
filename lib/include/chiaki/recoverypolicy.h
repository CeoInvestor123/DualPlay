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
	uint64_t cooldown = waiting ? (retries >= 2 ? 300 : retries == 1 ? 180 : 100) : 500;
	return !last || (now >= last && now - last >= cooldown);
}
// Audio continuing while video packets stop is a bounded probe, not proof of decoder loss.
// Do not mark a healthy decoder as waiting for an IDR merely because video is quiet.
static inline bool chiaki_video_silence_probe_due(uint64_t now, uint64_t last_video, uint64_t last_probe)
{
    return last_video && now >= last_video && now - last_video >= 350 &&
        (!last_probe || (now >= last_probe && now - last_probe >= 1000));
}
#endif

