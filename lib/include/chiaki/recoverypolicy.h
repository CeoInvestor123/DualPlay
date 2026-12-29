// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_RECOVERY_POLICY_H
#define CHIAKI_RECOVERY_POLICY_H
#include <stdbool.h>
#include <stdint.h>
static inline bool chiaki_recovery_request_due(uint64_t now, uint64_t last, bool waiting, unsigned retries)
{
	(void)waiting;
	(void)retries;
	// DUALPLAY: keep decoding with reference-frame recovery. Ask for an IDR at most once a second.
	return !last || (now >= last && now - last >= 1000);
}
// Audio continuing while video packets stop is a bounded probe, not proof of decoder loss.
// Do not mark a healthy decoder as waiting for an IDR merely because video is quiet.
static inline bool chiaki_video_silence_probe_due(uint64_t now, uint64_t last_video, uint64_t last_probe)
{
    return last_video && now >= last_video && now - last_video >= 350 &&
        (!last_probe || (now >= last_probe && now - last_probe >= 1000));
}
#endif

