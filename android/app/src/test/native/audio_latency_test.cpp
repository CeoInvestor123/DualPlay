#include <cassert>
#include "audio-latency-policy.h"
int main()
{
    assert(audio_latency_should_catch_up(77, 35, 300000));
    assert(audio_latency_should_catch_up(45, 35, 500000));
    assert(!audio_latency_should_catch_up(42, 35, 500000));
    assert(!audio_latency_should_catch_up(59, 50, 500000));
    assert(audio_latency_playback_step(true, 44, 35, 5) == 1.01);
    assert(!audio_latency_should_catch_up(49, 35, 249999));
    assert(audio_latency_should_catch_up(49, 35, 250000));
    assert(audio_latency_should_catch_up(80, 35, 0));
    assert(!audio_latency_should_catch_up(55, 35, 149999));
    assert(audio_latency_should_catch_up(55, 35, 150000));
    assert(audio_latency_playback_step(false, 80, 35, 5) == 1.0);
    assert(audio_latency_playback_step(true, 40, 35, 5) == 1.0);
    assert(audio_latency_playback_step(true, 55, 35, 5) == 1.02);
    assert(audio_latency_playback_step(true, 75, 35, 5) == 1.04);
    assert(audio_latency_playback_step(true, 55, 35, 25) == 1.0);
    assert(!audio_latency_can_decay(80, 80, 4999999, 5000000));
    assert(!audio_latency_can_decay(30, 80, 5000000, 5000000));
    assert(audio_latency_can_decay(80, 80, 5000000, 5000000));
    assert(!audio_latency_can_decay(54, 80, 5000000, 5000000));
    assert(audio_latency_can_decay(75, 80, 5000000, 5000000));
    assert(!audio_latency_can_decay(35, 35, 5000000, 5000000));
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
    assert(audio_latency_high_water(35) == 130);
    assert(audio_latency_high_water(80) == 150);
    assert(audio_latency_keep_after_trim(35) == 50);
    assert(audio_latency_keep_after_trim(80) == 90);
    assert(audio_latency_target_after_stability(80) == 70);
    assert(audio_latency_target_after_stability(55) == 50);
    assert(audio_latency_playback_step(true, 60, 35, 5) == 1.03);
    assert(audio_latency_target_after_underflow(35) == 45);
    assert(audio_latency_can_decay(73, 80, 5000000, 5000000));
    assert(!audio_latency_can_decay(71, 80, 5000000, 5000000));
    double target = 35;
    for (int i = 0; i < 10; ++i) target = audio_latency_target_after_underflow(target);
    assert(target == 80);
    for (int i = 0; i < 20; ++i) target = audio_latency_target_after_stability(target);
    assert(target == 35);
    assert(audio_latency_target_for_rtt_ms(2.0) == 35.0);
    assert(audio_latency_target_for_rtt_ms(15.0) == 50.0);
    assert(audio_latency_target_for_rtt_ms(24.3) == 65.0);
}
