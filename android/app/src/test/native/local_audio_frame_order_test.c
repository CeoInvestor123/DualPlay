// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include <chiaki/audioreceiver.h>
#include <chiaki/session.h>
#include <chiaki/takionaudioorder.h>
#include <assert.h>
#include <stdio.h>
#include <string.h>

// Test-only diagnostic function. Real receiver/packet-stat sources linked.
const char *chiaki_error_string(ChiakiErrorCode code) { (void)code; return "test error"; }

typedef struct { unsigned count, concealed; unsigned char samples[64]; } TestSink;
static void frame_cb(uint8_t *buf, size_t size, void *user)
{
    TestSink *sink = user;
    assert(sink->count < sizeof(sink->samples));
    if(!buf) { sink->concealed++; sink->samples[sink->count++] = 255; }
    else { assert(size == 1); sink->samples[sink->count++] = buf[0]; }
}

static void haptic_cb(uint8_t *buf, size_t size, void *user)
{
    TestSink *sink = user;
    assert(sink->count < sizeof(sink->samples) && buf && size == 120);
    sink->samples[sink->count++] = buf[0];
}

static void packet(ChiakiAudioReceiver *receiver, uint16_t index, uint16_t frame, bool haptic,
                  uint8_t sources, uint8_t fec, uint8_t *data)
{
    ChiakiTakionAVPacket p = {0};
    p.codec = 5;
    p.packet_index = index;
    p.frame_index = frame;
    p.is_haptics = haptic;
    p.audio_frame_ordered = !haptic;
    p.units_in_frame_total = sources + fec;
    unsigned unit_size = haptic ? 120u : 1u;
    p.units_in_frame_fec = (unit_size << 8) | ((unsigned)fec << 4) | sources;
    p.data = data;
    p.data_size = unit_size * (sources + fec);
    chiaki_audio_receiver_av_packet(receiver, &p);
}

