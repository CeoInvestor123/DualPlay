#include <cassert>
#include <cmath>
#include <cstdio>
#include "audio-latency-policy.h"
int main()
{
    assert(audio_latency_direct_copy_frames(0, 1.0, 256, 128) == 128);
    assert(audio_latency_direct_copy_frames(4, 1.0, 10, 20) == 6);
    assert(audio_latency_direct_copy_frames(0.5, 1.0, 256, 128) == 0);
    assert(audio_latency_direct_copy_frames(0, 1.01, 256, 128) == 0);
    assert(audio_latency_direct_copy_frames(10, 1.0, 10, 20) == 0);
    assert(audio_latency_direct_copy_frames(0, 1.0, 10, 0) == 0);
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
    assert(audio_latency_recovery_high_water(22, false, 0) == 42);
    assert(audio_latency_recovery_high_water(22, false, 3000000) == 37);
    assert(audio_latency_recovery_high_water(80, false, 500000) == 48);
    assert(audio_latency_recovery_high_water(80, false, 3000000) == 43);
    assert(audio_latency_recovery_high_water(50, true, 0) == 100);
    assert(audio_latency_recovery_high_water(50, true, 3000000) == 100);
    assert(audio_latency_apply_seed(35, 22, false, true, false) == 20);
    assert(audio_latency_apply_seed(45, 22, false, true, true) == 20);
    assert(audio_latency_apply_seed(35, 50, true, true, false) == 50);
    assert(audio_latency_apply_seed(26, 22, false, false, false) == 20);
    assert(audio_latency_high_water(22) == 130);
    assert(audio_latency_high_water(80) == 150);
    assert(audio_latency_high_water_for_path(50, true) == 100);
    assert(audio_latency_high_water_for_path(50, false) == 130);
    assert(audio_latency_trim_water(22, false, 4000000, 500000) == 49);
    assert(audio_latency_trim_water(22, false, 4000000, 1000000) == 42);
    assert(audio_latency_trim_water(22, true, 4000000, 500000) == 92);
    assert(audio_latency_keep_after_trim(22) == 28);
    assert(audio_latency_keep_after_trim(80) == 86);
    assert(audio_latency_target_after_stability(80) == 72);
    assert(audio_latency_target_after_stability(40) == 36);
    assert(audio_latency_playback_step(true, 47, 22, 5) == 1.03);
    assert(audio_latency_target_after_underflow(22) == 32);
    assert(audio_latency_target_after_path_underflow(22, false, 250000) == 26);
    assert(audio_latency_target_after_path_underflow(22, false, 249999) == 26);
    assert(audio_latency_target_after_path_underflow(22, true, 250000) == 22);
    assert(audio_latency_target_after_path_underflow(79, false, 250000) == 28);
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
    assert(audio_latency_trim_keep_for_path(22, false, 100000) == 30);
    assert(audio_latency_trim_keep_for_path(22, false, 300000) == 26);
    assert(audio_latency_trim_keep_for_path(22, true, 100000) == 42);
    // Repeated local underflows, high RTT seeds and Away -> Local handover
    // must never allow the LAN target to climb back to the old 80-ms ceiling.
    double local = 22.0;
    for(int i = 0; i < 5000; ++i) {
        local = audio_latency_target_after_path_underflow(local, false, i % 2 ? 249999 : 250000);
        assert(local >= 20 && local <= 28);
    }
    assert(local == 28);
    assert(audio_latency_local_target(80) == 28);
    assert(audio_latency_local_target(0) == 20);
    assert(audio_latency_apply_seed(26, 50, false, false, true) == 26);
    assert(audio_latency_trim_water(35, false, 4000000, 0) == 55);
    assert(audio_latency_trim_water(35, false, 4000000, 1000000) == 48);
    assert(audio_latency_trim_keep_for_path(35, false, 100000) == 36);
    assert(audio_latency_trim_keep_for_path(35, false, 300000) == 32);
    // Away measured jitter replaces the fixed underflow ratchet and conflicting 70ms watermark.
    double wan = 50;
    for(int i = 0; i < 5000; ++i) wan = audio_latency_target_after_path_underflow(wan, true, 1);
    assert(wan == 50);
    assert(audio_latency_apply_seed(35, 50, true, false, true) == 50);
    assert(audio_latency_trim_water(wan, true, 4000000, 0) == 120);
    assert(audio_latency_trim_keep_for_path(wan, true, 1) == 70);
    // Reported Cat-Den 145ms PCM gap on ~20ms audio frames: calibrate to observed delivery, not RTT.
    double jitter = audio_away_jitter_update(0, 145000, 20000);
    assert(jitter == 125);
    assert(audio_away_target_for_jitter(jitter) == 120);
    assert(audio_away_target_for_jitter(2) == 35);
    for(int i = 0; i < 1000; ++i) jitter = audio_away_jitter_update(jitter, 20000, 20000);
    assert(audio_away_target_for_jitter(jitter) == 35);
    assert(audio_away_jitter_update(12, UINT64_MAX, 20000) == 12);
    for(double target = 35; target <= 120; target += 5) {
        assert(audio_latency_trim_water(target, true, 4000000, 0) >
            audio_latency_trim_keep_for_path(target, true, 1) + 5);
        assert(audio_latency_trim_water(target, true, 4000000, 2000000) >
            audio_latency_trim_keep_for_path(target, true, UINT64_MAX) + 5);
    }
    assert(audio_local_refill_wait(5, 20, 5, 10000));
    assert(!audio_local_refill_wait(20, 20, 5, 10000));
    assert(!audio_local_refill_wait(5, 20, 5, 60000));
    assert(audio_local_refill_wait(20, 20, 25, 10000));
    assert(audio_away_refill_wait(20, 80, 5, 100000));
    assert(!audio_away_refill_wait(80, 80, 5, 100000));
    assert(!audio_away_refill_wait(40, 80, 5, 250000));
    assert(audio_away_refill_wait(5, 80, 5, 250000));
    // Device presentation time based on a fresh monotonic timestamp.
    assert(std::abs(audio_latency_estimate_output_ms(1480, 1000, 1000000000, 1005000000, 48000) - 5) < 1e-6);
    assert(audio_latency_estimate_output_ms(1000, 1480, 1000000000, 1005000000, 48000) < 0);
    assert(audio_latency_estimate_output_ms(1480, 1000, 1000000000, 3000000001LL, 48000) < 0);
    assert(audio_latency_estimate_output_ms(1480, 1000, 1000000000, 999999999, 48000) < 0);
    assert(audio_latency_estimate_output_ms(1480, 1000, 1000000000, 1020000000, 48000) < 0);
    assert(audio_latency_estimate_output_ms(1480, 1000, 1000000000, 1005000000, 0) < 0);
    std::puts("Local audio target, Away policy, PCM copy and timestamp checks passed");
}
