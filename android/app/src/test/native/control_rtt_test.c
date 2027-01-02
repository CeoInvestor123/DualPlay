#include <assert.h>
#include <chiaki/feedbackinterval.h>
#include <chiaki/controlrtt.h>
#include <chiaki/reorderdeadline.h>
int main(void)
{
    assert(chiaki_feedback_local_interval(true, 1) == 1);
    assert(chiaki_feedback_local_interval(true, 4) == 4);
    assert(chiaki_feedback_local_interval(false, 1) == 4);
    assert(chiaki_feedback_local_interval(false, 4) == 4);
    assert(chiaki_audio_reorder_budget_v20(40000, 2412, 2700) == 20000);
    assert(chiaki_audio_reorder_budget_v20_pressure(40000, 2412, 2700, 100, 1000) == 40000);
    assert(chiaki_audio_reorder_budget_v20_pressure(40000, 2412, 2700, 1000, 1000) == 20000);
    assert(chiaki_audio_reorder_budget_v20_pressure(80000, 24000, 25000, 1000, 1000) == 80000);
    assert(chiaki_audio_reorder_budget_v20(40000, 2412, 47000) == 40000);
    assert(chiaki_audio_reorder_budget_v20(40000, 0, 2700) == 40000);
    assert(chiaki_audio_reorder_budget_v20(40000, 2412, 0) == 40000);
    assert(chiaki_audio_reorder_budget_v20(80000, 24000, 25000) == 80000);
    assert(chiaki_audio_reorder_budget_v20(12000, 2412, 2700) == 12000);
	assert(chiaki_control_rtt_sample(1000, 2500, 0, true) == 1500);
	assert(!chiaki_control_rtt_sample(1000, 2500, 1, true));
	assert(!chiaki_control_rtt_sample(1000, 2500, 0, false));
	assert(!chiaki_control_rtt_sample(0, 2500, 0, true));
	assert(!chiaki_control_rtt_sample(3000, 2500, 0, true));
	assert(chiaki_control_rtt_fresh(1000, 3001000));
	assert(!chiaki_control_rtt_fresh(1000, 3001001));
	assert(!chiaki_control_rtt_fresh(0, 1));
	assert(chiaki_control_rtt_fresh(1000, 980));
	assert(!chiaki_control_rtt_fresh(1000, 800));
	assert(chiaki_video_reorder_budget(40000, 80) == 40000); // queued packets may be FEC parity; wait the LAN maximum
	assert(chiaki_video_reorder_budget(40000, 79) == 40000);
	assert(chiaki_video_reorder_deadline(40000, 1000) == 33000);
	assert(chiaki_video_reorder_seed_us(3000) == 22000);
	assert(chiaki_video_reorder_seed_us(24310) == 36310);
	assert(chiaki_video_reorder_path_max_us(24310) == 80000);
	assert(chiaki_video_reorder_budget_for_path(40000, 80, 24310) == 80000);
	assert(chiaki_video_reorder_deadline_for_path(36310, 1000, 24310) == 30232);
	return 0;
}
