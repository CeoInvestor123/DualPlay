#include <cassert>
#include "audio-latency-policy.h"
int main()
{
    assert(audio_latency_should_catch_up(77, 35, 300000));
    assert(!audio_latency_should_catch_up(45, 35, 500000));
    assert(!audio_latency_should_catch_up(49, 35, 299999));
    assert(audio_latency_should_catch_up(49, 35, 300000));
    assert(audio_latency_should_catch_up(80, 35, 0));
    assert(!audio_latency_should_catch_up(55, 35, 199999));
    assert(audio_latency_should_catch_up(55, 35, 200000));
    assert(!audio_latency_can_decay(80, 80, 4999999, 5000000));
    assert(!audio_latency_can_decay(30, 80, 5000000, 5000000));
    assert(audio_latency_can_decay(80, 80, 5000000, 5000000));
    assert(!audio_latency_can_decay(54, 80, 5000000, 5000000));
    assert(audio_latency_can_decay(75, 80, 5000000, 5000000));
    assert(!audio_latency_can_decay(35, 35, 5000000, 5000000));
    assert(!audio_latency_can_catch_up(0));
    assert(!audio_latency_can_catch_up(999999));
    assert(audio_latency_can_catch_up(1000000));
    assert(audio_latency_high_water(35) == 130);
    assert(audio_latency_high_water(80) == 150);
    assert(audio_latency_keep_after_trim(35) == 65);
    assert(audio_latency_keep_after_trim(80) == 90);
    double target = 35;
    for (int i = 0; i < 10; ++i) target = audio_latency_target_after_underflow(target);
    assert(target == 80);
    for (int i = 0; i < 20; ++i) target = audio_latency_target_after_stability(target);
    assert(target == 35);
}
