// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_GKCRYPTWINDOW_H
#define CHIAKI_GKCRYPTWINDOW_H
#include <stdint.h>
#include <stdbool.h>

#define CHIAKI_GKCRYPT_KEY_RETAIN_BYTES (512u * 1024u)

/** Oldest key position that must stay available behind the newest requested position. */
static inline uint64_t chiaki_gkcrypt_retain_floor(uint64_t newest_key_pos, uint64_t retain_bytes)
{
	return newest_key_pos > retain_bytes ? newest_key_pos - retain_bytes : 0;
}

/** True when a late packet position is still inside the retained trailing window. */
static inline bool chiaki_gkcrypt_pos_retained(uint64_t key_pos, uint64_t newest_key_pos, uint64_t retain_bytes)
{
	return key_pos >= chiaki_gkcrypt_retain_floor(newest_key_pos, retain_bytes);
}

/**
 * When the generator must skip ahead, do not move the window past the retain floor.
 * Returns the new minimum key position, aligned down to chunk_size.
 */
static inline uint64_t chiaki_gkcrypt_skip_min(uint64_t newest_key_pos, uint64_t retain_bytes, uint64_t chunk_size)
{
	uint64_t floor = chiaki_gkcrypt_retain_floor(newest_key_pos, retain_bytes);
	if(chunk_size == 0)
		return floor;
	return (floor / chunk_size) * chunk_size;
}
#endif
