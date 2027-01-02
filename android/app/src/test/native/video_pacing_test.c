#include <assert.h>
#include "video-pacing-policy.h"
#include "video-annexb-config.h"
int main(void)
{
    assert(video_ingress_log_rejection(1));
    assert(!video_ingress_log_rejection(0));
    assert(!video_ingress_log_rejection(2));
    assert(video_ingress_log_rejection(64));
    assert(!video_ingress_log_rejection(65));
    assert(video_ingress_log_rejection(128));

    uint8_t out[64]; size_t len = 0;
    const uint8_t hevc[] = {0,0,0,1,0x40,1,0x55, 0,0,1,0x42,1,0x66, 0,0,1,0x26,1,0x77};
    assert(video_collect_codec_config(true, hevc, sizeof(hevc), out, sizeof(out), &len));
    assert(len == 13 && memcmp(out, hevc, len) == 0);
    assert(video_collect_codec_config(true, hevc, sizeof(hevc), out, 6, &len));
    assert(len == 6 && memcmp(out, hevc + 7, len) == 0);
    const uint8_t avc[] = {0,0,1,0x67,0x55, 0,0,1,0x68,0x66};
    assert(video_collect_codec_config(false, avc, sizeof(avc), out, sizeof(out), &len));
    assert(len == sizeof(avc) && memcmp(out, avc, len) == 0);
    const uint8_t ordinary[] = {0,0,1,0x65,0x66};
    assert(!video_collect_codec_config(false, ordinary, sizeof(ordinary), out, sizeof(out), &len) && !len);
    const uint8_t truncated[] = {0,0,0,1};
    assert(!video_collect_codec_config(true, truncated, sizeof(truncated), out, sizeof(out), &len) && !len);

    assert(video_present_us(12000, 0, 0, 60, 0) == 12000);
    assert(video_present_us(11000, 10000, 10000, 60, 0) == 17000);
    assert(video_present_us(20000, 10000, 10000, 60, 0) == 22500);
    assert(video_present_us(19000, 14000, 10000, 60, 0) == 22000);
    assert(video_present_us(27000, 10000, 10000, 60, 0) == 27000);
    assert(video_present_us(90000, 10000, 10000, 60, 0) == 90000);
    assert(video_present_us(11000, 10000, 10000, 30, 0) == 11000);
    assert(video_present_us(11000, 10000, 10000, 60, 1) == 13000);
    assert(video_present_us(11000, 10000, 10000, 60, 2) == 11000);
    assert(video_present_us(11000, 10000, 10000, 60, 3) == 18833);
    for(unsigned mode = 0; mode < 4; ++mode) {
        uint64_t prev = 0, last = 0;
        for(unsigned i = 1; i <= 10000; ++i) {
            uint64_t now = last + (i % 41 == 0 ? 121412u : 1u + (i * 721u) % 27000u);
            uint64_t out = video_present_us(now, prev, last, 60, mode);
            assert(out >= now && out - now <= (mode == 0 ? 6000u : mode == 1 ? 2000u : mode == 3 ? 8000u : 0u));
            if(now - last >= 16666) assert(out == now);
            prev = out;
            last = now;
        }
    }
    assert(video_pending_limit(false, 0) == 24);
    assert(video_pending_limit(false, 249999) == 24);
    assert(video_pending_limit(false, 250000) == 24);
    assert(video_pending_limit(false, 749999) == 24);
    assert(video_pending_limit(false, 750000) == 24);
    assert(video_pending_limit(false, 1499999) == 24);
    assert(video_pending_limit(false, 1500000) == 3);
    assert(video_pending_drain_limit(false, 749999) == 8);
    assert(video_pending_drain_limit(false, 1000000) == 8);
    assert(video_pending_drain_limit(true, 415000) == 4);
    assert(video_pending_drain_limit(true, 1000000) == 2);
    assert(video_pending_limit(true, 415000) == 16);
    assert(video_pending_limit(true, 999999) == 16);
    assert(video_pending_limit(true, 1000000) == 3);
    assert(video_pacing_pipeline_old_for_mode(5000, 35000, 60, 1));
    assert(!video_pacing_pipeline_old_for_mode(5000, 35000, 60, 0));
    assert(!video_pacing_pipeline_old_for_mode(5000, 35000, 60, 3));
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
    assert(video_pacing_poll_us(true, 0, 60, true) == 250);
    assert(video_pacing_poll_us(false, 0, 60, true) == 1000);
    uint32_t gaps[101];
    for(int i = 0; i < 99; ++i) gaps[i] = 16667;
    gaps[99] = 50000;
    gaps[100] = 100000;
    assert(video_pacing_low1_millifps(gaps, 101) == 13333);
    assert(video_pacing_low1_millifps(gaps, 0) == 0);
    assert(video_pending_transient_limit(3, 0, 89, 30) == 16);
    assert(video_pending_transient_limit(3, 15999, 90, 30) == 16);
    assert(video_pending_transient_limit(3, 16000, 89, 30) == 16);
    assert(video_pending_transient_limit(3, 50000, 90, 30) == 16);
    assert(video_pending_transient_limit(3, 50001, 90, 30) == 16);
    assert(video_pending_transient_limit(3, UINT64_MAX, 90, 30) == 3);
    assert(video_pending_transient_limit(3, 150001, 90, 30) == 3);
    assert(video_pending_transient_limit(3, 20000, 4097, 30) == 16);
    assert(video_pending_transient_limit(3, 20000, 90, 4097) == 16);
    assert(video_pending_transient_limit(16, 20000, 90, 30) == 16);
    assert(video_pending_admit(5, 6, 90, 30, 1));
    assert(!video_pending_admit(6, 6, 90, 30, 1));
    assert(!video_pending_admit(5, 6, VIDEO_PENDING_BYTES_MAX, 30, 1));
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
    video_gap_histogram_record(&h, UINT32_MAX);
    assert(h.count == 1000);
}

