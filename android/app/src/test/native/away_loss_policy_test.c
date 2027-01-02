#include <assert.h>
#include <chiaki/awayjitter.h>
#include <chiaki/reorderdeadline.h>
#include <chiaki/congestionpolicy.h>
#include <chiaki/recoverypolicy.h>
#include <chiaki/beta49_recovery.h>

int main(void)
{
	assert(!chiaki_recovery_request_due(199, 100, true, 0));
	chiaki_set_beta49_recovery(true);
	assert(chiaki_recovery_request_due(1000, 0, false, 0));
	assert(!chiaki_recovery_request_due(1999, 1000, false, 0));
	assert(chiaki_recovery_request_due(2000, 1000, true, 2));
	chiaki_set_beta49_recovery(false);

	assert(!chiaki_congestion_rtt_rising(26000, 26000));
	assert(!chiaki_congestion_rtt_rising(30000, 26000));
	assert(chiaki_congestion_rtt_rising(40000, 26000));
	assert(chiaki_congestion_should_report_loss(true, false));
	assert(chiaki_congestion_should_report_loss(true, true));
	assert(chiaki_congestion_should_report_loss(false, false));
    assert(chiaki_congestion_wire_count(334) == 334);
    assert(chiaki_congestion_wire_count(0) == 0);
    assert(chiaki_congestion_wire_count(70000) == 65535);
    assert(chiaki_congestion_wire_count(70000 - 65535) == 4465);
	assert(!chiaki_congestion_rtt_congested(28000, 7500)); // local spike under 40 ms
	assert(chiaki_congestion_rtt_congested(45000, 7500));
	assert(chiaki_congestion_rtt_congested(40000, 26000));

	assert(chiaki_away_reorder_budget_us(0, 20000, false, false) == 35000);
    assert(chiaki_away_reorder_budget_us(25000, 20000, false, false) == 60000);
    assert(chiaki_away_reorder_budget_us(0, 20000, true, false) == 30000);
    assert(chiaki_away_jitter_frames(false, true, true) == 0);
	assert(chiaki_away_jitter_frames(true, false, false) == 0);
	assert(chiaki_away_jitter_frames(true, true, false) == 1);
	assert(chiaki_away_jitter_frames(true, true, true) == 2);
	assert(chiaki_away_jitter_wait_us(2, 60) == 33332);
	return 0;
}
