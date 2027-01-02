// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_RECOVERY_POLICY_H
#define CHIAKI_RECOVERY_POLICY_H
#include <stdbool.h>
#include <stdint.h>
#include <chiaki/beta49_recovery.h>
static inline bool chiaki_recovery_request_due(uint64_t now, uint64_t last, bool waiting, unsigned retries)
{
	uint64_t cooldown = 1000;
	if(!chiaki_beta49_recovery_enabled())
		cooldown = waiting ? (retries >= 2 ? 300 : retries == 1 ? 180 : 100) : 500;
	return !last || (now >= last && now - last >= cooldown);
}
// One outstanding Away keyframe request. Only retry if the refresh never
// arrives, on a seconds-long backoff; a new accepted intra resets the episode.
static inline bool chiaki_away_recovery_request_due(uint64_t now, uint64_t last, unsigned attempts)
{
    uint64_t cooldown = attempts <= 1 ? 2500u : attempts == 2 ? 5000u : 10000u;
    return !last || (now >= last && now - last >= cooldown);
}

static inline bool chiaki_away_video_silence_probe_due(uint64_t now, uint64_t last_video, uint64_t last_probe)
{
    return last_video && now >= last_video && now - last_video >= 1500u &&
        (!last_probe || (now >= last_probe && now - last_probe >= 5000u));
}

// Audio continuing while video packets stop is a bounded probe, not proof of decoder loss.
// Do not mark a healthy decoder as waiting for an IDR merely because video is quiet.
static inline bool chiaki_video_silence_probe_due(uint64_t now, uint64_t last_video, uint64_t last_probe)
{
    return last_video && now >= last_video && now - last_video >= 350 &&
        (!last_probe || (now >= last_probe && now - last_probe >= 1000));
}
#endif

