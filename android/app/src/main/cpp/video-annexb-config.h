// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#pragma once
#include <stdbool.h>
#include <stdint.h>
#include <stddef.h>
#include <string.h>

/** Annex-B start code at offset, or 0 if none. */
static inline size_t annexb_start_len(const uint8_t *buf, size_t size, size_t offset)
{
	if(offset + 3 <= size && buf[offset] == 0 && buf[offset + 1] == 0 && buf[offset + 2] == 1)
		return 3;
	if(offset + 4 <= size && buf[offset] == 0 && buf[offset + 1] == 0 && buf[offset + 2] == 0 && buf[offset + 3] == 1)
		return 4;
	return 0;
}

static inline int next_annexb_nal(const uint8_t *buf, size_t size, size_t from, size_t *nal_off, size_t *nal_len, size_t *sc_len)
{
	for(size_t i = from; i < size; i++)
	{
		size_t sc = annexb_start_len(buf, size, i);
		if(!sc)
			continue;
		size_t start = i;
		size_t payload = i + sc;
		size_t end = size;
		for(size_t j = payload; j < size; j++)
		{
			if(annexb_start_len(buf, size, j))
			{
				end = j;
				break;
			}
		}
		*nal_off = start;
		*sc_len = sc;
		*nal_len = end - start;
		return 1;
	}
	return 0;
}

static inline bool nal_is_parameter_set(bool h265, uint8_t nal_header)
{
	if(h265)
	{
		unsigned type = (nal_header >> 1) & 0x3f; // HEVC nal_unit_type
		return type == 32 || type == 33 || type == 34; // VPS / SPS / PPS
	}
	unsigned type = nal_header & 0x1f; // H.264 nal_unit_type
	return type == 7 || type == 8; // SPS / PPS
}

static inline bool nal_is_vcl(bool h265, uint8_t nal_header)
{
	if(h265)
	{
		unsigned type = (nal_header >> 1) & 0x3f;
		return type <= 31; // HEVC VCL including IDR/CRA/TRAIL
	}
	unsigned type = nal_header & 0x1f;
	return type >= 1 && type <= 5;
}

/* Collect in-band parameter sets without accessing shared decoder state.
 * Preserve standalone profile headers verbatim and preserve the existing
 * overflow behavior. Return whether the sample contained parameter sets.
 */
static inline bool video_collect_codec_config(bool h265, const uint8_t *buf, size_t size,
        uint8_t *out, size_t capacity, size_t *out_size)
{
    *out_size = 0;
    if(!buf || size < 4) return false;
    bool saw_ps = false, saw_vcl = false;
    size_t offset = 0, nal_off = 0, nal_len = 0, sc_len = 0;
    while(next_annexb_nal(buf, size, offset, &nal_off, &nal_len, &sc_len)) {
        if(nal_len > sc_len) {
            uint8_t header = buf[nal_off + sc_len];
            if(nal_is_parameter_set(h265, header)) {
                saw_ps = true;
                if(nal_len <= capacity - *out_size) {
                    memcpy(out + *out_size, buf + nal_off, nal_len);
                    *out_size += nal_len;
                }
            } else if(nal_is_vcl(h265, header)) saw_vcl = true;
        }
        offset = nal_off + nal_len;
        if(offset <= nal_off) break;
    }
    if(saw_ps && !saw_vcl && size <= capacity) {
        memcpy(out, buf, size);
        *out_size = size;
    }
    return saw_ps;
}
