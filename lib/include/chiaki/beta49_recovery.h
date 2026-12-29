// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_BETA49_RECOVERY_H
#define CHIAKI_BETA49_RECOVERY_H

#include <chiaki/common.h>
#include <stdbool.h>

#ifdef __cplusplus
extern "C" {
#endif

// Off by default in 49.1. When off, key window, reorder wait, and IDR recovery use the pre-Beta-49 behavior.
CHIAKI_EXPORT void chiaki_set_beta49_recovery(bool enabled);
CHIAKI_EXPORT bool chiaki_beta49_recovery_enabled(void);

#ifdef __cplusplus
}
#endif

#endif
