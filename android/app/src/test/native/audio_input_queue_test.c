// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include <assert.h>
#include <stdio.h>
#include "audio-input-queue.h"
int main(void)
{
    AudioInputQueue queue = {0};
    AudioInputFrame frame;
    uint8_t payload = 0;
    for(unsigned i=0; i<6; i++) {
        payload = (uint8_t)i;
        assert(audio_input_queue_push(&queue, &payload, 1, 1000+i*1000));
    }
    assert(queue.count == 4 && queue.overflow == 2);
    for(unsigned i=2; i<6; ++i) {
        assert(audio_input_queue_pop(&queue, &frame, 10000));
        assert(frame.data[0] == i && frame.size == 1);
    }
    assert(!queue.count && !audio_input_queue_pop(&queue, &frame, 10000));
    payload = 7;
    assert(audio_input_queue_push(&queue, &payload, 1, 10000));
    payload = 8;
    assert(audio_input_queue_push(&queue, &payload, 1, 50000));
    assert(audio_input_queue_pop(&queue, &frame, 50001));
    assert(frame.data[0] == 8 && queue.stale == 1);
    assert(!audio_input_queue_push(&queue, &payload, AUDIO_INPUT_MAX_BYTES+1, 60000));
    assert(queue.rejected == 1);
    assert(!audio_input_queue_push(&queue, NULL, 0, 60000));
    assert(audio_input_queue_push(&queue, &payload, 1, 60000));
    audio_input_queue_reset(&queue);
    assert(queue.count == 0 && queue.reset_drops == 1);
    puts("Encoded audio queue: copy ownership, FIFO, oldest-drop, age bound, reset passed");
}
