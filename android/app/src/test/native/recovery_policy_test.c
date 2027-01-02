#include <assert.h>
#include <chiaki/recoverypolicy.h>
#include <chiaki/reorderdeadline.h>
int main(void) {
	assert(!chiaki_beta49_recovery_enabled());
	assert(chiaki_recovery_request_due(100, 0, false, 0));
	assert(!chiaki_recovery_request_due(599, 100, false, 0));
	assert(chiaki_recovery_request_due(600, 100, false, 0));
	assert(!chiaki_recovery_request_due(199, 100, true, 0));
	assert(chiaki_recovery_request_due(200, 100, true, 0));
	chiaki_set_beta49_recovery(true);
	assert(!chiaki_recovery_request_due(1099, 100, false, 0));
	assert(chiaki_recovery_request_due(1100, 100, false, 0));
	chiaki_set_beta49_recovery(false);
	assert(!chiaki_video_silence_probe_due(2000, 0, 0));
	assert(!chiaki_video_silence_probe_due(449, 100, 0));
	assert(chiaki_video_silence_probe_due(450, 100, 0));
	assert(!chiaki_video_silence_probe_due(1449, 100, 450));
	assert(chiaki_video_silence_probe_due(1450, 100, 450));
	assert(!chiaki_video_silence_probe_due(1450, 1400, 450));
    assert(chiaki_away_recovery_request_due(100, 0, 0));
    assert(!chiaki_away_recovery_request_due(2599, 100, 1));
    assert(chiaki_away_recovery_request_due(2600, 100, 1));
    assert(!chiaki_away_recovery_request_due(7599, 2600, 2));
    assert(chiaki_away_recovery_request_due(7600, 2600, 2));
    assert(!chiaki_away_recovery_request_due(17599, 7600, 3));
    assert(chiaki_away_recovery_request_due(17600, 7600, 3));
    assert(!chiaki_away_video_silence_probe_due(1599, 100, 0));
    assert(chiaki_away_video_silence_probe_due(1600, 100, 0));
    assert(!chiaki_away_video_silence_probe_due(6599, 100, 1600));
    assert(chiaki_away_video_silence_probe_due(6600, 100, 1600));
    // Regression guard: Local video FEC and direct V20 audio wait stay as before.
    assert(chiaki_video_reorder_budget_for_path(22000, 1, 2000) == 40000);
    assert(chiaki_video_reorder_budget_for_path(22000, 0, 2000) == 22000);
    assert(chiaki_audio_reorder_budget_v20_pressure(40000, 2000, 2000, 2000000, 0) == 20000);
    assert(chiaki_audio_reorder_budget_v20_pressure(40000, 2000, 2000, 2000000, 3000000) == 40000);
    // Explicit Away path: never apply the WAN 80 ms per-gap wait to every gap.
    assert(chiaki_away_reorder_budget_us(7300, 80000, false, true) == 42300);
    assert(chiaki_away_reorder_budget_us(7300, 80000, false, false) == 42300);
    assert(chiaki_away_reorder_budget_us(40000, 80000, false, true) == 60000);
    assert(chiaki_away_reorder_budget_us(0, 12000, false, false) == 35000);
    assert(chiaki_away_reorder_budget_us(7300, 80000, true, false) == 40000);
    assert(chiaki_away_reorder_budget_us(0, 12000, true, false) == 30000);
    return 0;
}
