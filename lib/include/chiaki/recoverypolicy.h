// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_RECOVERY_POLICY_H
#define CHIAKI_RECOVERY_POLICY_H
#include <stdbool.h>
#include <stdint.h>
static inline bool chiaki_recovery_request_due(uint64_t now, uint64_t last, bool waiting, unsigned retries)
{
	uint64_t cooldown = waiting ? (retries >= 2 ? 1250 : 750) : 500;
	return !last || (now >= last && now - last >= cooldown);
}
#endif