int main(void)
{
    assert(chiaki_takion_local_audio_frame_order(true, 20, true, 2500));
    assert(!chiaki_takion_local_audio_frame_order(true, 20, false, 2500));
    assert(!chiaki_takion_local_audio_frame_order(true, 20, true, 0));
    assert(!chiaki_takion_local_audio_frame_order(true, 20, true, 9000));
    assert(!chiaki_takion_local_audio_frame_order(true, 12, true, 2500));
    assert(!chiaki_takion_local_audio_frame_order(false, 20, true, 2500));

    ChiakiTakionAudioSequenceTrace trace = {0};
    chiaki_takion_audio_sequence_observe(&trace, false, 65534u, 1000);
    chiaki_takion_audio_sequence_observe(&trace, true, 65535u, 2000);
    chiaki_takion_audio_sequence_observe(&trace, true, 0u, 3000);
    chiaki_takion_audio_sequence_observe(&trace, false, 1u, 4000);
    chiaki_takion_audio_sequence_observe(&trace, false, 1u, 4001); // duplicate
    assert(trace.audio_gap_slots == 2 && trace.haptic_gap_matches == 2 && trace.nonforward_audio == 1);
    chiaki_takion_audio_sequence_observe(&trace, false, 3u, 5000); // unmatched gap
    assert(trace.audio_gap_slots == 3 && trace.haptic_gap_matches == 2);

    ChiakiSession session = {0};
    ChiakiLog log = {0};
    ChiakiPacketStats stats;
    TestSink audio = {0}, haptic = {0};
    ChiakiAudioReceiver a, h;
    chiaki_log_init(&log, 0, NULL, NULL);
    session.log = &log;
    session.audio_sink.user = &audio;
    session.audio_sink.frame_cb = frame_cb;
    session.haptics_sink.user = &haptic;
    session.haptics_sink.frame_cb = haptic_cb;
    assert(chiaki_packet_stats_init(&stats) == CHIAKI_ERR_SUCCESS);
    assert(chiaki_audio_receiver_init(&a, &session, &stats) == CHIAKI_ERR_SUCCESS);
    assert(chiaki_audio_receiver_init(&h, &session, NULL) == CHIAKI_ERR_SUCCESS);
    uint8_t first[] = {0,1,2};
    packet(&a, 100, 0, false, 3, 0, first);
    uint8_t vibration[120] = {42};
    packet(&h, 101, 0, true, 1, 0, vibration);
    assert(audio.count == 3 && haptic.count == 1 && haptic.samples[0] == 42);
    uint8_t silent[120] = {0};
    packet(&h, 112, 2, true, 1, 0, silent); // source silence is delivered, not trimmed
    packet(&h, 113, 2, true, 1, 0, silent); // duplicate
    packet(&h, 114, 1, true, 1, 0, vibration); // unseen late
    assert(haptic.count == 2 && haptic.samples[1] == 0);
    assert(h.haptic_stats.datagrams == 4 && h.haptic_stats.delivered == 2 &&
           h.haptic_stats.delivered_samples == 60 && h.haptic_stats.silent == 1 &&
           h.haptic_stats.source_duplicate == 1 && h.haptic_stats.source_late == 1);
    uint8_t fourth[] = {4};
    packet(&a, 103, 4, false, 1, 0, fourth); // real reorder: wait for 3
    assert(audio.count == 3 && audio.concealed == 0);
    uint8_t third[] = {3};
    packet(&a, 102, 3, false, 1, 0, third);
    assert(audio.count == 5 && audio.samples[3] == 3 && audio.samples[4] == 4);
    packet(&a, 102, 3, false, 1, 0, third); // late duplicate
    assert(audio.count == 5);

    // FEC and all sources in one datagram are ingested before concealment.
    uint8_t fec[] = {6,7,5};
    packet(&a, 106, 6, false, 2, 1, fec);
    assert(audio.count == 8 && audio.samples[5] == 5 && audio.samples[7] == 7 && !audio.concealed);

    // Genuine loss: wait for limited lookahead, conceal missing frame once.
    uint8_t ninth[]={9}, tenth[]={10};
    packet(&a, 108, 9, false, 1, 0, ninth);
    assert(audio.count == 8);
    packet(&a, 109, 10, false, 1, 0, tenth);
    assert(audio.count == 11 && audio.concealed == 1 && audio.samples[8] == 255 && audio.samples[9] == 9);

    // A big frame discontinuity does not emit an unbounded concealment burst.
    uint8_t remote_jump[]={21};
    packet(&a, 110, 1000, false, 1, 0, remote_jump);
    assert(audio.count == 12 && audio.samples[11] == 21 && audio.concealed == 1);
    chiaki_audio_receiver_fini(&h);
    chiaki_audio_receiver_fini(&a);
    chiaki_packet_stats_fini(&stats);

    // Frame wrap and out-of-order arrival across the 16-bit boundary.
    memset(&audio, 0, sizeof(audio));
    assert(chiaki_audio_receiver_init(&a, &session, NULL) == CHIAKI_ERR_SUCCESS);
    uint8_t wrap[]={30,31,32}, later[]={34}, earlier[]={33};
    packet(&a, 1, 65534u, false, 3, 0, wrap);
    packet(&a, 3, 2, false, 1, 0, later);
    assert(audio.count == 3);
    packet(&a, 2, 1, false, 1, 0, earlier);
    assert(audio.count == 5 && audio.concealed == 0);
    for(unsigned i=0; i<5; ++i) assert(audio.samples[i] == i+30);
    chiaki_audio_receiver_fini(&a);

    // Multi-source datagrams larger than the eight-slot frame window still
    // deliver every contiguous frame without capacity drops.
    memset(&audio, 0, sizeof(audio));
    assert(chiaki_audio_receiver_init(&a, &session, NULL) == CHIAKI_ERR_SUCCESS);
    uint8_t big[12];
    for(unsigned i=0; i<sizeof(big); ++i) big[i]=(uint8_t)(40+i);
    packet(&a, 200, 0, false, sizeof(big), 0, big);
    assert(audio.count == sizeof(big) && !audio.concealed);
    for(unsigned i=0; i<sizeof(big); ++i) assert(audio.samples[i] == 40+i);
    chiaki_audio_receiver_fini(&a);
    puts("Local V20 audio ordering: path guard, diagnostic haptic interleave, ordered FEC, duplicate, bounded true loss, discontinuity, wrap and immediate haptics passed");
    return 0;
}
