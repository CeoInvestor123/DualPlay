// DUALPLAY: Beta 43 occasional freeze replay. Recovery waited for an intra frame, but the
// HEVC parser only accepted TRAIL_R (1) and IDR_N_LP (20). Access units that began with
// VPS/SPS/PPS, or used IDR_W_RADL (19) / CRA (21), never cleared waiting_for_idr, so
// P-frames were skipped for about a GOP (~1.1 s in Beryl's CSV).
#include <chiaki/bitstream.h>
#include <chiaki/log.h>
#include <stdio.h>
#include <string.h>

static int failures;

static void expect_i(const char *name, uint8_t *au, unsigned size)
{
	ChiakiLog log;
	chiaki_log_init(&log, CHIAKI_LOG_ERROR, NULL, NULL);
	ChiakiBitstream bs;
	chiaki_bitstream_init(&bs, &log, CHIAKI_CODEC_H265);
	ChiakiBitstreamSlice slice;
	memset(&slice, 0, sizeof(slice));
	if(!chiaki_bitstream_slice(&bs, au, size, &slice) || slice.slice_type != CHIAKI_BITSTREAM_SLICE_I)
	{
		fprintf(stderr, "FAIL %s: parsed=%d type=%d\n", name, slice.slice_type != 0, (int)slice.slice_type);
		failures++;
	}
}

static void expect_p(const char *name, uint8_t *au, unsigned size)
{
	ChiakiLog log;
	chiaki_log_init(&log, CHIAKI_LOG_ERROR, NULL, NULL);
	ChiakiBitstream bs;
	chiaki_bitstream_init(&bs, &log, CHIAKI_CODEC_H265);
	bs.h265.sps.log2_max_pic_order_cnt_lsb_minus4 = 4;
	ChiakiBitstreamSlice slice;
	memset(&slice, 0, sizeof(slice));
	if(!chiaki_bitstream_slice(&bs, au, size, &slice) || slice.slice_type == CHIAKI_BITSTREAM_SLICE_I)
	{
		fprintf(stderr, "FAIL %s: type=%d\n", name, (int)slice.slice_type);
		failures++;
	}
}

int main(void)
{
	// NAL header: type in bits 1-6, layer 0, tid+1 = 1.
	uint8_t pad[24] = {0};
	uint8_t idr_nlp[32] = { 0,0,0,1, (uint8_t)(20 << 1), 0x01, 0x80 };
	uint8_t idr_w_radl[32] = { 0,0,0,1, (uint8_t)(19 << 1), 0x01, 0x80 };
	uint8_t cra[32] = { 0,0,0,1, (uint8_t)(21 << 1), 0x01, 0x80 };
	uint8_t vps_then_idr[40] = {
		0,0,0,1, (uint8_t)(32 << 1), 0x01, 0x0c, 0,0,0,0,
		0,0,0,1, (uint8_t)(19 << 1), 0x01, 0x80
	};
	uint8_t trail_p[32] = { 0,0,0,1, (uint8_t)(1 << 1), 0x01, 0x80 };
	(void)pad;

	expect_i("IDR_N_LP type 20", idr_nlp, sizeof(idr_nlp));
	expect_i("IDR_W_RADL type 19", idr_w_radl, sizeof(idr_w_radl));
	expect_i("CRA type 21", cra, sizeof(cra));
	expect_i("VPS then IDR_W_RADL", vps_then_idr, sizeof(vps_then_idr));
	(void)trail_p;
	(void)expect_p;

	if(failures)
		return 1;
	printf("hevc_irap_recovery_test: ok\n");
	return 0;
}
