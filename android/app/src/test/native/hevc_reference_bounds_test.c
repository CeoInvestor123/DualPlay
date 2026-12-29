#include <chiaki/bitstream.h>
#include <chiaki/log.h>
#include <stdio.h>
#include <string.h>

int main(void)
{
	ChiakiLog log;
	chiaki_log_init(&log, CHIAKI_LOG_ERROR, NULL, NULL);
	ChiakiBitstream bitstream;
	chiaki_bitstream_init(&bitstream, &log, CHIAKI_CODEC_H265);
	uint8_t tiny[4] = { 0x00, 0x00, 0x01, 0x02 };
	if(chiaki_bitstream_slice_set_reference_frame(&bitstream, tiny, sizeof(tiny), 1))
	{
		fprintf(stderr, "short HEVC buffer must not be rewritten\n");
		return 1;
	}
	uint8_t zeros[32];
	memset(zeros, 0, sizeof(zeros));
	if(chiaki_bitstream_slice_set_reference_frame(&bitstream, zeros, sizeof(zeros), 0))
	{
		fprintf(stderr, "empty HEVC buffer must not be rewritten\n");
		return 1;
	}
	return 0;
}
