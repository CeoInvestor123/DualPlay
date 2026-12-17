// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_TAKIONACK_H
#define CHIAKI_TAKIONACK_H
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
/* Validate exact wire length before reading or applying the cumulative ACK.
 * Gap blocks are intentionally not used to advance cumulative progress. */
static inline bool chiaki_takion_ack_valid(const uint8_t *buf, size_t len)
{
    if(!buf || len < 12) return false;
    size_t gaps = ((size_t)buf[8] << 8) | buf[9];
    size_t duplicates = ((size_t)buf[10] << 8) | buf[11];
    return len == 12 + 4 * (gaps + duplicates);
}
#endif
