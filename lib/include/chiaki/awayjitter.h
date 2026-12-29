// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_AWAY_JITTER_H
#define CHIAKI_AWAY_JITTER_H

#include <stdbool.h>
#include <stdint.h>

// Local sessions stay zero-buffer. Away sessions hold 1 frame after loss or
// jitter, and 2 frames when the burst is severe.
static inline uint32_t chiaki_away_jitter_frames(bool away, bool loss_or_jitter, bool severe)
{
	if(!away || !loss_or_jitter)
		return 0;
	return severe ? 2u : 1u;
}

static inline uint32_t chiaki_away_jitter_wait_us(uint32_t frames, uint32_t fps)
{
	if(!frames || fps < 1)
		return 0;
	return frames * (1000000u / fps);
}

#endif
