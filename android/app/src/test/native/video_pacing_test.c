#include <assert.h>
#include "video-pacing-policy.h"
int main(void)
{
    assert(video_pending_feed_with_ready_output(3, 0, true));
    assert(!video_pending_feed_with_ready_output(2, 0, true));
    assert(!video_pending_feed_with_ready_output(3, 1, true));
    assert(!video_pending_feed_with_ready_output(3, 0, false));

    assert(video_present_us(12000, 0, 0, 60, 0) == 12000);
    assert(video_present_us(11000, 10000, 10000, 60, 0) == 17000);
    assert(video_present_us(20000, 10000, 10000, 60, 0) == 22500);
    assert(video_present_us(19000, 14000, 10000, 60, 0) == 22000);
    assert(video_present_us(27000, 10000, 10000, 60, 0) == 27000);
    assert(video_present_us(90000, 10000, 10000, 60, 0) == 90000);
    assert(video_present_us(11000, 10000, 10000, 30, 0) == 11000);
    assert(video_present_us(11000, 10000, 10000, 60, 1) == 13000);
    assert(video_present_us(11000, 10000, 10000, 60, 2) == 11000);
    for(unsigned mode = 0; mode < 3; ++mode) {
        uint64_t prev = 0, last = 0;
        for(unsigned i = 1; i <= 10000; ++i) {
            uint64_t now = last + (i % 41 == 0 ? 121412u : 1u + (i * 721u) % 27000u);
            uint64_t out = video_present_us(now, prev, last, 60, mode);
            assert(out >= now && out - now <= (mode == 0 ? 6000u : mode == 1 ? 2000u : 0u));
            if(now - last >= 16666) assert(out == now);
            prev = out;
            last = now;
        }
    }
    assert(video_pending_limit(false, 0) == 16);
    assert(video_pending_limit(false, 249999) == 16);
    assert(video_pending_limit(false, 250000) == 16);
    assert(video_pending_limit(false, 749999) == 16);
    assert(video_pending_limit(false, 750000) == 16);
    assert(video_pending_limit(false, 1000000) == 3);
    assert(video_pending_drain_limit(false, 749999) == 4);
    assert(video_pending_drain_limit(false, 1000000) == 2);
    assert(video_pending_drain_limit(true, 415000) == 4);
    assert(video_pending_drain_limit(true, 1000000) == 2);
    assert(video_pending_limit(true, 415000) == 16);
    assert(video_pending_limit(true, 999999) == 16);
    assert(video_pending_limit(true, 1000000) == 3);
    assert(video_pacing_pipeline_old_for_mode(5000, 35000, 60, 1));
    assert(!video_pacing_pipeline_old_for_mode(5000, 35000, 60, 0));
    assert(!video_pacing_pipeline_old(5000, 49000, 60));
    assert(video_pacing_pipeline_old(5000, 51000, 60));
    assert(video_pacing_pipeline_old(34000, 34000, 60));
    assert(!video_pacing_pipeline_old(34000, 51000, 30));
    assert(!video_pacing_pipeline_old(34000, 51000, 0));
    assert(!video_pacing_old(33000, 60));
    assert(video_pacing_old(34000, 60));
    assert(!video_pacing_old(34000, 30));
    assert(video_pacing_stutter(51000, 60));
    assert(!video_pacing_stutter(51000, 30));
    assert(video_pacing_poll_us(true, 2999, 60, false) == 1000);
    assert(video_pacing_poll_us(true, 8000, 60, false) == 500);
    assert(video_pacing_poll_us(true, 17000, 60, false) == 1000);
    assert(video_pacing_poll_us(false, 8000, 60, false) == 1000);
    assert(video_pacing_poll_us(true, 8000, 30, false) == 1000);
    assert(video_pacing_poll_us(true, 8000, 0, false) == 1000);
    assert(video_pacing_poll_us(true, 0, 60, true) == 500);
    assert(video_pacing_poll_us(false, 0, 60, true) == 1000);
    uint32_t gaps[101];
    for(int i = 0; i < 99; ++i) gaps[i] = 16667;
    gaps[99] = 50000;
    gaps[100] = 100000;
    assert(video_pacing_low1_millifps(gaps, 101) == 13333);
    assert(video_pacing_low1_millifps(gaps, 0) == 0);
    assert(video_pending_burst_drain(2, 2) == 2);
    assert(video_pending_burst_drain(2, 3) == 4);
    assert(video_pending_admit(14, 16, 1024, 4096, 2));
    assert(!video_pending_admit(15, 16, 1024, 4096, 2));
    assert(!video_pending_admit(0, 16, 1, VIDEO_PENDING_BYTES_MAX, 1));
    assert(video_pending_admit(0, 3, 0, VIDEO_PENDING_BYTES_MAX, 1));
    assert(video_pacing_output_first(true, 999999));
    assert(video_pacing_output_first(true, 1000000));
    assert(!video_pacing_output_first(false, 0));
    VideoGapHistogram h = {0};
    assert(video_gap_histogram_low(&h, 100) == 0);
    for(unsigned i = 0; i < 998; ++i) video_gap_histogram_record(&h, 16667);
    video_gap_histogram_record(&h, 100000);
    assert(video_gap_histogram_low(&h, 1000) == 0);
    video_gap_histogram_record(&h, 1000000);
    assert(video_gap_histogram_low(&h, 1000) == 1000);
    assert(video_gap_histogram_low(&h, 100) > 8000 &&
           video_gap_histogram_low(&h, 100) < 8200);
    video_gap_histogram_record(&h, 0);
    assert(h.count == 1000);
}
