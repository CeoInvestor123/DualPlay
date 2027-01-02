// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_ANDROID_AUDIO_INPUT_QUEUE_H
#define CHIAKI_ANDROID_AUDIO_INPUT_QUEUE_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

// Local encoded Opus frames are normally 10 ms. Bound queued work by both
// count and age. The owner supplies a short queue mutex; no codec/sink calls
// or allocation may run while it is held.
#define AUDIO_INPUT_QUEUE_CAPACITY 16 // burst storage, not a 160 ms playback target
#define AUDIO_INPUT_MAX_BYTES 1500
#define AUDIO_INPUT_MAX_AGE_US 160000u // retain short codec stalls; not a PCM playback target
typedef struct {
    uint8_t data[AUDIO_INPUT_MAX_BYTES];
    size_t size;
    uint64_t arrived_us;
} AudioInputFrame;
typedef struct {
    AudioInputFrame frames[AUDIO_INPUT_QUEUE_CAPACITY];
    size_t head, count, peak_count;
    uint64_t overflow, stale, rejected, reset_drops;
} AudioInputQueue;

static inline void audio_input_queue_reset(AudioInputQueue *q)
{
    q->reset_drops += q->count;
    q->head = q->count = 0;
}

static inline bool audio_input_queue_push(AudioInputQueue *q, const uint8_t *data,
    size_t size, uint64_t arrived_us)
{
    if(!data || !size || size > AUDIO_INPUT_MAX_BYTES) {
        if(size) ++q->rejected;
        return false;
    }
    // Discard expired queued work before making room for fresh burst arrivals.
    while(q->count && arrived_us >= q->frames[q->head].arrived_us &&
            arrived_us - q->frames[q->head].arrived_us > AUDIO_INPUT_MAX_AGE_US) {
        q->head = (q->head + 1) % AUDIO_INPUT_QUEUE_CAPACITY;
        --q->count;
        ++q->stale;
    }
    if(q->count == AUDIO_INPUT_QUEUE_CAPACITY) {
        q->head = (q->head + 1) % AUDIO_INPUT_QUEUE_CAPACITY;
        --q->count;
        ++q->overflow;
    }
    AudioInputFrame *f = &q->frames[(q->head + q->count) % AUDIO_INPUT_QUEUE_CAPACITY];
    memcpy(f->data, data, size);
    f->size = size;
    f->arrived_us = arrived_us;
    ++q->count;
    if(q->count > q->peak_count) q->peak_count = q->count;
    return true;
}

static inline bool audio_input_queue_pop(AudioInputQueue *q, AudioInputFrame *frame, uint64_t now_us)
{
    while(q->count) {
        AudioInputFrame *f = &q->frames[q->head];
        q->head = (q->head + 1) % AUDIO_INPUT_QUEUE_CAPACITY;
        --q->count;
        if(now_us >= f->arrived_us && now_us - f->arrived_us > AUDIO_INPUT_MAX_AGE_US) {
            ++q->stale;
            continue;
        }
        *frame = *f;
        return true;
    }
    return false;
}
#endif
