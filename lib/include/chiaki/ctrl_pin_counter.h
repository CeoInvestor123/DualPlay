// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_CTRL_PIN_COUNTER_H
#define CHIAKI_CTRL_PIN_COUNTER_H

#include <chiaki/common.h>
#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// DUALPLAY: PS4 RUDP login PIN uses the current ctrl counter, same as TCP.
// PS5 keeps the previous RUDP rule, which encrypts with the previous counter.
CHIAKI_EXPORT uint64_t chiaki_ctrl_login_pin_encrypt_counter(uint64_t *local_counter, bool rudp, bool ps5);
CHIAKI_EXPORT bool chiaki_ctrl_login_pin_payload_ok(const uint8_t *pin, size_t pin_size);

#ifdef __cplusplus
}
#endif

#endif
