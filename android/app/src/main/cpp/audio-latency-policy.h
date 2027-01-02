#pragma once
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
// Pure policy helpers: milliseconds in the application queue, not hardware latency.
static inline double audio_latency_target_after_underflow(double target)
{
    return target < 70.0 ? target + 10.0 : 80.0;
}
// LAN underflows must not ratchet the queue into the WAN latency range.
static inline double audio_latency_local_target(double target)
{
    return target < 20.0 ? 20.0 : target > 28.0 ? 28.0 : target;
}
// Preserve WAN recovery; allow only small LAN increases within the target range.
static inline double audio_latency_target_after_path_underflow(double target, bool away, uint64_t since_underflow_us)
{
    if(away) return target; // Away target is driven by observed PCM delivery jitter, not callback count.
    (void)since_underflow_us;
    return audio_latency_local_target(target + 4.0);
}
// Producer-owned estimate of the excess PCM arrival gap above the packet's
// actual audio duration. Decay gradually so recurrent jitter bursts retain headroom.
// Ignore discontinuities (>1 s) instead of converting a pause/clock wrap to jitter.
static inline double audio_away_jitter_update(double previous_ms, uint64_t gap_us, uint64_t expected_us)
{
    if(!expected_us || gap_us > 1000000u || expected_us > 1000000u) return previous_ms;
    double excess = gap_us > expected_us ? (double)(gap_us - expected_us) / 1000.0 : 0.0;
    double decayed = previous_ms * 0.995;
    return excess > decayed ? excess : decayed;
}

static inline double audio_away_target_for_jitter(double excess_ms)
{
    double target = 25.0 + excess_ms;
    return target < 35.0 ? 35.0 : target > 120.0 ? 120.0 : target;
}

// Refill once after actual starvation; never repeatedly consume tiny bursts.
// After 250 ms permit recovery when enough PCM for a callback + guard exists.
static inline bool audio_away_refill_wait(double buffered_ms, double target_ms, double callback_ms, uint64_t elapsed_us)
{
    return buffered_ms < target_ms && (elapsed_us < 250000u || buffered_ms < callback_ms + 15.0);
}

// After a real starvation, refill the same fixed Local target before draining.
 // Bound the planned wait: do not convert a missing packet into indefinite silence.
static inline bool audio_local_refill_wait(double buffered_ms, double target_ms, double callback_ms, uint64_t elapsed_us)
{
    double threshold = target_ms > callback_ms ? target_ms : callback_ms;
    return elapsed_us < 60000u && buffered_ms < threshold;
}

// WAN jitter needs more than the LAN target; 24 ms RTT starts at 50 ms.
static inline double audio_latency_target_for_rtt_ms(double rtt_ms)
{
    if(rtt_ms >= 20.0) return 50.0;
    if(rtt_ms >= 12.0) return 36.0;
    return 22.0;
}
static inline double audio_latency_target_after_stability(double target)
{
    return target >= 50.0 ? target - 8.0 : (target > 28.0 ? target - 4.0 : 22.0);
}
// Stable low-latency playback can drain smaller persistent excesses.
static inline double audio_latency_margin(double target)
{
    return target <= 24.0 ? 5.0 : (target <= 36.0 ? 7.0 : 10.0);
}
static inline bool audio_latency_should_catch_up(double buffered, double target, uint64_t above_us)
{
    return buffered > target + audio_latency_margin(target) && (buffered >= target + 45.0 ||
        (buffered >= target + 20.0 && above_us >= 150000) || above_us >= 250000);
}

// Keep jitter headroom but bound excessive staging latency.
static inline double audio_latency_high_water(double target)
{
    return target + 70.0 < 130.0 ? 130.0 : target + 70.0;
}
// Away emergency watermark must remain ABOVE the measured target and refill headroom.
static inline double audio_latency_high_water_for_path(double target, bool away)
{
    double water = audio_latency_high_water(target);
    return away ? target + 50.0 : water;
}
// On LAN, bound severe queue buildup earlier, especially while a surface is
// being restored. Leave the existing away policy and adaptive target intact.
static inline double audio_latency_recovery_high_water(double target, bool away, uint64_t since_resume_us)
{
    if(away) return audio_latency_high_water_for_path(target, true);
    // This is the emergency watermark, not the target. Preserve short burst
    // headroom so a single delayed packet does not cause repeated discards.
    return (since_resume_us < 3000000u ? 40.0 : 35.0) + (audio_latency_local_target(target) - 20.0);
}

