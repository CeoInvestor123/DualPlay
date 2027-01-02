#pragma once
#include <stdbool.h>
#include <stdint.h>
#include <stddef.h>
// Release on time after a stall. Only delay early frames, never accumulate
// an unbounded display queue. Mode 0 balanced, 1 low, 2 immediate, 3 stable.
static inline uint64_t video_present_us(uint64_t now, uint64_t previous, uint64_t last_release,
                                        uint32_t fps, unsigned mode)
{
    if(!previous || !last_release || fps < 50 || fps > 120 || mode == 2 || mode > 3 || now < last_release)
        return now;
    const uint64_t interval = 1000000u / fps;
    const uint64_t gap = now - last_release;
    if(gap >= interval || previous > now + 6000) return now;
    const uint64_t spacing = (mode == 3 ? 875000u : 750000u) / fps;
    const uint64_t earliest = previous + spacing;
    if(earliest <= now) return now;
    const uint64_t cap = mode == 1 ? 2000u : mode == 3 ? 8000u : gap >= interval / 2 ? 3000u : 6000u;
    // A second early frame should not extend a previously scheduled delay indefinitely.
    const uint64_t slack = (interval - gap) / 2;
    const uint64_t delay = slack < cap ? slack : cap;
    return earliest - now > delay ? now + delay : earliest;
}

// Bounded startup-only headroom handles bursts at 300–500 ms, then returns to
// three units. Byte admission independently limits allocation to 8 MiB.
static inline unsigned video_pending_limit(bool picture_released, uint64_t first_input_age_us)
{
    if(!picture_released && first_input_age_us < 1500000u) return 24u;
    return first_input_age_us < 1000000u ? 16u : 3u;
}

// An ordinary short backlog can involve either small or full-sized pictures.
 // Admit complete references up to the existing 16-slot and 8 MiB hard bounds
 // while the oldest queued unit is still recent. A full sustained backlog is
 // still an explicit rejection rather than an unbounded latency queue.
static inline unsigned video_pending_transient_limit(unsigned base, uint64_t oldest_age_us,
                                                     size_t queued_bytes, size_t incoming_bytes)
{
    (void)queued_bytes; (void)incoming_bytes;
    return base == 3u && oldest_age_us <= 150000u ? 16u : base;
}

// Drain a full queue promptly rather than increasing the steady-state capacity.
// Prefer draining over growing the transient admission bound.
static inline unsigned video_pending_burst_drain(unsigned base, unsigned queued)
{
    return queued >= 8u ? 8u : queued >= 3u ? 4u : base;
}

// Keep exact reject counters, but avoid synchronous logging per rejected AU.
static inline bool video_ingress_log_rejection(uint64_t total)
{
    return total == 1u || (total != 0u && total % 64u == 0u);
}

// Drain cold-codec backlog faster, but always yield to output once per pass.
static inline unsigned video_pending_drain_limit(bool picture_released, uint64_t first_input_age_us)
{
    return !picture_released ? 8u : first_input_age_us < 1000000u ? 4u : 2u;
}

static inline bool video_pacing_pipeline_old(uint64_t codec_age_us, uint64_t arrival_age_us, uint32_t fps)
{
    return fps && (codec_age_us > 2000000u / fps || arrival_age_us > 3000000u / fps);
}

// On minimum-latency modes retire an old decoded picture only if an actually
// newer picture is ready. Never discard an encoded reference to enforce this target.
static inline bool video_pacing_pipeline_old_for_mode(uint64_t codec_age_us, uint64_t arrival_age_us, uint32_t fps, unsigned mode)
{
    return fps && (codec_age_us > 2000000u / fps || arrival_age_us > ((mode == 1 || mode == 2) ? 2000000u : 3000000u) / fps);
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
    if(low_latency && pending_input) return 250u;
    return low_latency && fps >= 50 && age_us >= 3000 && age_us <= 1000000u / fps ? 500u : 1000u;
}

// Favor available output before feeding more input on the low-latency path. An empty dequeue falls
// through to bounded FIFO drain; no encoded references are discarded.
static inline bool video_pacing_output_first(bool low_latency, uint64_t cold_age_us)
{
    (void)cold_age_us;
    return low_latency;
}

// Bounded cumulative release histogram. Exact count/sum for each bucket;
// the slow-tail boundary bucket is estimated using its average duration.
typedef struct {
    uint64_t count;
    uint64_t counts[256];
    uint64_t sums[256];
} VideoGapHistogram;

static inline void video_gap_histogram_record(VideoGapHistogram *h, uint32_t gap_us)
{
    if(!gap_us || gap_us == UINT32_MAX) return;
    unsigned bin = gap_us < 128000u ? gap_us / 1000u : 128u + (gap_us - 128000u) / 16000u;
    if(bin > 255u) bin = 255u;
    ++h->count;
    ++h->counts[bin];
    h->sums[bin] += gap_us;
}
static inline uint32_t video_gap_histogram_low(const VideoGapHistogram *h, unsigned denominator)
{
    if(!denominator || h->count < denominator) return 0; // insufficient samples
    uint64_t n = h->count / denominator + (h->count % denominator != 0);
    uint64_t remaining = n;
    double sum = 0;
    for(int i = 255; i >= 0 && remaining; --i) {
        uint64_t count = h->counts[i];
        if(!count) continue;
        uint64_t take = count < remaining ? count : remaining;
        sum += (double)h->sums[i] * ((double)take / count);
        remaining -= take;
    }
    double value = sum > 0 ? (double)n * 1000000000.0 / sum : 0;
    return value > UINT32_MAX ? UINT32_MAX : (uint32_t)value;
}

// A burst may be temporarily queued, but bounded by both access-unit count
// and allocated bytes. Never split the config/picture admission.
#define VIDEO_PENDING_BYTES_MAX (8u * 1024u * 1024u)
static inline bool video_pending_admit(unsigned count, unsigned limit, size_t bytes, size_t added, unsigned units)
{
    return count <= limit && units <= limit - count &&
        bytes <= VIDEO_PENDING_BYTES_MAX && added <= VIDEO_PENDING_BYTES_MAX - bytes;
}
