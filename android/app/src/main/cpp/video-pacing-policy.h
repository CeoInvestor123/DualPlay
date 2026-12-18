#pragma once
#include <stdbool.h>
#include <stdint.h>
// Spread bunched 60 fps outputs without blocking dequeue or building a backlog.
static inline uint64_t video_present_us(uint64_t now, uint64_t previous, uint32_t fps)
{
    if(!previous || fps < 50 || fps > 120) return now;
    const uint64_t earliest = previous + 750000u / fps;
    if(earliest <= now) return now;
    return earliest - now > 6000 ? now + 6000 : earliest;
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
static inline uint32_t video_pacing_poll_us(bool low_latency, uint64_t age_us, uint32_t fps)
{
    return low_latency && fps >= 50 && age_us >= 3000 && age_us <= 1000000u / fps ? 500u : 1000u;
}