// Apply startup seed only once per changed path, on the audio callback thread.
static inline double audio_latency_apply_seed(double current, double seed, bool away, bool initial, bool starved)
{
    (void)initial;
    (void)starved;
    double target = current > seed ? current : seed;
    return away ? target : (initial || !starved ? 20.0 : audio_latency_local_target(current));
}

static inline double audio_latency_keep_after_trim(double target)
{
    return target + 6.0 < 28.0 ? 28.0 : target + 6.0;
}

// Do not consume the recovering queue faster than real time immediately
// after starvation. Normal playback continues without a new prebuffer pause.
static inline bool audio_latency_can_catch_up(uint64_t since_underflow_us)
{
    return since_underflow_us >= 1000000;
}

// Home/resume can leave a drifted queue while the decoder is rebuilt. Allow
// catch-up during that window even if a callback recently ran dry.
static inline bool audio_latency_in_resume_window(uint64_t since_resume_us)
{
    return since_resume_us < 3000000;
}

static inline bool audio_latency_can_catch_up_now(uint64_t since_underflow_us, uint64_t since_resume_us)
{
    return audio_latency_in_resume_window(since_resume_us) || audio_latency_can_catch_up(since_underflow_us);
}

static inline bool audio_latency_should_raise_target_after_underflow(uint64_t since_resume_us)
{
    return !audio_latency_in_resume_window(since_resume_us) || since_resume_us >= 800000;
}

// After starvation, wait for five seconds of stable callbacks before reducing the queue target.
static inline bool audio_latency_can_decay(double buffered, double target, uint64_t since_underflow_us, uint64_t since_decay_us)
{
    return target > 22.0 && buffered >= target - 8.0 && since_underflow_us >= 5000000 && since_decay_us >= 4000000;
}

// Start draining a persistently elevated queue sooner, but keep the same starvation guard.
static inline double audio_latency_playback_step(bool catching_up, double buffered, double target, double callback_ms)
{
    if(!catching_up || buffered <= target + callback_ms) return 1.0;
    if(buffered <= target + 14.0) return 1.01;
    // Avoid jumping straight from two to four percent for modest excess.
    if(buffered <= target + 20.0) return 1.02;
    return buffered > target + 32.0 ? 1.04 : 1.03;
}

// A recently starved LAN queue needs temporary headroom; do not repeatedly
// discard the packets that restore playback. Hard staging capacity still wins.
static inline double audio_latency_trim_water(double target, bool away, uint64_t since_resume_us, uint64_t since_underflow_us)
{
    double water = audio_latency_recovery_high_water(target, away, since_resume_us);
    return since_underflow_us < 1000000u ? water + (away ? 20.0 : 12.0) : water + (away ? 0.0 : 5.0);
}

// Repeated emergency trims in one LAN burst can leave too little recovery
// headroom. Preserve an extra six ms only during that burst; leave WAN unchanged.
static inline double audio_latency_trim_keep_for_path(double target, bool away, uint64_t since_last_trim_us)
{
    if(away) return target + (since_last_trim_us < 250000u ? 20.0 : 12.0);
    double local = audio_latency_local_target(target);
    return local + (since_last_trim_us < 250000u ? 8.0 : 4.0);
}

// Exact unity-rate PCM path: no interpolation or rounding needed. The caller
// still performs normal underflow handling and compaction.
static inline size_t audio_latency_direct_copy_frames(double pos, double step, size_t available, size_t requested)
{
    if(step != 1.0 || pos < 0 || pos >= (double)available || pos != (double)(size_t)pos) return 0;
    size_t remaining = available - (size_t)pos;
    return requested < remaining ? requested : remaining;
}

// Estimate time from the newest submitted output frame to device presentation.
// Timestamp and now must share CLOCK_MONOTONIC. Unsupported or implausible
// samples are unavailable (-1), never reported as zero delay or A/V skew.
static inline double audio_latency_estimate_output_ms(int64_t frames_written,
    int64_t frame_position, int64_t timestamp_ns, int64_t now_ns, int32_t rate)
{
    if(rate <= 0 || frame_position < 0 || frames_written <= 0 ||
        frames_written < frame_position || timestamp_ns <= 0 ||
        now_ns < timestamp_ns || now_ns - timestamp_ns > 2000000000LL)
        return -1.0;
    double latency_ms = (double)(frames_written - frame_position) * 1000.0 / rate
        - (double)(now_ns - timestamp_ns) / 1000000.0;
    return latency_ms >= 0.0 && latency_ms <= 1000.0 ? latency_ms : -1.0;
}
