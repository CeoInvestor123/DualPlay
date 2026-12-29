#include <chiaki/ctrl_pin_counter.h>
#include <stdio.h>
#include <stdlib.h>

static void expect(int ok, const char *what)
{
	if(!ok)
	{
		fprintf(stderr, "ctrl pin counter: %s\n", what);
		exit(1);
	}
}

int main(void)
{
	uint64_t ps4 = 4;
	expect(chiaki_ctrl_login_pin_encrypt_counter(&ps4, true, false) == 4, "PS4 RUDP PIN must use the current counter");
	expect(ps4 == 5, "PS4 RUDP PIN advances the stored counter once");

	uint64_t tcp = 4;
	expect(chiaki_ctrl_login_pin_encrypt_counter(&tcp, false, false) == 4, "PS4 TCP PIN uses the current counter");
	expect(tcp == 5, "PS4 TCP PIN advances the stored counter once");

	uint64_t ps5 = 4;
	expect(chiaki_ctrl_login_pin_encrypt_counter(&ps5, true, true) == 3, "PS5 RUDP PIN keeps the previous counter rule");
	expect(ps5 == 5, "PS5 RUDP PIN still advances the stored counter once");

	const uint8_t pin[] = { '1', '2', '9', '0' };
	expect(chiaki_ctrl_login_pin_payload_ok(pin, 4), "PIN payload is four ASCII digits");
	expect(!chiaki_ctrl_login_pin_payload_ok(pin, 3), "short PIN payload is rejected");
	return 0;
}
