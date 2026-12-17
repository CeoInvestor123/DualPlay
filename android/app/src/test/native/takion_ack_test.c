#include <assert.h>
#include <chiaki/takionack.h>
int main(void)
{
    uint8_t ack[20] = {0};
    assert(!chiaki_takion_ack_valid(NULL, 12));
    assert(!chiaki_takion_ack_valid(ack, 10));
    assert(chiaki_takion_ack_valid(ack, 12));
    assert(!chiaki_takion_ack_valid(ack, 16));
    ack[9] = 1;
    assert(chiaki_takion_ack_valid(ack, 16));
    assert(!chiaki_takion_ack_valid(ack, 12));
    assert(!chiaki_takion_ack_valid(ack, 15));
    ack[11] = 1;
    assert(chiaki_takion_ack_valid(ack, 20));
    assert(!chiaki_takion_ack_valid(ack, 16));
    ack[8] = 255;
    assert(!chiaki_takion_ack_valid(ack, 20));
}
