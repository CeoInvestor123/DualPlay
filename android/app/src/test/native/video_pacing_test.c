#include <assert.h>
#include "video-pacing-policy.h"
int main(void)
{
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
