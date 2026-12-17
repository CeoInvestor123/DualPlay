// Regression: timing out one control packet must never acknowledge its elders.
#include <assert.h>
#include <chiaki/takion.h>
#include <chiaki/time.h>
#include "../../../../../lib/src/takionsendbuffer.c"

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_raw(ChiakiTakion *takion, const uint8_t *buf, size_t size)
{
    (void)takion; (void)buf; (void)size;
    return CHIAKI_ERR_SUCCESS;
}

int main(void)
{
    ChiakiTakion takion = {0};
    ChiakiTakionSendBuffer buffer = {0};
    buffer.takion = &takion;
    buffer.packets = calloc(3, sizeof(*buffer.packets));
    assert(buffer.packets);
    buffer.packets_count = buffer.packets_size = 3;
    uint64_t now = chiaki_time_now_monotonic_ms();
    for (size_t i = 0; i < 3; i++) {
        buffer.packets[i].seq_num = 100 + i;
        buffer.packets[i].buf = malloc(1);
        assert(buffer.packets[i].buf);
        buffer.packets[i].last_send_ms = now;
    }
    buffer.packets[1].last_send_ms = now - TAKION_DATA_RESEND_TIMEOUT_MS - 1;
    buffer.packets[1].tries = TAKION_DATA_RESEND_TRIES_MAX;
    takion_send_buffer_resend(&buffer);
    assert(buffer.packets_count == 2);
    assert(buffer.packets[0].seq_num == 100);
    assert(buffer.packets[1].seq_num == 102);
    assert(takion.control_rtt_samples == 0);
    for (size_t i = 0; i < buffer.packets_count; i++) free(buffer.packets[i].buf);
    free(buffer.packets);
}
