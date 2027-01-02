// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_REORDERDEADLINE_H
#define CHIAKI_REORDERDEADLINE_H
#include <stdint.h>
#include <stdbool.h>
#define CHIAKI_VIDEO_REORDER_MIN_US 12000u
#define CHIAKI_VIDEO_REORDER_INITIAL_US 22000u
#define CHIAKI_VIDEO_REORDER_MAX_US 40000u
#define CHIAKI_VIDEO_REORDER_WAN_MAX_US 80000u
#define CHIAKI_VIDEO_REORDER_PRESSURE_US 8000u
#define CHIAKI_VIDEO_REORDER_WAN_RTT_US 15000u

static inline uint32_t chiaki_video_reorder_path_max_us(uint64_t rtt_us)
{
	return rtt_us >= CHIAKI_VIDEO_REORDER_WAN_RTT_US
		? CHIAKI_VIDEO_REORDER_WAN_MAX_US : CHIAKI_VIDEO_REORDER_MAX_US;
}

// Seed the wait from the Senkusha RTT so a 24 ms away path is not given a 22 ms LAN deadline.
static inline uint32_t chiaki_video_reorder_seed_us(uint64_t rtt_us)
{
	uint32_t seed = CHIAKI_VIDEO_REORDER_INITIAL_US;
	uint32_t path_max = chiaki_video_reorder_path_max_us(rtt_us);
	if(rtt_us > 0)
	{
		uint64_t from_rtt = rtt_us + 12000u;
		if(from_rtt > seed)
			seed = from_rtt > path_max ? path_max : (uint32_t)from_rtt;
	}
	if(seed > path_max) seed = path_max;
	if(seed < CHIAKI_VIDEO_REORDER_MIN_US) seed = CHIAKI_VIDEO_REORDER_MIN_US;
	return seed;
}

// Bound latency when a near-full queue would otherwise evict buffered packets.
// A WAN path must not collapse to the 8 ms LAN pressure floor: that is shorter than one RTT.
/** Away wait: about 1.5x measured RTT jitter, kept between 20 and 30 ms. */
static inline uint32_t chiaki_video_reorder_away_wait_us(uint64_t jitter_us)
{
	uint64_t wait = jitter_us + jitter_us / 2;
	if(wait < 20000u) wait = 20000u;
	if(wait > 30000u) wait = 30000u;
	return (uint32_t)wait;
}

// Explicit PSN/RUDP Away only: observed jitter/actually recovered gap drives
// the wait. Don't pay the old 80 ms deadline at every head gap. Audio gets
// extra FEC headroom; video during an IDR wait advances to useful newer data.
static inline uint32_t chiaki_away_reorder_budget_us(uint64_t jitter_us, uint32_t recovered_deadline_us,
    bool audio, bool waiting_for_idr)
{
    uint32_t wait = chiaki_video_reorder_away_wait_us(jitter_us);
    uint32_t observed = recovered_deadline_us / 2;
    if(!audio) {
        // The prior 20 ms floor skipped recoverable gaps on a ~29 ms WAN path.
        // Hold up to 60 ms under jitter or observed reordered arrivals, even during IDR wait.
        uint64_t video_wait = 35000u + jitter_us;
        if(video_wait > 60000u) video_wait = 60000u;
        if(observed > video_wait) video_wait = observed;
        if(waiting_for_idr && video_wait < 35000u) video_wait = 35000u;
        return (uint32_t)(video_wait > 60000u ? 60000u : video_wait);
    }
    if(observed > wait) wait = observed;
    if(wait < 30000u) wait = 30000u;
    uint32_t max_wait = 45000u;
    return wait > max_wait ? max_wait : wait;
}

static inline uint32_t chiaki_video_reorder_budget_for_path(uint32_t adaptive_us, uint64_t queued_span, uint64_t rtt_us)
{
	uint32_t budget = adaptive_us;
	if(queued_span >= 80 && adaptive_us > CHIAKI_VIDEO_REORDER_PRESSURE_US)
		budget = CHIAKI_VIDEO_REORDER_PRESSURE_US;
	if(queued_span >= 80 && rtt_us >= CHIAKI_VIDEO_REORDER_WAN_RTT_US)
	{
		uint32_t wan_floor = (uint32_t)rtt_us + 8000u;
		uint32_t path_max = chiaki_video_reorder_path_max_us(rtt_us);
		if(wan_floor > path_max) wan_floor = path_max;
		if(budget < wan_floor) budget = wan_floor;
	}
	// Packets already queued behind a gap are often the FEC parity units for that
	// frame. An 8 ms LAN pressure floor discards the gap before those units arrive.
	if(queued_span > 0)
	{
		uint32_t fec_wait = chiaki_video_reorder_path_max_us(rtt_us);
		if(budget < fec_wait)
			budget = fec_wait;
	}
	return budget;
}

// V20 stereo carries redundant audio units and has a second frame-index jitter
// buffer. On a measured low-RTT path, avoid waiting 40 ms at both stages.
// Do not shorten video/FEC recovery, unmeasured paths or elevated live RTT.
static inline uint32_t chiaki_audio_reorder_budget_v20(uint32_t fallback_us, uint64_t path_rtt_us, uint64_t fresh_ack_us)
{
    if(path_rtt_us == 0 || path_rtt_us > 8000u || fresh_ack_us == 0 || fresh_ack_us > 8000u)
        return fallback_us;
    return fallback_us < 20000u ? fallback_us : 20000u;
}

// Keep the existing fallback budget briefly after a short audio deadline
// expired. Avoid flapping between 20 and 40 ms during a receive burst.
static inline uint32_t chiaki_audio_reorder_budget_v20_pressure(uint32_t fallback_us,
    uint64_t path_rtt_us, uint64_t fresh_ack_us, uint64_t now_us, uint64_t pressure_until_us)
{
    if(now_us < pressure_until_us)
        return fallback_us;
    return chiaki_audio_reorder_budget_v20(fallback_us, path_rtt_us, fresh_ack_us);
}

static inline uint32_t chiaki_video_reorder_budget(uint32_t adaptive_us, uint64_t queued_span)
{
	return chiaki_video_reorder_budget_for_path(adaptive_us, queued_span, 0);
}

// Update on observed recovery of a missing head, never on outright packet loss.
// Expand quickly for genuinely delayed packets; decay gradually after fast recoveries.
static inline uint32_t chiaki_video_reorder_deadline_for_path(uint32_t previous, uint64_t recovered_us, uint64_t rtt_us)
{
	uint32_t path_max = chiaki_video_reorder_path_max_us(rtt_us);
	uint32_t target = recovered_us >= path_max / 2
		? path_max : (uint32_t)(recovered_us * 2);
	if(target < CHIAKI_VIDEO_REORDER_MIN_US) target = CHIAKI_VIDEO_REORDER_MIN_US;
	if(previous < CHIAKI_VIDEO_REORDER_MIN_US) previous = CHIAKI_VIDEO_REORDER_MIN_US;
	if(previous > path_max) previous = path_max;
	return target > previous ? target : previous - (previous - target + 3) / 4;
}

static inline uint32_t chiaki_video_reorder_deadline(uint32_t previous, uint64_t recovered_us)
{
	return chiaki_video_reorder_deadline_for_path(previous, recovered_us, 0);
}
#endif
