#include <assert.h>
#include <chiaki/controlrtt.h>
#include <chiaki/reorderdeadline.h>
int main(void)
{
	assert(chiaki_control_rtt_sample(1000, 2500, 0, true) == 1500);
	assert(!chiaki_control_rtt_sample(1000, 2500, 1, true));
	assert(!chiaki_control_rtt_sample(1000, 2500, 0, false));
	assert(!chiaki_control_rtt_sample(0, 2500, 0, true));
	assert(!chiaki_control_rtt_sample(3000, 2500, 0, true));
	assert(chiaki_control_rtt_fresh(1000, 3001000));
	assert(!chiaki_control_rtt_fresh(1000, 3001001));
	assert(!chiaki_control_rtt_fresh(0, 1));
	assert(chiaki_video_reorder_budget(40000, 80) == 8000);
	assert(chiaki_video_reorder_budget(40000, 79) == 40000);
	assert(chiaki_video_reorder_deadline(40000, 1000) == 33000);
	return 0;
}
