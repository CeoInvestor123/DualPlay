// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include <chiaki/frameprocessor.h>
#include <chiaki/fec.h>
#include <assert.h>
#include <stdio.h>
#include <string.h>

static unsigned calls;
static bool bad_padding;
// Stub parity implementation: test frame processor policy, not Reed-Solomon mathematics.
ChiakiErrorCode chiaki_fec_decode(uint8_t *buf, size_t size, size_t stride, unsigned int k, unsigned int m, const unsigned int *erasures, size_t count)
{
    (void)size; (void)k; (void)m;
    calls++;
    for(size_t i=0; i<count; i++) {
        uint8_t *unit = buf + stride * erasures[i];
        unit[0] = bad_padding ? 255 : 0;
        unit[1] = 0;
        unit[2] = 0x42;
    }
    return CHIAKI_ERR_SUCCESS;
}
int main(void)
{
    ChiakiFrameProcessor fp;
    chiaki_frame_processor_init(&fp, NULL);
    uint8_t sample[] = {0, 0, 0x11, 0x22};
    ChiakiTakionAVPacket pkt = {.is_video=true, .units_in_frame_total=2, .units_in_frame_fec=0,
        .unit_index=0, .data=sample, .data_size=sizeof(sample)};
    uint8_t *frame; size_t len;
    assert(chiaki_frame_processor_alloc_frame(&fp, &pkt) == CHIAKI_ERR_SUCCESS);
    assert(fp.units_fec_expected == 0);
    assert(chiaki_frame_processor_put_unit(&fp, &pkt) == CHIAKI_ERR_SUCCESS);
    assert(chiaki_frame_processor_flush(&fp, &frame, &len) == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FEC_FAILED);
    assert(calls == 0);
    assert(chiaki_frame_processor_flush(&fp, &frame, &len) == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FAILED);

    pkt.units_in_frame_total=3; pkt.units_in_frame_fec=1;
    assert(chiaki_frame_processor_alloc_frame(&fp, &pkt) == CHIAKI_ERR_SUCCESS);
    assert(fp.units_source_expected == 2 && fp.units_fec_expected == 1);
    assert(chiaki_frame_processor_put_unit(&fp, &pkt) == CHIAKI_ERR_SUCCESS);
    assert(!chiaki_frame_processor_flush_possible(&fp)); // parity unit 2 has not arrived yet
    pkt.unit_index=2;
    assert(chiaki_frame_processor_put_unit(&fp, &pkt) == CHIAKI_ERR_SUCCESS);
    assert(fp.units_fec_received == 1);
    assert(chiaki_frame_processor_flush_possible(&fp));
    assert(chiaki_frame_processor_flush(&fp, &frame, &len) == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FEC_SUCCESS);
    assert(calls == 1 && len == 4 && frame[0] == 0x11 && frame[2] == 0x42);
    uint8_t saved[4]; memcpy(saved, frame, len);
    pkt.unit_index=1;
    assert(chiaki_frame_processor_put_unit(&fp, &pkt) == CHIAKI_ERR_INVALID_DATA);
    assert(memcmp(saved, frame, len) == 0);
    pkt.unit_index=0; bad_padding=true;
    assert(chiaki_frame_processor_alloc_frame(&fp, &pkt) == CHIAKI_ERR_SUCCESS);
    assert(chiaki_frame_processor_put_unit(&fp, &pkt) == CHIAKI_ERR_SUCCESS);
    pkt.unit_index=2;
    assert(chiaki_frame_processor_put_unit(&fp, &pkt) == CHIAKI_ERR_SUCCESS);
    assert(chiaki_frame_processor_flush(&fp, &frame, &len) == CHIAKI_FRAME_PROCESSOR_FLUSH_RESULT_FEC_FAILED);
    chiaki_frame_processor_fini(&fp);
    puts("FEC bounds, invalid recovered padding, and immutable flushed frame: OK");
    return 0;
}
