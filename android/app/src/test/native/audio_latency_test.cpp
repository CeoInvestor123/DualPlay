#include <cassert>
#include "audio-latency-policy.h"
int main()
{
    assert(audio_latency_should_catch_up(77, 22, 300000));
    assert(audio_latency_should_catch_up(45, 22, 500000));
    assert(!audio_latency_should_catch_up(26, 22, 500000));
    assert(!audio_latency_should_catch_up(59, 50, 500000));
    assert(audio_latency_playback_step(true, 31, 22, 5) == 1.01);
    assert(!audio_latency_should_catch_up(30, 22, 249999));
    assert(audio_latency_should_catch_up(30, 22, 250000));
    assert(audio_latency_should_catch_up(80, 22, 0));
    assert(!audio_latency_should_catch_up(42, 22, 149999));
    assert(audio_latency_should_catch_up(42, 22, 150000));
    assert(audio_latency_playback_step(false, 80, 22, 5) == 1.0);
    assert(audio_latency_playback_step(true, 27, 22, 5) == 1.0);
    assert(audio_latency_playback_step(true, 42, 22, 5) == 1.02);
    assert(audio_latency_playback_step(true, 62, 22, 5) == 1.04);
    assert(audio_latency_playback_step(true, 42, 22, 25) == 1.0);
    assert(!audio_latency_can_decay(80, 80, 4999999, 5000000));
    assert(!audio_latency_can_decay(30, 80, 5000000, 5000000));
    assert(audio_latency_can_decay(80, 80, 5000000, 5000000));
    assert(!audio_latency_can_decay(54, 80, 5000000, 5000000));
    assert(audio_latency_can_decay(75, 80, 5000000, 5000000));
    assert(!audio_latency_can_decay(22, 22, 5000000, 5000000));
    assert(!audio_latency_can_catch_up(0));
    assert(!audio_latency_can_catch_up(999999));
    assert(audio_latency_can_catch_up(1000000));
    assert(audio_latency_in_resume_window(0));
    assert(audio_latency_in_resume_window(2999999));
    assert(!audio_latency_in_resume_window(3000000));
    assert(audio_latency_can_catch_up_now(0, 100000));
    assert(!audio_latency_can_catch_up_now(0, 3000000));
    assert(!audio_latency_should_raise_target_after_underflow(100000));
    assert(audio_latency_should_raise_target_after_underflow(800000));
    assert(audio_latency_high_water(22) == 130);
    assert(audio_latency_high_water(80) == 150);
    assert(audio_latency_high_water_for_path(50, true) == 70);
    assert(audio_latency_high_water_for_path(50, false) == 130);
    assert(audio_latency_keep_after_trim(22) == 28);
    assert(audio_latency_keep_after_trim(80) == 86);
    assert(audio_latency_target_after_stability(80) == 72);
    assert(audio_latency_target_after_stability(40) == 36);
    assert(audio_latency_playback_step(true, 47, 22, 5) == 1.03);
    assert(audio_latency_target_after_underflow(22) == 32);
    assert(audio_latency_can_decay(73, 80, 5000000, 5000000));
    assert(!audio_latency_can_decay(71, 80, 5000000, 5000000));
    double target = 22;
    for (int i = 0; i < 10; ++i) target = audio_latency_target_after_underflow(target);
    assert(target == 80);
    for (int i = 0; i < 20; ++i) target = audio_latency_target_after_stability(target);
    assert(target == 22);
    assert(audio_latency_target_for_rtt_ms(2.0) == 22.0);
    assert(audio_latency_target_for_rtt_ms(15.0) == 36.0);
    assert(audio_latency_target_for_rtt_ms(24.3) == 50.0);
}
