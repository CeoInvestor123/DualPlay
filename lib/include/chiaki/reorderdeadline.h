// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_REORDERDEADLINE_H
#define CHIAKI_REORDERDEADLINE_H
#include <stdint.h>
#define CHIAKI_VIDEO_REORDER_MIN_US 16000u
#define CHIAKI_VIDEO_REORDER_MAX_US 32000u
// Update on observed recovery of a missing head, never on outright packet loss.
// Expand quickly for genuinely delayed packets; decay gradually after fast recoveries.
static inline uint32_t chiaki_video_reorder_deadline(uint32_t previous, uint64_t recovered_us)
{
	uint32_t target = recovered_us >= CHIAKI_VIDEO_REORDER_MAX_US / 2
		? CHIAKI_VIDEO_REORDER_MAX_US : (uint32_t)(recovered_us * 2);
	if(target < CHIAKI_VIDEO_REORDER_MIN_US) target = CHIAKI_VIDEO_REORDER_MIN_US;
	if(previous < CHIAKI_VIDEO_REORDER_MIN_US) previous = CHIAKI_VIDEO_REORDER_MIN_US;
	if(previous > CHIAKI_VIDEO_REORDER_MAX_US) previous = CHIAKI_VIDEO_REORDER_MAX_US;
	return target > previous ? target : previous - (previous - target + 7) / 8;
}
#endif
