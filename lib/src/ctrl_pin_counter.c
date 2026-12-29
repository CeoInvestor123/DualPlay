// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include <chiaki/ctrl_pin_counter.h>

CHIAKI_EXPORT uint64_t chiaki_ctrl_login_pin_encrypt_counter(uint64_t *local_counter, bool rudp, bool ps5)
{
	uint64_t current = (*local_counter)++;
	// The older RUDP rule encrypted the PIN with current-1. On PS4 that decrypts
	// to the wrong digits, and the console answers PIN incorrect. PS5 keeps that rule.
	if(rudp && ps5)
		return current - 1;
	return current;
}

CHIAKI_EXPORT bool chiaki_ctrl_login_pin_payload_ok(const uint8_t *pin, size_t pin_size)
{
	if(!pin || pin_size != 4)
		return false;
	for(size_t i = 0; i < pin_size; i++)
		if(pin[i] < '0' || pin[i] > '9')
			return false;
	return true;
}
