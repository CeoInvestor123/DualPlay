#include <cassert>
#include "audio-latency-policy.h"
int main()
{
    assert(audio_latency_should_catch_up(77, 35, 150000));
    assert(!audio_latency_should_catch_up(49, 35, 200000));
    assert(!audio_latency_should_catch_up(60, 35, 149999));
    assert(audio_latency_should_catch_up(80, 35, 0));
    assert(!audio_latency_can_decay(80, 80, 2999999, 3000000));
    assert(!audio_latency_can_decay(30, 80, 3000000, 3000000));
    assert(audio_latency_can_decay(80, 80, 3000000, 3000000));
    double target = 35;
    for (int i = 0; i < 10; ++i) target = audio_latency_target_after_underflow(target);
    assert(target == 80);
    for (int i = 0; i < 20; ++i) target = audio_latency_target_after_stability(target);
    assert(target == 35);
}
