#include <assert.h>
#include <chiaki/recoverypolicy.h>
int main(void) {
	assert(chiaki_recovery_request_due(100, 0, false, 0));
	assert(!chiaki_recovery_request_due(599, 100, false, 0));
	assert(chiaki_recovery_request_due(600, 100, false, 0));
	assert(!chiaki_recovery_request_due(449, 100, true, 0));
	assert(chiaki_recovery_request_due(450, 100, true, 0));
	assert(!chiaki_recovery_request_due(649, 100, true, 1));
	assert(chiaki_recovery_request_due(650, 100, true, 1));
	assert(!chiaki_recovery_request_due(899, 100, true, 2));
	assert(chiaki_recovery_request_due(900, 100, true, 2));
	assert(!chiaki_recovery_request_due(99, 100, true, 2));
	return 0;
}

