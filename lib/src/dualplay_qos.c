// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include <chiaki/dualplay_qos.h>

#include <errno.h>
#include <string.h>

#ifdef _WIN32
#include <winsock2.h>
#include <ws2tcpip.h>
#else
#include <sys/socket.h>
#include <netinet/in.h>
#include <netinet/ip.h>
#endif

// DSCP EF (46). TOS byte is DSCP << 2.
#define DUALPLAY_DSCP_EF 0xB8

static bool dualplay_input_dscp = false;
static bool dualplay_logged_accept = false;
static bool dualplay_logged_reject = false;

CHIAKI_EXPORT void chiaki_dualplay_set_input_dscp(bool enabled)
{
	dualplay_input_dscp = enabled;
	dualplay_logged_accept = false;
	dualplay_logged_reject = false;
}

CHIAKI_EXPORT bool chiaki_dualplay_input_dscp(void)
{
	return dualplay_input_dscp;
}

CHIAKI_EXPORT bool chiaki_dualplay_packet_is_control_or_input(const uint8_t *buf, size_t buf_size)
{
	if(!buf || buf_size < 1)
		return false;
	switch(buf[0] & 0x0f)
	{
		case 0: // control
		case 1: // feedback history, controller input
		case 4: // handshake
		case 5: // congestion
		case 6: // feedback state, controller input
			return true;
		default:
			return false;
	}
}

static void dualplay_log_mark(ChiakiLog *log, bool accepted, int observed)
{
	if(accepted && !dualplay_logged_accept)
	{
		dualplay_logged_accept = true;
		CHIAKI_LOGI(log, "Controller input first: OS accepted DSCP EF marking, read back TOS 0x%x. No latency gain is claimed.", observed);
	}
	else if(!accepted && !dualplay_logged_reject)
	{
		dualplay_logged_reject = true;
		CHIAKI_LOGW(log, "Controller input first: OS did not accept DSCP marking. Packets stay unmarked.");
	}
}

CHIAKI_EXPORT void chiaki_dualplay_mark_control_socket(chiaki_socket_t sock, ChiakiLog *log)
{
	if(!dualplay_input_dscp || CHIAKI_SOCKET_IS_INVALID(sock))
		return;
	const int tos = DUALPLAY_DSCP_EF;
	int rc = setsockopt(sock, IPPROTO_IP, IP_TOS, (const CHIAKI_SOCKET_BUF_TYPE)&tos, sizeof(tos));
#ifdef IPV6_TCLASS
	if(rc < 0)
		rc = setsockopt(sock, IPPROTO_IPV6, IPV6_TCLASS, (const CHIAKI_SOCKET_BUF_TYPE)&tos, sizeof(tos));
#endif
	int observed = -1;
	socklen_t len = sizeof(observed);
	if(rc == 0)
		getsockopt(sock, IPPROTO_IP, IP_TOS, (CHIAKI_SOCKET_BUF_TYPE)&observed, &len);
	dualplay_log_mark(log, rc == 0, observed);
}

CHIAKI_EXPORT int chiaki_dualplay_send_marked(chiaki_socket_t sock, const uint8_t *buf, size_t buf_size, ChiakiLog *log)
{
#ifdef _WIN32
	(void)log;
	return (int)send(sock, (const char *)buf, (int)buf_size, 0);
#else
	struct iovec iov;
	iov.iov_base = (void *)buf;
	iov.iov_len = buf_size;
	char control[CMSG_SPACE(sizeof(int))];
	memset(control, 0, sizeof(control));
	struct msghdr msg;
	memset(&msg, 0, sizeof(msg));
	msg.msg_iov = &iov;
	msg.msg_iovlen = 1;
	msg.msg_control = control;
	msg.msg_controllen = sizeof(control);
	struct cmsghdr *cmsg = CMSG_FIRSTHDR(&msg);
	if(!cmsg)
		return (int)send(sock, buf, buf_size, 0);
	cmsg->cmsg_level = IPPROTO_IP;
	cmsg->cmsg_type = IP_TOS;
	cmsg->cmsg_len = CMSG_LEN(sizeof(int));
	int tos = DUALPLAY_DSCP_EF;
	memcpy(CMSG_DATA(cmsg), &tos, sizeof(tos));
	int sent = (int)sendmsg(sock, &msg, 0);
	if(sent < 0)
	{
		dualplay_log_mark(log, false, -1);
		return (int)send(sock, buf, buf_size, 0);
	}
	dualplay_log_mark(log, true, tos);
	return sent;
#endif
}
