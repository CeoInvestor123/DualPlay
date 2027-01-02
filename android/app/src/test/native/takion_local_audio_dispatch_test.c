// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
// Unit-test the actual post-authentication AV parser/dispatcher. No sockets,
// credentials, encryption changes or test implementation enters production.
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include "../../../../../lib/src/takion.c"

typedef struct {
    unsigned count;
    uint16_t index[8];
    bool direct[8], haptic[8];
} TestDispatch;

static void observe(ChiakiTakionEvent *event, void *user)
{
    TestDispatch *d = user;
    assert(event->type == CHIAKI_TAKION_EVENT_TYPE_AV && d->count < 8);
    unsigned i = d->count++;
    d->index[i] = event->av->packet_index;
    d->direct[i] = event->av->audio_frame_ordered;
    d->haptic[i] = event->av->is_haptics;
}

static void send_av(ChiakiTakion *t, uint16_t index, uint16_t frame, bool haptic)
{
    size_t size = 9 + 19 + 1;
    uint8_t *buf = calloc(1, size);
    assert(buf);
    buf[0] = TAKION_PACKET_TYPE_AUDIO;
    uint8_t *av = buf + 9; // V20 extended header; validated above dispatcher in production
    av[0] = index >> 8; av[1] = index;
    av[2] = frame >> 8; av[3] = frame;
    av[6] = 0x20; // V20 audio mode 2, one source unit, no FEC
    av[8] = 5;
    av[18] = haptic ? 2 : 0;
    av[19] = 7;
    takion_handle_packet_av(t, TAKION_PACKET_TYPE_AUDIO, buf, size);
}

static void run(bool local)
{
    ChiakiTakion t = {0};
    ChiakiLog log;
    TestDispatch d = {0};
    chiaki_log_init(&log, 0, NULL, NULL);
    t.log = &log;
    t.version = 20;
    t.enable_crypt = true;
    t.direct_low_rtt_audio = local;
    t.path_rtt_us = 2500;
    t.av_packet_parse = chiaki_takion_v20_av_packet_parse;
    t.cb = observe;
    t.cb_user = &d;
    chiaki_key_state_init(&t.key_state);
    send_av(&t, 10, 5, false);
    send_av(&t, 11, 20, true);
    send_av(&t, 12, 6, false);
    assert(d.index[0] == 10 && d.index[1] == 11 && d.haptic[1] && !d.direct[1]);
    if(local) {
        assert(d.count == 3 && d.index[2] == 12 && d.direct[0] && d.direct[2]);
        assert(!t.audio_queue_initialized);
        assert(t.audio_sequence_trace.audio_packets == 2 && t.audio_sequence_trace.haptic_packets == 1);
        assert(t.audio_sequence_trace.audio_gap_slots == 1 && t.audio_sequence_trace.haptic_gap_matches == 1);
    } else {
        // Away keeps the existing packet reorder path; haptics still go immediately.
        assert(d.count == 2 && !d.direct[0] && t.audio_queue_initialized);
        assert(t.audio_sequence_trace.audio_packets == 0);
        chiaki_reorder_queue_fini(&t.audio_queue);
    }
}

int main(void)
{
    run(true);
    run(false);
    puts("Actual V20 AV dispatch: interleaved haptics do not stall Local audio; Away path preserved");
}
