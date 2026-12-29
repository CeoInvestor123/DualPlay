// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include <chiaki/beta49_recovery.h>

static bool beta49_recovery_enabled = false;

CHIAKI_EXPORT void chiaki_set_beta49_recovery(bool enabled)
{
	beta49_recovery_enabled = enabled;
}

CHIAKI_EXPORT bool chiaki_beta49_recovery_enabled(void)
{
	return beta49_recovery_enabled;
}
