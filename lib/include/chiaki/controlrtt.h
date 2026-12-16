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
	return at && now >= at && now - at <= 3000000;
}
#endif
