#pragma once
#include <stdbool.h>
#include <stdint.h>
// Release on time after a stall. Only delay early frames, never accumulate
// an unbounded display queue. Mode 0 balanced, 1 ultra low, 2 competition.
static inline uint64_t video_present_us(uint64_t now, uint64_t previous, uint64_t last_release,
                                        uint32_t fps, unsigned mode)
{
    if(!previous || !last_release || fps < 50 || fps > 120 || mode >= 2 || now < last_release)
        return now;
    const uint64_t interval = 1000000u / fps;
    const uint64_t gap = now - last_release;
    if(gap >= interval || previous > now + 6000) return now;
    const uint64_t spacing = (mode == 1 ? 650000u : 750000u) / fps;
    const uint64_t earliest = previous + spacing;
    if(earliest <= now) return now;
    const uint64_t cap = mode == 1 ? 1000u : (gap >= interval / 2 ? 3000u : 6000u);
    // A second early frame should not extend a previously scheduled delay indefinitely.
    const uint64_t slack = (interval - gap) / 2;
    const uint64_t delay = slack < cap ? slack : cap;
    return earliest - now > delay ? now + delay : earliest;
}

// Temporary cold-codec queue headroom, only during the first 750 ms of input before
// a picture releases. Steady state retains the original three-unit bound.
static inline unsigned video_pending_limit(bool picture_released, uint64_t first_input_age_us)
{
    return !picture_released && first_input_age_us < 750000u ? 8u : 3u;
}

// Drain cold-codec backlog faster, but always yield to output once per pass.
static inline unsigned video_pending_drain_limit(bool picture_released, uint64_t first_input_age_us)
{
    return video_pending_limit(picture_released, first_input_age_us) == 8u ? 4u : 3u;
}

static inline bool video_pacing_pipeline_old(uint64_t codec_age_us, uint64_t arrival_age_us, uint32_t fps)
{
    return fps && (codec_age_us > 2000000u / fps || arrival_age_us > 3000000u / fps);
}

static inline bool video_pacing_old(uint64_t age_us, uint32_t fps)
{
    return fps && age_us > 2000000u / fps;
}
static inline bool video_pacing_stutter(uint64_t gap_us, uint32_t fps)
{
    return fps && gap_us > 3000000u / fps;
}
// Sorted intervals: reciprocal mean of the slowest ceil(1%) release intervals, in milli-fps.
static inline uint32_t video_pacing_low1_millifps(const uint32_t *sorted, uint32_t count)
{
    if(!count) return 0;
    uint32_t n = (count + 99) / 100;
    uint64_t sum = 0;
    for(uint32_t i = count - n; i < count; ++i) sum += sorted[i];
    if(!sum) return 0;
    uint64_t value = (uint64_t)n * 1000000000u / sum;
    return value > UINT32_MAX ? UINT32_MAX : (uint32_t)value;
}

// Shorten the empty output poll only during the expected decode window. No frame
// is held for pacing, and an idle decoder retains the normal 1 ms sleep.
static inline uint32_t video_pacing_poll_us(bool low_latency, uint64_t age_us, uint32_t fps, bool pending_input)
{
    if(low_latency && pending_input) return 500u;
    return low_latency && fps >= 50 && age_us >= 3000 && age_us <= 1000000u / fps ? 500u : 1000u;
}
