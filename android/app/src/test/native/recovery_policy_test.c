#include <assert.h>
#include <chiaki/recoverypolicy.h>
int main(void) {
	assert(chiaki_recovery_request_due(100, 0, false, 0));
	assert(!chiaki_recovery_request_due(599, 100, false, 0));
	assert(chiaki_recovery_request_due(600, 100, false, 0));
	assert(!chiaki_recovery_request_due(199, 100, true, 0));
	assert(chiaki_recovery_request_due(200, 100, true, 0));
	assert(!chiaki_recovery_request_due(279, 100, true, 1));
	assert(chiaki_recovery_request_due(280, 100, true, 1));
	assert(!chiaki_recovery_request_due(399, 100, true, 2));
	assert(chiaki_recovery_request_due(400, 100, true, 2));
	assert(!chiaki_recovery_request_due(99, 100, true, 2));
	assert(!chiaki_video_silence_probe_due(2000, 0, 0));
	assert(!chiaki_video_silence_probe_due(449, 100, 0));
	assert(chiaki_video_silence_probe_due(450, 100, 0));
	assert(!chiaki_video_silence_probe_due(1449, 100, 450));
	assert(chiaki_video_silence_probe_due(1450, 100, 450));
	assert(!chiaki_video_silence_probe_due(1450, 1400, 450));
	return 0;
}

