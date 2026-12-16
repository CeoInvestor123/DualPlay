#pragma once
#include <stdint.h>
// Pure policy helpers: milliseconds in the application queue, not hardware latency.
static inline double audio_latency_target_after_underflow(double target)
{
    return target < 70.0 ? target + 10.0 : 80.0;
}
static inline double audio_latency_target_after_stability(double target)
{
    return target > 40.0 ? target - 5.0 : 35.0;
}
static inline bool audio_latency_should_catch_up(double buffered, double target, uint64_t above_us)
{
    return buffered > target + 15.0 && (buffered >= target + 45.0 || above_us >= 150000);
}
