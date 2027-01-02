// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_TAKION_AUDIO_ORDER_H
#define CHIAKI_TAKION_AUDIO_ORDER_H

#include <stdbool.h>
#include <stdint.h>
#include <stddef.h>

// Only the verified low-RTT, authenticated direct V20 path changes. Away,
// older consoles/protocols, and unknown startup RTT retain packet reordering.
static inline bool chiaki_takion_local_audio_frame_order(bool encrypted, uint8_t version, bool direct, uint64_t startup_rtt_us)
{
    return encrypted && version == 20 && direct && startup_rtt_us > 0 && startup_rtt_us <= 8000u;
}

// Diagnostic only: a haptics packet can use a sequence slot between audio
// packets. Never assume that this is the same namespace for every console.
// Track recently observed indices; matching gaps are evidence, not loss.
typedef struct {
    uint16_t haptic_seq[64];
    uint64_t haptic_at_us[64];
    uint16_t last_audio;
    bool have_audio;
    uint64_t audio_packets, haptic_packets, audio_gap_slots, haptic_gap_matches, nonforward_audio;
} ChiakiTakionAudioSequenceTrace;

static inline void chiaki_takion_audio_sequence_observe(ChiakiTakionAudioSequenceTrace *t,
    bool haptics, uint16_t seq, uint64_t now_us)
{
    if(haptics) {
        size_t slot = seq % 64u;
        t->haptic_seq[slot] = seq;
        t->haptic_at_us[slot] = now_us;
        ++t->haptic_packets;
        return;
    }
    ++t->audio_packets;
    if(!t->have_audio) {
        t->have_audio = true;
        t->last_audio = seq;
        return;
    }
    uint16_t advance = (uint16_t)(seq - t->last_audio);
    if(!advance || advance >= 32768u) {
        ++t->nonforward_audio;
        return;
    }
    t->audio_gap_slots += advance - 1u;
    // At most 64 recent slots, even across a large discontinuity/wrap.
    uint16_t inspect = advance > 64u ? 64u : (uint16_t)(advance - 1u);
    for(uint16_t i=1; i<=inspect; ++i) {
        uint16_t candidate = (uint16_t)(seq - i);
        size_t slot = candidate % 64u;
        uint64_t at = t->haptic_at_us[slot];
        if(at && t->haptic_seq[slot] == candidate && now_us >= at && now_us - at <= 1000000u)
            ++t->haptic_gap_matches;
    }
    t->last_audio = seq;
}
#endif
