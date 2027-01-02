// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include <chiaki/takion.h>
#include <chiaki/ecdh.h>
#include <assert.h>
#include <string.h>
#include <stdio.h>
#include <stdlib.h>

// No asynchronous key buffer in this host test; avoid linking unrelated FEC library.
void *chiaki_aligned_alloc(size_t alignment, size_t size) { return aligned_alloc(alignment, size); }
void chiaki_aligned_free(void *ptr) { free(ptr); }

static void key_exchange(bool p521)
{
    ChiakiECDH a, b;
    uint8_t handshake[16] = {1}, apub[133], bpub[133], asig[32], bsig[32];
    uint8_t asecret[66] = {0}, bsecret[66] = {0};
    size_t ap = sizeof(apub), bp = sizeof(bpub), as = sizeof(asig), bs = sizeof(bsig);
    assert((p521 ? chiaki_ecdh_init_p521(&a) : chiaki_ecdh_init(&a)) == CHIAKI_ERR_SUCCESS);
    assert((p521 ? chiaki_ecdh_init_p521(&b) : chiaki_ecdh_init(&b)) == CHIAKI_ERR_SUCCESS);
    assert(chiaki_ecdh_get_local_pub_key(&a, apub, &ap, handshake, asig, &as) == CHIAKI_ERR_SUCCESS);
    assert(chiaki_ecdh_get_local_pub_key(&b, bpub, &bp, handshake, bsig, &bs) == CHIAKI_ERR_SUCCESS);
    assert(ap == (p521 ? 133 : 65) && bp == ap && as == 32 && bs == 32);
    assert(chiaki_ecdh_derive_secret(&a, asecret, bpub, bp, handshake, bsig, bs) == CHIAKI_ERR_SUCCESS);
    assert(chiaki_ecdh_derive_secret(&b, bsecret, apub, ap, handshake, asig, as) == CHIAKI_ERR_SUCCESS);
    assert(!memcmp(asecret, bsecret, p521 ? 66 : 32));
    ChiakiGKCrypt ga, gb;
    ChiakiLog log;
    chiaki_log_init(&log, 0, NULL, NULL);
    const size_t secret_size = p521 ? 66 : 32;
    assert(chiaki_gkcrypt_init_secret(&ga, &log, 0, 2, handshake, asecret, secret_size) == CHIAKI_ERR_SUCCESS);
    assert(chiaki_gkcrypt_init_secret(&gb, &log, 0, 2, handshake, bsecret, secret_size) == CHIAKI_ERR_SUCCESS);
    uint8_t payload[48], original[48];
    memset(payload, 0x42, sizeof(payload));
    memcpy(original, payload, sizeof(payload));
    assert(chiaki_gkcrypt_encrypt(&ga, 16, payload, sizeof(payload)) == CHIAKI_ERR_SUCCESS);
    assert(memcmp(original, payload, sizeof(payload)));
    assert(chiaki_gkcrypt_decrypt(&gb, 16, payload, sizeof(payload)) == CHIAKI_ERR_SUCCESS);
    assert(!memcmp(original, payload, sizeof(payload)));
    chiaki_gkcrypt_fini(&ga);
    chiaki_gkcrypt_fini(&gb);
    chiaki_ecdh_fini(&a);
    chiaki_ecdh_fini(&b);
}

int main(void)
{
    key_exchange(false);
    key_exchange(true);
    uint8_t legacy[64] = {2}, v20[72] = {2};
    legacy[2] = 17; legacy[4] = 9; legacy[17] = 40;
    memcpy(v20 + 9, legacy + 1, sizeof(legacy)-1);
    ChiakiKeyState k1, k2;
    chiaki_key_state_init(&k1); chiaki_key_state_init(&k2);
    ChiakiTakionAVPacket a, b;
    assert(chiaki_takion_v12_av_packet_parse(&a, &k1, legacy, sizeof(legacy)) == CHIAKI_ERR_SUCCESS);
    assert(chiaki_takion_v20_av_packet_parse(&b, &k2, v20, sizeof(v20)) == CHIAKI_ERR_SUCCESS);
    assert(a.packet_index == 17 && a.frame_index == 9 && a.key_pos == 40);
    assert(a.packet_index == b.packet_index && a.frame_index == b.frame_index && a.key_pos == b.key_pos);
    assert(a.data_size == b.data_size && !memcmp(a.data, b.data, a.data_size));
    assert(chiaki_takion_v20_av_packet_parse(&b, &k2, v20, 8) == CHIAKI_ERR_BUF_TOO_SMALL);
    uint8_t audio[9 + 19 + 6] = {3};
    audio[9 + 5] = 1; // 2 units
    audio[9 + 6] = 0x20; audio[9 + 7] = 1; // mode 2, one FEC unit
    assert(chiaki_takion_v20_av_packet_parse(&b, &k2, audio, sizeof(audio)) == CHIAKI_ERR_SUCCESS);
    assert(b.data_size == 6 && b.units_in_frame_total == 2 && b.units_in_frame_fec == 0x311);
    assert(chiaki_takion_v20_av_packet_parse(&b, &k2, audio, sizeof(audio)-1) == CHIAKI_ERR_INVALID_DATA);
    audio[9 + 6] = 0x10;
    assert(chiaki_takion_v20_av_packet_parse(&b, &k2, audio, sizeof(audio)) == CHIAKI_ERR_INVALID_DATA);
    puts("Takion V12/V20 parser and both ECDH/GKCrypt secret sizes passed");
    return 0;
}
