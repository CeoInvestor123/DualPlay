// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_DUALPLAY_QOS_H
#define CHIAKI_DUALPLAY_QOS_H

#include <chiaki/common.h>
#include <chiaki/log.h>
#include <chiaki/sock.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// DUALPLAY: Controller input first on Wi-Fi. Marks control and input packets only.
CHIAKI_EXPORT void chiaki_dualplay_set_input_dscp(bool enabled);
CHIAKI_EXPORT bool chiaki_dualplay_input_dscp(void);
CHIAKI_EXPORT bool chiaki_dualplay_packet_is_control_or_input(const uint8_t *buf, size_t buf_size);
CHIAKI_EXPORT void chiaki_dualplay_mark_control_socket(chiaki_socket_t sock, ChiakiLog *log);
CHIAKI_EXPORT int chiaki_dualplay_send_marked(chiaki_socket_t sock, const uint8_t *buf, size_t buf_size, ChiakiLog *log);

#ifdef __cplusplus
}
#endif

#endif
