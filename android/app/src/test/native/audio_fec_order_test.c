// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include <chiaki/audioreceiver.h>
#include <chiaki/session.h>
#include <assert.h>
#include <stdio.h>
#include <string.h>

// The receiver only uses this diagnostic formatter on error paths.
const char *chiaki_error_string(ChiakiErrorCode code) { (void)code; return "test error"; }

typedef struct { unsigned count, concealed; unsigned char samples[16]; } TestSink;
static void frame_cb(uint8_t *buf, size_t size, void *user)
{
    TestSink *sink = user;
    assert(sink->count < sizeof(sink->samples));
    if(!buf) { sink->concealed++; sink->samples[sink->count++] = 255; }
    else { assert(size == 1); sink->samples[sink->count++] = buf[0]; }
}
static void packet(ChiakiAudioReceiver *receiver, uint16_t frame, uint8_t sources, uint8_t fec, uint8_t *data)
{
    ChiakiTakionAVPacket p = {0};
    p.codec = 5;
    p.frame_index = frame;
    p.units_in_frame_total = sources + fec;
    p.units_in_frame_fec = (1u << 8) | ((unsigned)fec << 4) | sources;
    p.data = data;
    p.data_size = sources + fec;
    chiaki_audio_receiver_av_packet(receiver, &p);
}
int main(void)
{
    ChiakiSession session = {0};
    ChiakiLog log = {0};
    TestSink sink = {0};
    ChiakiAudioReceiver receiver;
    chiaki_log_init(&log, 0, NULL, NULL);
    session.log = &log;
    session.audio_sink.user = &sink;
    session.audio_sink.frame_cb = frame_cb;
    assert(chiaki_audio_receiver_init(&receiver, &session, NULL) == CHIAKI_ERR_SUCCESS);
    uint8_t initial[] = {0, 1, 2};
    packet(&receiver, 0, 3, 0, initial);
    // The packet for frame 4 contains the exact missing frame 3 as redundancy.
    uint8_t recover[] = {4, 3};
    packet(&receiver, 4, 1, 1, recover);
    uint8_t normal[] = {5};
    packet(&receiver, 5, 1, 0, normal);
    assert(sink.count == 6);
    assert(sink.concealed == 0);
    for(unsigned i = 0; i < 6; i++) assert(sink.samples[i] == i);
    chiaki_audio_receiver_fini(&receiver);
    puts("Audio FEC recovery order passed");
    return 0;
}
