#include <assert.h>
#include <chiaki/recoverypolicy.h>
int main(void) {
	assert(chiaki_recovery_request_due(100, 0, false, 0));
	assert(!chiaki_recovery_request_due(599, 100, false, 0));
	assert(chiaki_recovery_request_due(600, 100, false, 0));
	assert(!chiaki_recovery_request_due(499, 100, true, 0));
	assert(chiaki_recovery_request_due(500, 100, true, 0));
	assert(!chiaki_recovery_request_due(749, 100, true, 1));
	assert(chiaki_recovery_request_due(750, 100, true, 1));
	assert(!chiaki_recovery_request_due(1099, 100, true, 2));
	assert(chiaki_recovery_request_due(1100, 100, true, 2));
	assert(!chiaki_recovery_request_due(99, 100, true, 2));
	return 0;
}

