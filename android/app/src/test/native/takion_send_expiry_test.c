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

    // An exact original ACK is sampled at the supplied dequeue timestamp,
    // not when parsing/locks eventually complete.
    ChiakiTakionSendBuffer timed = {0};
    timed.takion = &takion;
    timed.packets = calloc(1, sizeof(*timed.packets));
    assert(timed.packets);
    timed.packets_count = timed.packets_size = 1;
    timed.packets[0].seq_num = 200;
    timed.packets[0].buf = malloc(1);
    timed.packets[0].first_send_us = 1000000;
    assert(chiaki_mutex_init(&timed.mutex, false) == CHIAKI_ERR_SUCCESS);
    assert(chiaki_takion_send_buffer_ack_timed(&timed, 200, NULL, NULL, 1002000) == CHIAKI_ERR_SUCCESS);
    assert(takion.control_rtt_us == 2000 && takion.control_rtt_at_us == 1002000);
    assert(takion.control_rtt_samples == 1 && timed.packets_count == 0);
    chiaki_mutex_fini(&timed.mutex);
    free(timed.packets);
}
