#include <assert.h>
#include "video-pacing-policy.h"
int main(void)
{
    assert(video_present_us(12000, 0, 60) == 12000);
    assert(video_present_us(11000, 10000, 60) == 17000);
    assert(video_present_us(20000, 10000, 60) == 22500);
    assert(video_present_us(27000, 10000, 60) == 27000);
    assert(video_present_us(90000, 10000, 60) == 90000);
    assert(video_present_us(11000, 10000, 30) == 11000);
    assert(!video_pacing_old(33000, 60));
    assert(video_pacing_old(34000, 60));
    assert(!video_pacing_old(34000, 30));
    assert(video_pacing_stutter(51000, 60));
    assert(!video_pacing_stutter(51000, 30));
    assert(video_pacing_poll_us(true, 2999, 60) == 1000);
    assert(video_pacing_poll_us(true, 8000, 60) == 500);
    assert(video_pacing_poll_us(true, 17000, 60) == 1000);
    assert(video_pacing_poll_us(false, 8000, 60) == 1000);
    assert(video_pacing_poll_us(true, 8000, 30) == 1000);
    assert(video_pacing_poll_us(true, 8000, 0) == 1000);
    uint32_t gaps[101];
    for(int i = 0; i < 99; ++i) gaps[i] = 16667;
    gaps[99] = 50000;
    gaps[100] = 100000;
    assert(video_pacing_low1_millifps(gaps, 101) == 13333);
    assert(video_pacing_low1_millifps(gaps, 0) == 0);
}
