// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_CONTROLRTT_H
#define CHIAKI_CONTROLRTT_H
#include <stdint.h>
#include <stdbool.h>
static inline uint64_t chiaki_control_rtt_sample(uint64_t sent, uint64_t now, uint64_t retries, bool exact)
{
	return exact && retries == 0 && sent && now > sent ? now - sent : 0;
}
static inline bool chiaki_control_rtt_fresh(uint64_t at, uint64_t now)
{
	if(!at)
		return false;
	if(now >= at)
		return now - at <= 3000000;
	// CLOCK_MONOTONIC samples can be observed a few dozen microseconds early across threads.
	return at - now <= 100;
}
#endif
