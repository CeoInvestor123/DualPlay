// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include "chiaki/feedback.h"
#include <chiaki/takion.h>
#include <chiaki/awayjitter.h>
#include <chiaki/beta49_recovery.h>
#include <chiaki/dualplay_qos.h>
#include <chiaki/takionack.h>
#include <chiaki/congestioncontrol.h>
#include <chiaki/reorderdeadline.h>
#include <chiaki/random.h>
#include <chiaki/gkcrypt.h>
#include <chiaki/time.h>

#include <fcntl.h>
#include <stdbool.h>
#include <stdio.h>
#include <errno.h>
#include <string.h>
#include <assert.h>
#ifdef __ANDROID__
#include <sys/resource.h>
#endif

#ifdef __APPLE__
#include <TargetConditionals.h>
#if TARGET_OS_OSX
#include <CoreServices/CoreServices.h>
#endif
#endif

#ifdef _WIN32
#include <ws2tcpip.h>
#elif defined(__SWITCH__)
#include <unistd.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <arpa/inet.h>
#else
#include <unistd.h>
#include <netinet/in.h>
#include <netinet/ip.h>
#include <sys/socket.h>
#endif


// VERY similar to SCTP, see RFC 4960

#define TAKION_A_RWND 0x19000
#define TAKION_OUTBOUND_STREAMS 0x64
#define TAKION_INBOUND_STREAMS 0x64

#define TAKION_REORDER_QUEUE_SIZE_EXP 4 // => 16 entries
#define TAKION_AV_VIDEO_REORDER_QUEUE_SIZE_EXP 7 // 128 packets, bounded by the adaptive reorder deadline
#define TAKION_AV_AUDIO_REORDER_QUEUE_SIZE_EXP 6 // 64 packets; audio is reordered with the same path deadline
#define TAKION_SEND_BUFFER_SIZE 16

#ifdef __ANDROID__
#include <sys/resource.h>
// DSCP EF (46) so Wi-Fi WMM can place Remote Play UDP in the voice/video queue.
#define TAKION_ANDROID_DSCP_EF 0xB8
#define TAKION_ANDROID_SOCKBUF 262144
static void takion_tune_android_socket(ChiakiTakion *takion)
{
	const int buf = TAKION_ANDROID_SOCKBUF;
	if(setsockopt(takion->sock, SOL_SOCKET, SO_RCVBUF, (const CHIAKI_SOCKET_BUF_TYPE)&buf, sizeof(buf)) < 0)
		CHIAKI_LOGW(takion->log, "Takion SO_RCVBUF tune failed: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
	if(setsockopt(takion->sock, SOL_SOCKET, SO_SNDBUF, (const CHIAKI_SOCKET_BUF_TYPE)&buf, sizeof(buf)) < 0)
		CHIAKI_LOGW(takion->log, "Takion SO_SNDBUF tune failed: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
	// DUALPLAY: do not mark the whole Takion socket. Video shares it, and video packets stay unmarked.
	const int tos = 0;
	setsockopt(takion->sock, IPPROTO_IP, IP_TOS, (const CHIAKI_SOCKET_BUF_TYPE)&tos, sizeof(tos));
	CHIAKI_LOGI(takion->log, "Takion socket buffers %d; video packets unmarked", buf);
}
#endif

#define TAKION_POSTPONE_PACKETS_SIZE 32

#define TAKION_MESSAGE_HEADER_SIZE 0x10

#define TAKION_PACKET_BASE_TYPE_MASK 0xf

#define TAKION_EXPECT_TIMEOUT_MS 5000

#define MAX_CONNECT_RESEND_TRIES 3
/**
 * Base type of Takion packets. Lower nibble of the first byte in datagrams.
 */
typedef enum takion_packet_type_t {
	TAKION_PACKET_TYPE_CONTROL = 0,
	TAKION_PACKET_TYPE_FEEDBACK_HISTORY = 1,
	TAKION_PACKET_TYPE_VIDEO = 2,
	TAKION_PACKET_TYPE_AUDIO = 3,
	TAKION_PACKET_TYPE_HANDSHAKE = 4,
	TAKION_PACKET_TYPE_CONGESTION = 5,
	TAKION_PACKET_TYPE_FEEDBACK_STATE = 6,
	TAKION_PACKET_TYPE_CLIENT_INFO = 8,
} TakionPacketType;

/**
 * @return The offset of the mac of size CHIAKI_GKCRYPT_GMAC_SIZE inside a packet of type or -1 if unknown.
 */
int takion_packet_type_mac_offset(TakionPacketType type)
{
	switch(type)
	{
		case TAKION_PACKET_TYPE_CONTROL:
			return 5;
		case TAKION_PACKET_TYPE_VIDEO:
		case TAKION_PACKET_TYPE_AUDIO:
			return 0xa;
		case TAKION_PACKET_TYPE_CONGESTION:
			return 7;
		default:
			return -1;
	}
}

/**
 * @return The offset of the 4-byte key_pos inside a packet of type or -1 if unknown.
 */
int takion_packet_type_key_pos_offset(TakionPacketType type)
{
	switch(type)
	{
		case TAKION_PACKET_TYPE_CONTROL:
			return 0x9;
		case TAKION_PACKET_TYPE_VIDEO:
		case TAKION_PACKET_TYPE_AUDIO:
			return 0xe;
		case TAKION_PACKET_TYPE_CONGESTION:
			return 0xb;
		default:
			return -1;
	}
}

typedef enum takion_chunk_type_t {
	TAKION_CHUNK_TYPE_DATA = 0,
	TAKION_CHUNK_TYPE_INIT = 1,
	TAKION_CHUNK_TYPE_INIT_ACK = 2,
	TAKION_CHUNK_TYPE_DATA_ACK = 3,
	TAKION_CHUNK_TYPE_COOKIE = 0xa,
	TAKION_CHUNK_TYPE_COOKIE_ACK = 0xb,
} TakionChunkType;

typedef struct takion_message_t
{
	uint32_t tag;
	//uint8_t zero[4];
	uint64_t key_pos;

	uint8_t chunk_type;
	uint8_t chunk_flags;
	uint16_t payload_size;
	uint8_t *payload;
} TakionMessage;

typedef struct takion_message_payload_init_t
{
	uint32_t tag;
	uint32_t a_rwnd;
	uint16_t outbound_streams;
	uint16_t inbound_streams;
	uint32_t initial_seq_num;
} TakionMessagePayloadInit;

#define TAKION_COOKIE_SIZE 0x20

typedef struct takion_message_payload_init_ack_t
{
	uint32_t tag;
	uint32_t a_rwnd;
	uint16_t outbound_streams;
	uint16_t inbound_streams;
	uint32_t initial_seq_num;
	uint8_t cookie[TAKION_COOKIE_SIZE];
} TakionMessagePayloadInitAck;

typedef struct
{
	uint8_t *packet_buf;
	size_t packet_size;
	uint8_t type_b;
	uint8_t *payload; // inside packet_buf
	size_t payload_size;
	uint16_t channel;
} TakionDataPacketEntry;

typedef struct
{
	uint8_t base_type;
	uint8_t *buf;
	size_t buf_size;
	ChiakiTakionAVPacket packet;
	uint64_t audio_enqueue_us; // sampled only; 0 for video/unsampled
} TakionAVPacketEntry;

typedef struct chiaki_takion_postponed_packet_t
{
	uint8_t *buf;
	size_t buf_size;
} ChiakiTakionPostponedPacket;

static void *takion_thread_func(void *user);
static void takion_handle_packet(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, uint64_t received_us);
static ChiakiErrorCode takion_handle_packet_mac(ChiakiTakion *takion, uint8_t base_type, uint8_t *buf, size_t buf_size, size_t ext);
static void takion_handle_packet_message(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, uint64_t received_us);
static void takion_handle_packet_message_data(ChiakiTakion *takion, uint8_t *packet_buf, size_t packet_buf_size, uint8_t type_b, uint8_t *payload, size_t payload_size);
static void takion_handle_packet_message_data_ack(ChiakiTakion *takion, uint8_t flags, uint8_t *buf, size_t buf_size, uint64_t received_us);
static ChiakiErrorCode takion_parse_message(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, TakionMessage *msg);
static void takion_write_message_header(uint8_t *buf, uint32_t tag, uint64_t key_pos, uint8_t chunk_type, uint8_t chunk_flags, size_t payload_data_size);
static ChiakiErrorCode takion_send_message_init(ChiakiTakion *takion, TakionMessagePayloadInit *payload);
static ChiakiErrorCode takion_send_message_cookie(ChiakiTakion *takion, uint8_t *cookie);
static ChiakiErrorCode takion_recv(ChiakiTakion *takion, uint8_t *buf, size_t *buf_size, uint64_t timeout_ms, uint64_t *received_us);
static ChiakiErrorCode takion_recv_message_init_ack(ChiakiTakion *takion, TakionMessagePayloadInitAck *payload);
static ChiakiErrorCode takion_recv_message_cookie_ack(ChiakiTakion *takion);
static void takion_handle_packet_av(ChiakiTakion *takion, uint8_t base_type, uint8_t *buf, size_t buf_size);
static ChiakiErrorCode takion_read_extra_sock_messages(ChiakiTakion *takion);

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_connect(ChiakiTakion *takion, ChiakiTakionConnectInfo *info, chiaki_socket_t *sock)
{
	ChiakiErrorCode ret = CHIAKI_ERR_SUCCESS;

	takion->log = info->log;
	takion->close_socket = info->close_socket;
	takion->version = info->protocol_version;
	takion->disable_audio_video = info->disable_audio_video;
	takion->ext_size = 0;
	takion->ext_counter = 0;
	takion->ext_clock_start_us = 0;
	takion->ext_rx_have_prev = false;
	takion->ext_rx_count = 0;
	takion->ext_rx_abs_sum_us = 0;
	takion->ext_rx_abs_max_us = 0;

	switch(takion->version)
	{
		case 7:
			takion->av_packet_parse = chiaki_takion_v7_av_packet_parse;
			break;
		case 9:
			takion->av_packet_parse = chiaki_takion_v9_av_packet_parse;
			break;
		case 12:
			takion->av_packet_parse = chiaki_takion_v12_av_packet_parse;
			break;
		default:
			CHIAKI_LOGE(takion->log, "Unknown Takion Protocol Version %u", (unsigned int)takion->version);
			return CHIAKI_ERR_INVALID_DATA;
	}

	takion->gkcrypt_local = NULL;
	ret = chiaki_mutex_init(&takion->gkcrypt_local_mutex, true);
	if(ret != CHIAKI_ERR_SUCCESS)
		return ret;
	takion->key_pos_local = 0;
	takion->gkcrypt_remote = NULL;
	takion->cb = info->cb;
	takion->cb_user = info->cb_user;
	takion->a_rwnd = TAKION_A_RWND;

	takion->tag_local = chiaki_random_32(); // 0x4823
	takion->seq_num_local = takion->tag_local;
	ret = chiaki_mutex_init(&takion->seq_num_local_mutex, false);
	if(ret != CHIAKI_ERR_SUCCESS)
		goto error_gkcrypt_local_mutex;
	takion->tag_remote = 0;
	__atomic_store_n(&takion->control_pending_since_us, 0, __ATOMIC_RELAXED);
    __atomic_store_n(&takion->control_packets_acked, 0, __ATOMIC_RELAXED);
    __atomic_store_n(&takion->control_rtt_us, 0, __ATOMIC_RELAXED);
	__atomic_store_n(&takion->control_rtt_at_us, 0, __ATOMIC_RELEASE);
	__atomic_store_n(&takion->control_rtt_samples, 0, __ATOMIC_RELAXED);
	__atomic_store_n(&takion->control_rtt_max_us, 0, __ATOMIC_RELAXED);
	takion->last_slow_rx_at_us = takion->last_slow_rx_duration_us = 0;
	__atomic_store_n(&takion->wifi_snapshot_packed, 0, __ATOMIC_RELAXED);
	__atomic_store_n(&takion->wifi_snapshot_at_us, 0, __ATOMIC_RELEASE);

	takion->enable_crypt = info->enable_crypt;
	takion->postponed_packets = NULL;
	takion->postponed_packets_size = 0;
	takion->postponed_packets_count = 0;
	takion->enable_dualsense = info->enable_dualsense;
	takion->path_rtt_us = info->path_rtt_us;
	takion->direct_low_rtt_audio = info->direct_low_rtt_audio;
	takion->away_path = info->away_path;
	__atomic_store_n(&takion->away_video_recovery, false, __ATOMIC_RELAXED);
	chiaki_takion_av_drop_log_init(&takion->av_drop_log, 0);
	takion->av_reorder_skips = 0;
	memset(takion->av_reorder_path_skips, 0, sizeof(takion->av_reorder_path_skips));
	memset(takion->av_reorder_path_log_at_us, 0, sizeof(takion->av_reorder_path_log_at_us));
	memset(takion->av_reorder_path_log_prev, 0, sizeof(takion->av_reorder_path_log_prev));
	takion->audio_reorder_pressure_until_us = 0;
	takion->audio_queue_initialized = false;
	takion->audio_queue_head_wait_start_us = 0;
	takion->audio_queue_head_wait_seq_num = 0;

	CHIAKI_LOGI(takion->log, "Takion connecting (version %u)", (unsigned int)info->protocol_version);
	bool mac_dontfrag = true;

	ChiakiErrorCode err = chiaki_stop_pipe_init(&takion->stop_pipe);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(takion->log, "Takion failed to create stop pipe");
		goto error_seq_num_local_mutex;
	}

	if(sock)
	{
		takion->sock = *sock;
		err = takion_read_extra_sock_messages(takion);
		if(err != CHIAKI_ERR_SUCCESS && err != CHIAKI_ERR_TIMEOUT)
		{
			CHIAKI_LOGE(takion->log, "Takion had problem reading extra messages from socket using PSN Connection with error: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
			goto error_sock;
		}
		#ifdef __ANDROID__
		takion_tune_android_socket(takion);
		int r = 0;
#else
		const int rcvbuf_val = takion->a_rwnd;
		int r = setsockopt(takion->sock, SOL_SOCKET, SO_RCVBUF, (const CHIAKI_SOCKET_BUF_TYPE)&rcvbuf_val, sizeof(rcvbuf_val));
		if(r < 0)
		{
			CHIAKI_LOGE(takion->log, "Takion failed to setsockopt SO_RCVBUF: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
			ret = CHIAKI_ERR_NETWORK;
			goto error_sock;
		}
#endif

#if defined(__APPLE__) && TARGET_OS_OSX
		SInt32 majorVersion;
		Gestalt(gestaltSystemVersionMajor, &majorVersion);
		if(majorVersion < 11)
		{
			mac_dontfrag = false;
		}
#endif
		if(info->ip_dontfrag)
		{
#if defined(_WIN32)
			const DWORD dontfragment_val = 1;
			r = setsockopt(takion->sock, IPPROTO_IP, IP_DONTFRAGMENT, (const CHIAKI_SOCKET_BUF_TYPE)&dontfragment_val, sizeof(dontfragment_val));
#elif defined(__FreeBSD__) || defined(__SWITCH__) || defined(__APPLE__)
			if(mac_dontfrag)
			{
				const int dontfrag_val = 1;
				r = setsockopt(takion->sock, IPPROTO_IP, IP_DONTFRAG, (const CHIAKI_SOCKET_BUF_TYPE)&dontfrag_val, sizeof(dontfrag_val));
			}
			else
				CHIAKI_LOGW(takion->log, "Don't fragment is not supported on this platform, MTU values may be incorrect.");
#elif defined(IP_PMTUDISC_DO)
			const int mtu_discover_val = IP_PMTUDISC_DO;
			r = setsockopt(takion->sock, IPPROTO_IP, IP_MTU_DISCOVER, (const CHIAKI_SOCKET_BUF_TYPE)&mtu_discover_val, sizeof(mtu_discover_val));
#else
			// macOS older than MacOS Big Sur (11) and OpenBSD
			CHIAKI_LOGW(takion->log, "Don't fragment is not supported on this platform, MTU values may be incorrect.");
#define NO_DONTFRAG
#endif

#ifndef NO_DONTFRAG
			if(r < 0 && mac_dontfrag)
			{
				CHIAKI_LOGE(takion->log, "Takion failed to setsockopt IP_MTU_DISCOVER: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
				ret = CHIAKI_ERR_NETWORK;
				goto error_sock;
			}
			CHIAKI_LOGI(takion->log, "Takion enabled Don't Fragment Bit");
#endif
		}
		else
		{
#if defined(_WIN32)
			const DWORD dontfragment_val = 0;
			r = setsockopt(takion->sock, IPPROTO_IP, IP_DONTFRAGMENT, (const CHIAKI_SOCKET_BUF_TYPE)&dontfragment_val, sizeof(dontfragment_val));
#elif defined(__FreeBSD__) || defined(__SWITCH__) || defined(__APPLE__)
			if(mac_dontfrag)
			{
				const int dontfrag_val = 0;
				r = setsockopt(takion->sock, IPPROTO_IP, IP_DONTFRAG, (const CHIAKI_SOCKET_BUF_TYPE)&dontfrag_val, sizeof(dontfrag_val));
			}
#elif defined(IP_PMTUDISC_DO)
			const int mtu_discover_val = IP_PMTUDISC_DONT;
			r = setsockopt(takion->sock, IPPROTO_IP, IP_MTU_DISCOVER, (const CHIAKI_SOCKET_BUF_TYPE)&mtu_discover_val, sizeof(mtu_discover_val));
#else
			// macOS older than MacOS Big Sur (11) and OpenBSD
#define NO_DONTFRAG
#endif

#ifndef NO_DONTFRAG
			if(r < 0 && mac_dontfrag)
			{
				CHIAKI_LOGE(takion->log, "Takion failed to unset setsockopt IP_MTU_DISCOVER: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
				ret = CHIAKI_ERR_NETWORK;
				goto error_sock;
			}
			CHIAKI_LOGI(takion->log, "Takion disabled Don't Fragment Bit");
#endif
		}
	}
	else
	{
		takion->sock = socket(info->sa->sa_family, SOCK_DGRAM, IPPROTO_UDP);
		if(CHIAKI_SOCKET_IS_INVALID(takion->sock))
		{
			CHIAKI_LOGE(takion->log, "Takion failed to create socket");
			ret = CHIAKI_ERR_NETWORK;
			goto error_pipe;
		}
		#ifdef __ANDROID__
		takion_tune_android_socket(takion);
		int r = 0;
#else
		const int rcvbuf_val = takion->a_rwnd;
		int r = setsockopt(takion->sock, SOL_SOCKET, SO_RCVBUF, (const CHIAKI_SOCKET_BUF_TYPE)&rcvbuf_val, sizeof(rcvbuf_val));
		if(r < 0)
		{
			CHIAKI_LOGE(takion->log, "Takion failed to setsockopt SO_RCVBUF: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
			ret = CHIAKI_ERR_NETWORK;
			goto error_sock;
		}
#endif
		if(info->ip_dontfrag)
		{
#if defined(__APPLE__) && TARGET_OS_OSX
			SInt32 majorVersion;
			Gestalt(gestaltSystemVersionMajor, &majorVersion);
			if(majorVersion < 11)
			{
				mac_dontfrag = false;
			}
#endif
#if defined(_WIN32)
			const DWORD dontfragment_val = 1;
			r = setsockopt(takion->sock, IPPROTO_IP, IP_DONTFRAGMENT, (const CHIAKI_SOCKET_BUF_TYPE)&dontfragment_val, sizeof(dontfragment_val));
#elif defined(__FreeBSD__) || defined(__SWITCH__) || defined(__APPLE__)
			const int dontfrag_val = 1;
			r = setsockopt(takion->sock, IPPROTO_IP, IP_DONTFRAG, (const CHIAKI_SOCKET_BUF_TYPE)&dontfrag_val, sizeof(dontfrag_val));
#elif defined(IP_PMTUDISC_DO)
			if(mac_dontfrag)
			{
				const int mtu_discover_val = IP_PMTUDISC_DO;
				r = setsockopt(takion->sock, IPPROTO_IP, IP_MTU_DISCOVER, (const CHIAKI_SOCKET_BUF_TYPE)&mtu_discover_val, sizeof(mtu_discover_val));
			}
			else
				CHIAKI_LOGW(takion->log, "Don't fragment is not supported on this platform, MTU values may be incorrect.");
#else
			// macOS older than MacOS Big Sur (11) and OpenBSD
			CHIAKI_LOGW(takion->log, "Don't fragment is not supported on this platform, MTU values may be incorrect.");
#define NO_DONTFRAG
#endif

#ifndef NO_DONTFRAG
			if(r < 0 && mac_dontfrag)
			{
				CHIAKI_LOGE(takion->log, "Takion failed to setsockopt IP_MTU_DISCOVER: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
				ret = CHIAKI_ERR_NETWORK;
				goto error_sock;
			}
			CHIAKI_LOGI(takion->log, "Takion enabled Don't Fragment Bit");
#endif
		}
		else
		{
#if defined(_WIN32)
			const DWORD dontfragment_val = 0;
			r = setsockopt(takion->sock, IPPROTO_IP, IP_DONTFRAGMENT, (const CHIAKI_SOCKET_BUF_TYPE)&dontfragment_val, sizeof(dontfragment_val));
#elif defined(__FreeBSD__) || defined(__SWITCH__) || defined(__APPLE__)
			if(mac_dontfrag)
			{
				const int dontfrag_val = 0;
				r = setsockopt(takion->sock, IPPROTO_IP, IP_DONTFRAG, (const CHIAKI_SOCKET_BUF_TYPE)&dontfrag_val, sizeof(dontfrag_val));
			}
#elif defined(IP_PMTUDISC_DO)
			const int mtu_discover_val = IP_PMTUDISC_DONT;
			r = setsockopt(takion->sock, IPPROTO_IP, IP_MTU_DISCOVER, (const CHIAKI_SOCKET_BUF_TYPE)&mtu_discover_val, sizeof(mtu_discover_val));
#else
			// macOS older than MacOS Big Sur (11) and OpenBSD
#define NO_DONTFRAG
#endif

#ifndef NO_DONTFRAG
			if(r < 0 && mac_dontfrag)
			{
				CHIAKI_LOGE(takion->log, "Takion failed to unset setsockopt IP_MTU_DISCOVER: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
				ret = CHIAKI_ERR_NETWORK;
				goto error_sock;
			}
			CHIAKI_LOGI(takion->log, "Takion disabled Don't Fragment Bit");
#endif
		}

		r = connect(takion->sock, info->sa, info->sa_len);
		if(r < 0)
		{
			CHIAKI_LOGE(takion->log, "Takion failed to connect: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
			ret = CHIAKI_ERR_NETWORK;
			goto error_sock;
		}
		if(r != CHIAKI_ERR_SUCCESS)
		{
			ret = err;
			goto error_sock;
		}
	}

	err = chiaki_thread_create(&takion->thread, takion_thread_func, takion);

	chiaki_thread_set_name(&takion->thread, "Chiaki Takion");

	return CHIAKI_ERR_SUCCESS;

error_sock:
	if(!CHIAKI_SOCKET_IS_INVALID(takion->sock))
	{
		CHIAKI_SOCKET_CLOSE(takion->sock);
		takion->sock = CHIAKI_INVALID_SOCKET;
	}
error_pipe:
	chiaki_stop_pipe_fini(&takion->stop_pipe);
error_seq_num_local_mutex:
	chiaki_mutex_fini(&takion->seq_num_local_mutex);
error_gkcrypt_local_mutex:
	chiaki_mutex_fini(&takion->gkcrypt_local_mutex);
	return ret;
}

CHIAKI_EXPORT void chiaki_takion_close(ChiakiTakion *takion)
{
	chiaki_stop_pipe_stop(&takion->stop_pipe);
	chiaki_thread_join(&takion->thread, NULL);
	chiaki_stop_pipe_fini(&takion->stop_pipe);
	chiaki_mutex_fini(&takion->seq_num_local_mutex);
	chiaki_mutex_fini(&takion->gkcrypt_local_mutex);
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_crypt_advance_key_pos(ChiakiTakion *takion, size_t data_size, uint64_t *key_pos)
{
	data_size += data_size % CHIAKI_GKCRYPT_BLOCK_SIZE;
	uint64_t lock_start_us = chiaki_time_now_monotonic_us();
	ChiakiErrorCode err = chiaki_mutex_lock(&takion->gkcrypt_local_mutex);
	uint64_t lock_wait_us = chiaki_time_now_monotonic_us() - lock_start_us;
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	if(takion->gkcrypt_local)
	{
		uint64_t cur = takion->key_pos_local;
		if(SIZE_MAX - cur < data_size)
		{
			chiaki_mutex_unlock(&takion->gkcrypt_local_mutex);
			return CHIAKI_ERR_OVERFLOW;
		}

		*key_pos = cur;
		takion->key_pos_local = cur + data_size;
	}
	else
		*key_pos = 0;

	chiaki_mutex_unlock(&takion->gkcrypt_local_mutex);
	if(lock_wait_us >= 4000u) CHIAKI_LOGI(takion->log, "Takion crypto key reservation: monotonic_us=%llu lock_wait_us=%llu (pre-send, not ACK RTT)", (unsigned long long)lock_start_us, (unsigned long long)lock_wait_us);
	return CHIAKI_ERR_SUCCESS;
}

static ChiakiErrorCode takion_send_raw_timed(ChiakiTakion *takion, const uint8_t *buf, size_t buf_size, uint64_t *sent_us)
{
	if(sent_us) *sent_us = chiaki_time_now_monotonic_us();
	int r;
	// DUALPLAY: mark only control and controller-input packets, and only when Wi-Fi marking is enabled.
	if(chiaki_dualplay_input_dscp() && chiaki_dualplay_packet_is_control_or_input(buf, buf_size))
		r = chiaki_dualplay_send_marked(takion->sock, buf, buf_size, takion->log);
	else
		r = send(takion->sock, buf, buf_size, 0);
	if(r < 0)
	{
		CHIAKI_LOGE(takion->log, "Takion failed to send raw: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
		return CHIAKI_ERR_NETWORK;
	}
	return CHIAKI_ERR_SUCCESS;
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_raw(ChiakiTakion *takion, const uint8_t *buf, size_t buf_size)
{
    return takion_send_raw_timed(takion, buf, buf_size, NULL);
}

static ChiakiErrorCode chiaki_takion_packet_read_key_pos(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, size_t ext, uint64_t *key_pos_out)
{
	if(buf_size < 1)
		return CHIAKI_ERR_BUF_TOO_SMALL;

	TakionPacketType base_type = buf[0] & TAKION_PACKET_BASE_TYPE_MASK;
	int key_pos_offset = takion_packet_type_key_pos_offset(base_type);
	if(key_pos_offset < 0)
		return CHIAKI_ERR_INVALID_DATA;
	key_pos_offset += (int)ext;

	if(buf_size < key_pos_offset + sizeof(uint32_t))
		return CHIAKI_ERR_BUF_TOO_SMALL;

	uint32_t key_pos_low = ntohl(*((chiaki_unaligned_uint32_t *)(buf + key_pos_offset)));
	*key_pos_out = chiaki_key_state_request_pos(&takion->key_state, key_pos_low, false);

	return CHIAKI_ERR_SUCCESS;
}

/**
 * iPlay5 / P5M: size of the v20 extended header for a packet of this base type.
 * Chunk-based packets (control, handshake, client info) never carry it, only the
 * AV, feedback, congestion and newer packet types do.
 */
static size_t takion_ext_for_type(ChiakiTakion *takion, uint8_t base_type)
{
	switch(base_type)
	{
		case TAKION_PACKET_TYPE_CONTROL:
		case TAKION_PACKET_TYPE_HANDSHAKE:
		case TAKION_PACKET_TYPE_CLIENT_INFO:
			return 0;
		default:
			return takion->ext_size;
	}
}

static ChiakiErrorCode takion_packet_mac_ext(ChiakiGKCrypt *crypt, uint8_t *buf, size_t buf_size, size_t ext, uint64_t key_pos, uint8_t *mac_out, uint8_t *mac_old_out);

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_packet_mac(ChiakiGKCrypt *crypt, uint8_t *buf, size_t buf_size, uint64_t key_pos, uint8_t *mac_out, uint8_t *mac_old_out)
{
	return takion_packet_mac_ext(crypt, buf, buf_size, 0, key_pos, mac_out, mac_old_out);
}

/*
 * Takion v20 extended header (ported from P5M).
 *
 * From v20 on, every non-chunk packet carries 8 bytes right after the type byte:
 * the sender's send time in microseconds (u32 BE, from a clock started when the
 * version was switched) and a running packet counter (u32 BE). Everything after
 * it, MAC and key_pos included, moves by 8. The header is filled just before the
 * MAC, which covers it.
 */
static void takion_ext_header_write(ChiakiTakion *takion, uint8_t *buf)
{
	// call with gkcrypt_local_mutex held
	uint32_t send_us = (uint32_t)(chiaki_time_now_monotonic_us() - takion->ext_clock_start_us);
	*((chiaki_unaligned_uint32_t *)(buf + 1)) = htonl(send_us);
	*((chiaki_unaligned_uint32_t *)(buf + 5)) = htonl(takion->ext_counter++);
}

// Takion thread only. One log line every ten seconds with the delay variation the console's send times show.
static void takion_ext_header_read(ChiakiTakion *takion, const uint8_t *buf, size_t buf_size)
{
	if(buf_size < 1 + CHIAKI_TAKION_EXT_HEADER_SIZE)
		return;
	uint64_t now_us = chiaki_time_now_monotonic_us();
	uint32_t remote_us = ntohl(*((chiaki_unaligned_uint32_t *)(buf + 1)));
	if(takion->ext_rx_have_prev)
	{
		int64_t local_delta = (int64_t)(now_us - takion->ext_rx_prev_local_us);
		int64_t remote_delta = (int32_t)(remote_us - takion->ext_rx_prev_remote_us);
		int64_t variation = local_delta - remote_delta;
		uint64_t abs_variation = (uint64_t)(variation < 0 ? -variation : variation);
		takion->ext_rx_abs_sum_us += abs_variation;
		if(abs_variation > takion->ext_rx_abs_max_us)
			takion->ext_rx_abs_max_us = abs_variation > UINT32_MAX ? UINT32_MAX : (uint32_t)abs_variation;
		takion->ext_rx_count++;
	}
	else
		takion->ext_rx_window_start_us = now_us;
	takion->ext_rx_have_prev = true;
	takion->ext_rx_prev_local_us = now_us;
	takion->ext_rx_prev_remote_us = remote_us;

	if(now_us - takion->ext_rx_window_start_us >= 10000000 && takion->ext_rx_count > 0)
	{
		CHIAKI_LOGI(takion->log, "[takion-v20] 10s: %llu packets, one-way delay variation avg %llu us, max %u us",
				(unsigned long long)takion->ext_rx_count,
				(unsigned long long)(takion->ext_rx_abs_sum_us / takion->ext_rx_count),
				takion->ext_rx_abs_max_us);
		takion->ext_rx_window_start_us = now_us;
		takion->ext_rx_count = 0;
		takion->ext_rx_abs_sum_us = 0;
		takion->ext_rx_abs_max_us = 0;
	}
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_set_version(ChiakiTakion *takion, uint8_t version)
{
	ChiakiTakionAVPacketParse parse;
	switch(version)
	{
		case 12:
			parse = chiaki_takion_v12_av_packet_parse;
			break;
		case 20:
			parse = chiaki_takion_v20_av_packet_parse;
			break;
		default:
			CHIAKI_LOGE(takion->log, "Takion can't switch to protocol version %u", (unsigned int)version);
			return CHIAKI_ERR_INVALID_DATA;
	}
	ChiakiErrorCode err = chiaki_mutex_lock(&takion->gkcrypt_local_mutex);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;
	takion->av_packet_parse = parse;
	takion->ext_clock_start_us = chiaki_time_now_monotonic_us();
	takion->ext_counter = 0;
	takion->ext_rx_have_prev = false;
	takion->version = version;
	takion->ext_size = version >= 20 ? CHIAKI_TAKION_EXT_HEADER_SIZE : 0;
	chiaki_mutex_unlock(&takion->gkcrypt_local_mutex);
	CHIAKI_LOGI(takion->log, "Takion switched to protocol version %u%s", (unsigned int)version,
			takion->ext_size ? " with extended header" : "");
	return CHIAKI_ERR_SUCCESS;
}

static ChiakiErrorCode takion_packet_mac_ext(ChiakiGKCrypt *crypt, uint8_t *buf, size_t buf_size, size_t ext, uint64_t key_pos, uint8_t *mac_out, uint8_t *mac_old_out)
{
	if(buf_size < 1)
		return CHIAKI_ERR_BUF_TOO_SMALL;

	TakionPacketType base_type = buf[0] & TAKION_PACKET_BASE_TYPE_MASK;
	int mac_offset = takion_packet_type_mac_offset(base_type);
	int key_pos_offset = takion_packet_type_key_pos_offset(base_type);
	if(mac_offset < 0 || key_pos_offset < 0)
		return CHIAKI_ERR_INVALID_DATA;
	mac_offset += (int)ext;
	key_pos_offset += (int)ext;

	if(buf_size < mac_offset + CHIAKI_GKCRYPT_GMAC_SIZE || buf_size < key_pos_offset + sizeof(uint32_t))
		return CHIAKI_ERR_BUF_TOO_SMALL;

	if(mac_old_out)
		memcpy(mac_old_out, buf + mac_offset, CHIAKI_GKCRYPT_GMAC_SIZE);

	memset(buf + mac_offset, 0, CHIAKI_GKCRYPT_GMAC_SIZE);

	if(crypt)
	{
		uint8_t key_pos_tmp[sizeof(uint32_t)];
		if(base_type == TAKION_PACKET_TYPE_CONTROL || base_type == TAKION_PACKET_TYPE_CONGESTION)
		{
			memcpy(key_pos_tmp, buf + key_pos_offset, sizeof(uint32_t));
			memset(buf + key_pos_offset, 0, sizeof(uint32_t));
		}
		ChiakiErrorCode err = chiaki_gkcrypt_gmac(crypt, key_pos, buf, buf_size, buf + mac_offset);
		if(err != CHIAKI_ERR_SUCCESS)
			return err;
		if(base_type == TAKION_PACKET_TYPE_CONTROL || base_type == TAKION_PACKET_TYPE_CONGESTION)
			memcpy(buf + key_pos_offset, key_pos_tmp, sizeof(uint32_t));
	}

	if(mac_out)
		memcpy(mac_out, buf + mac_offset, CHIAKI_GKCRYPT_GMAC_SIZE);

	return CHIAKI_ERR_SUCCESS;
}

static ChiakiErrorCode takion_send_ext(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, size_t ext, uint64_t key_pos, uint64_t *sent_us, uint64_t *mac_lock_wait_us);

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, uint64_t key_pos)
{
	return takion_send_ext(takion, buf, buf_size, 0, key_pos, NULL, NULL);
}

/**
 * Like chiaki_takion_send, for a packet built with ext bytes reserved after the type byte.
 * ext is the caller's snapshot of takion->ext_size, so a version switch can't change the layout mid-packet.
 */
static ChiakiErrorCode takion_send_ext(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, size_t ext, uint64_t key_pos, uint64_t *sent_us, uint64_t *mac_lock_wait_us)
{
	uint64_t lock_start_us = mac_lock_wait_us ? chiaki_time_now_monotonic_us() : 0;
	ChiakiErrorCode err = chiaki_mutex_lock(&takion->gkcrypt_local_mutex);
	if(mac_lock_wait_us) *mac_lock_wait_us = chiaki_time_now_monotonic_us() - lock_start_us;
	if(err != CHIAKI_ERR_SUCCESS)
		return err;
	uint8_t mac[CHIAKI_GKCRYPT_GMAC_SIZE];
	if(ext)
		takion_ext_header_write(takion, buf);
	err = takion_packet_mac_ext(takion->gkcrypt_local, buf, buf_size, ext, key_pos, mac, NULL);
	chiaki_mutex_unlock(&takion->gkcrypt_local_mutex);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	//CHIAKI_LOGD(takion->log, "Takion sending:");
	//chiaki_log_hexdump(takion->log, CHIAKI_LOG_DEBUG, buf, buf_size);

	return takion_send_raw_timed(takion, buf, buf_size, sent_us);
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_message_data(ChiakiTakion *takion, uint8_t chunk_flags, uint16_t channel, uint8_t *buf, size_t buf_size, ChiakiSeqNum32 *seq_num)
{
	// TODO: can we make this more memory-efficient?
	// TODO: split packet if necessary?

	uint64_t key_pos;
	ChiakiErrorCode err = chiaki_takion_crypt_advance_key_pos(takion, buf_size, &key_pos);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	size_t packet_size = 1 + TAKION_MESSAGE_HEADER_SIZE + 9 + buf_size;
	uint8_t *packet_buf = malloc(packet_size);
	if(!packet_buf)
		return CHIAKI_ERR_MEMORY;
	packet_buf[0] = TAKION_PACKET_TYPE_CONTROL;

	takion_write_message_header(packet_buf + 1, takion->tag_remote, key_pos, TAKION_CHUNK_TYPE_DATA, chunk_flags, 9 + buf_size);

	uint8_t *msg_payload = packet_buf + 1 + TAKION_MESSAGE_HEADER_SIZE;

	err = chiaki_mutex_lock(&takion->seq_num_local_mutex);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		free(packet_buf);
		return err;
	}
	ChiakiSeqNum32 seq_num_val = takion->seq_num_local++;
	// Keep ACK handling behind initial send-buffer registration.

	*((chiaki_unaligned_uint32_t *)(msg_payload + 0)) = htonl(seq_num_val);
	*((chiaki_unaligned_uint16_t *)(msg_payload + 4)) = htons(channel);
	*((chiaki_unaligned_uint16_t *)(msg_payload + 6)) = 0;
	*(msg_payload + 8) = 0;
	memcpy(msg_payload + 9, buf, buf_size);

	uint64_t sent_us = 0, mac_lock_wait_us = 0;
	err = takion_send_ext(takion, packet_buf, packet_size, 0, key_pos, &sent_us, &mac_lock_wait_us); // will alter packet_buf with gmac
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(takion->log, "Takion failed to send data packet: %s", chiaki_error_string(err));
		free(packet_buf);
		chiaki_mutex_unlock(&takion->seq_num_local_mutex);
		return err;
	}

	chiaki_takion_send_buffer_push_diagnostic(&takion->send_buffer, seq_num_val, packet_buf, packet_size, sent_us, mac_lock_wait_us);
	chiaki_mutex_unlock(&takion->seq_num_local_mutex);

	if(seq_num)
		*seq_num = seq_num_val;

	return err;
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_message_data_cont(ChiakiTakion *takion, uint8_t chunk_flags, uint16_t channel, uint8_t *buf, size_t buf_size, ChiakiSeqNum32 *seq_num)
{
	// TODO: can we make this more memory-efficient?
	// TODO: split packet if necessary?

	uint64_t key_pos;
	ChiakiErrorCode err = chiaki_takion_crypt_advance_key_pos(takion, buf_size, &key_pos);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	size_t packet_size = 1 + TAKION_MESSAGE_HEADER_SIZE + 8 + buf_size;
	uint8_t *packet_buf = malloc(packet_size);
	if(!packet_buf)
		return CHIAKI_ERR_MEMORY;
	packet_buf[0] = TAKION_PACKET_TYPE_CONTROL;

	takion_write_message_header(packet_buf + 1, takion->tag_remote, key_pos, TAKION_CHUNK_TYPE_DATA, chunk_flags, 8 + buf_size);

	uint8_t *msg_payload = packet_buf + 1 + TAKION_MESSAGE_HEADER_SIZE;

	err = chiaki_mutex_lock(&takion->seq_num_local_mutex);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		free(packet_buf);
		return err;
	}
	ChiakiSeqNum32 seq_num_val = takion->seq_num_local++;
	// Keep ACK handling behind initial send-buffer registration.

	*((chiaki_unaligned_uint32_t *)(msg_payload + 0)) = htonl(seq_num_val);
	*((chiaki_unaligned_uint16_t *)(msg_payload + 4)) = htons(channel);
	*((chiaki_unaligned_uint16_t *)(msg_payload + 6)) = 0;
	memcpy(msg_payload + 8, buf, buf_size);

	uint64_t sent_us = 0, mac_lock_wait_us = 0;
	err = takion_send_ext(takion, packet_buf, packet_size, 0, key_pos, &sent_us, &mac_lock_wait_us); // will alter packet_buf with gmac
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(takion->log, "Takion failed to send data packet: %s", chiaki_error_string(err));
		free(packet_buf);
		chiaki_mutex_unlock(&takion->seq_num_local_mutex);
		return err;
	}

	chiaki_takion_send_buffer_push_diagnostic(&takion->send_buffer, seq_num_val, packet_buf, packet_size, sent_us, mac_lock_wait_us);
	chiaki_mutex_unlock(&takion->seq_num_local_mutex);

	if(seq_num)
		*seq_num = seq_num_val;

	return err;
}

static ChiakiErrorCode chiaki_takion_send_message_data_ack(ChiakiTakion *takion, uint32_t seq_num)
{
	uint8_t buf[1 + TAKION_MESSAGE_HEADER_SIZE + 0xc];
	buf[0] = TAKION_PACKET_TYPE_CONTROL;

	uint64_t key_pos;
	ChiakiErrorCode err = chiaki_takion_crypt_advance_key_pos(takion, sizeof(buf), &key_pos);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	takion_write_message_header(buf + 1, takion->tag_remote, key_pos, TAKION_CHUNK_TYPE_DATA_ACK, 0, 0xc);

	uint8_t *data_ack = buf + 1 + TAKION_MESSAGE_HEADER_SIZE;
	*((chiaki_unaligned_uint32_t *)(data_ack + 0)) = htonl(seq_num);
	*((chiaki_unaligned_uint32_t *)(data_ack + 4)) = htonl(takion->a_rwnd);
	*((chiaki_unaligned_uint16_t *)(data_ack + 8)) = 0;
	*((chiaki_unaligned_uint16_t *)(data_ack + 0xa)) = 0;

	return chiaki_takion_send(takion, buf, sizeof(buf), key_pos);
}

CHIAKI_EXPORT void chiaki_takion_format_congestion(uint8_t *buf, ChiakiTakionCongestionPacket *packet, uint64_t key_pos)
{
	buf[0] = TAKION_PACKET_TYPE_CONGESTION;
	*((chiaki_unaligned_uint16_t *)(buf + 1)) = htons(packet->word_0);
	*((chiaki_unaligned_uint16_t *)(buf + 3)) = htons(packet->received);
	*((chiaki_unaligned_uint16_t *)(buf + 5)) = htons(packet->lost);
	*((chiaki_unaligned_uint32_t *)(buf + 7)) = 0;
	*((chiaki_unaligned_uint32_t *)(buf + 0xb)) = htonl((uint32_t)key_pos);
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_congestion(ChiakiTakion *takion, ChiakiTakionCongestionPacket *packet)
{
	uint64_t key_pos;
	ChiakiErrorCode err = chiaki_takion_crypt_advance_key_pos(takion, CHIAKI_TAKION_CONGESTION_PACKET_SIZE, &key_pos);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	uint8_t buf[CHIAKI_TAKION_EXT_HEADER_SIZE + CHIAKI_TAKION_CONGESTION_PACKET_SIZE];
	size_t ext = takion->ext_size;
	if(ext)
	{
		// v20: same fields, 8 bytes later
		uint8_t plain[CHIAKI_TAKION_CONGESTION_PACKET_SIZE];
		chiaki_takion_format_congestion(plain, packet, key_pos);
		buf[0] = plain[0];
		memcpy(buf + 1 + ext, plain + 1, sizeof(plain) - 1);
	}
	else
		chiaki_takion_format_congestion(buf, packet, key_pos);
	return takion_send_ext(takion, buf, CHIAKI_TAKION_CONGESTION_PACKET_SIZE + ext, ext, key_pos, NULL, NULL);
}

/**
 * buf: type, ext bytes (v20), seq (2), count, key_pos (4), gmac (4), payload.
 */
static ChiakiErrorCode takion_send_feedback_packet(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, size_t ext)
{
	assert(buf_size >= 0xc + ext);

	size_t payload_size = buf_size - 0xc - ext;

	ChiakiErrorCode err = chiaki_mutex_lock(&takion->gkcrypt_local_mutex);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	uint64_t key_pos;
	err = chiaki_takion_crypt_advance_key_pos(takion, payload_size + CHIAKI_GKCRYPT_BLOCK_SIZE, &key_pos);
	if(err != CHIAKI_ERR_SUCCESS)
		goto beach;

	err = chiaki_gkcrypt_encrypt(takion->gkcrypt_local, key_pos + CHIAKI_GKCRYPT_BLOCK_SIZE, buf + 0xc + ext, payload_size);
	if(err != CHIAKI_ERR_SUCCESS)
		goto beach;

	*((chiaki_unaligned_uint32_t *)(buf + 4 + ext)) = htonl((uint32_t)key_pos);
	if(ext)
		takion_ext_header_write(takion, buf);

	err = chiaki_gkcrypt_gmac(takion->gkcrypt_local, key_pos, buf, buf_size, buf + 8 + ext);
	if(err != CHIAKI_ERR_SUCCESS)
		goto beach;

	err = chiaki_takion_send_raw(takion, buf, buf_size);

beach:
	chiaki_mutex_unlock(&takion->gkcrypt_local_mutex);
	return err;
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_feedback_state(ChiakiTakion *takion, ChiakiSeqNum16 seq_num, ChiakiFeedbackState *feedback_state)
{
	uint8_t buf[0xc + CHIAKI_TAKION_EXT_HEADER_SIZE + CHIAKI_FEEDBACK_STATE_BUF_SIZE_MAX];
	size_t ext = takion->ext_size;
	buf[0] = TAKION_PACKET_TYPE_FEEDBACK_STATE;
	memset(buf + 1, 0, ext);
	*((chiaki_unaligned_uint16_t *)(buf + 1 + ext)) = htons(seq_num);
	buf[3 + ext] = 0; // one state
	*((chiaki_unaligned_uint32_t *)(buf + 4 + ext)) = 0; // key pos
	*((chiaki_unaligned_uint32_t *)(buf + 8 + ext)) = 0; // gmac
	size_t buf_sz;
	if(takion->version <= 9)
	{
		buf_sz = 0xc + ext + CHIAKI_FEEDBACK_STATE_BUF_SIZE_V9;
		chiaki_feedback_state_format_v9(buf + 0xc + ext, feedback_state);
	}
	else
	{
		buf_sz = 0xc + ext + CHIAKI_FEEDBACK_STATE_BUF_SIZE_V12;
		chiaki_feedback_state_format_v12(buf + 0xc + ext, feedback_state);
	}
	return takion_send_feedback_packet(takion, buf, buf_sz, ext);
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_mic_packet(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, bool ps5)
{
	uint8_t ps5_packet = 0;
	if(ps5)
		ps5_packet = 1;
	if(!buf || buf_size < 19u + ps5_packet) return CHIAKI_ERR_INVALID_DATA;
	size_t payload_size = buf_size - 19 - ps5_packet;

	// The audio sender builds the v12 layout; v20 needs the extended header after the type byte.
	size_t ext = takion->ext_size;
	uint8_t *ext_buf = NULL;
	if(ext)
	{
		ext_buf = malloc(buf_size + ext);
		if(!ext_buf)
			return CHIAKI_ERR_MEMORY;
		ext_buf[0] = buf[0];
		memset(ext_buf + 1, 0, ext);
		memcpy(ext_buf + 1 + ext, buf + 1, buf_size - 1);
		buf = ext_buf;
		buf_size += ext;
	}

	ChiakiErrorCode err = chiaki_mutex_lock(&takion->gkcrypt_local_mutex);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		free(ext_buf);
		return err;
	}
	uint64_t key_pos;
	err = chiaki_takion_crypt_advance_key_pos(takion, payload_size + CHIAKI_GKCRYPT_BLOCK_SIZE, &key_pos);
	if(err != CHIAKI_ERR_SUCCESS)
		goto beach;

	err = chiaki_gkcrypt_encrypt(takion->gkcrypt_local, key_pos + CHIAKI_GKCRYPT_BLOCK_SIZE, buf + 19 + ext + ps5_packet, payload_size);
	if(err != CHIAKI_ERR_SUCCESS)
		goto beach;

	*((chiaki_unaligned_uint32_t *)(buf + 14 + ext)) = htonl((uint32_t)key_pos);
	if(ext)
		takion_ext_header_write(takion, buf);

	err = chiaki_gkcrypt_gmac(takion->gkcrypt_local, key_pos, buf, buf_size, buf + 10 + ext);

	if(err != CHIAKI_ERR_SUCCESS)
		goto beach;

	err = chiaki_takion_send_raw(takion, buf, buf_size);
beach:
	chiaki_mutex_unlock(&takion->gkcrypt_local_mutex);
	free(ext_buf);
	return err;
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_send_feedback_history(ChiakiTakion *takion, ChiakiSeqNum16 seq_num, uint8_t *payload, size_t payload_size)
{
	size_t ext = takion->ext_size;
	size_t buf_size = 0xc + ext + payload_size;
	uint8_t *buf = malloc(buf_size);
	if(!buf)
		return CHIAKI_ERR_MEMORY;
	buf[0] = TAKION_PACKET_TYPE_FEEDBACK_HISTORY;
	memset(buf + 1, 0, ext);
	*((chiaki_unaligned_uint16_t *)(buf + 1 + ext)) = htons(seq_num);
	buf[3 + ext] = 0; // TODO
	*((chiaki_unaligned_uint32_t *)(buf + 4 + ext)) = 0; // key pos
	*((chiaki_unaligned_uint32_t *)(buf + 8 + ext)) = 0; // gmac
	memcpy(buf + 0xc + ext, payload, payload_size);
	ChiakiErrorCode err = takion_send_feedback_packet(takion, buf, buf_size, ext);
	free(buf);
	return err;
}

static ChiakiErrorCode takion_handshake(ChiakiTakion *takion, uint32_t *seq_num_remote_initial)
{
	ChiakiErrorCode err;

	// INIT ->

	TakionMessagePayloadInit init_payload;
	init_payload.tag = takion->tag_local;
	init_payload.a_rwnd = TAKION_A_RWND;
	init_payload.outbound_streams = TAKION_OUTBOUND_STREAMS;
	init_payload.inbound_streams = TAKION_INBOUND_STREAMS;
	init_payload.initial_seq_num = takion->seq_num_local;
	int tries = 0;
	TakionMessagePayloadInitAck init_ack_payload;
	for(; tries < MAX_CONNECT_RESEND_TRIES; tries++)
	{
		if(tries > 0)
			CHIAKI_LOGW(takion->log, "Takion hasn't received init ack yet, retrying init [attempt %d] ...", tries + 1);
		memset(&init_ack_payload, 0, sizeof(TakionMessagePayloadInitAck));
		err = takion_send_message_init(takion, &init_payload);
		if(err != CHIAKI_ERR_SUCCESS)
		{
			CHIAKI_LOGE(takion->log, "Takion failed to send init");
			return err;
		}

		CHIAKI_LOGI(takion->log, "Takion sent init");

		// INIT_ACK <-
		err = takion_recv_message_init_ack(takion, &init_ack_payload);
		if(err == CHIAKI_ERR_SUCCESS)
			break;
	}
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(takion->log, "Takion failed to receive init ack");
		return err;
	}

	if(init_ack_payload.tag == 0)
	{
		CHIAKI_LOGE(takion->log, "Takion remote tag in init ack is 0");
		return CHIAKI_ERR_INVALID_RESPONSE;
	}

	CHIAKI_LOGI(takion->log, "Takion received init ack with remote tag %#x, outbound streams: %#x, inbound streams: %#x",
		init_ack_payload.tag, init_ack_payload.outbound_streams, init_ack_payload.inbound_streams);

	takion->tag_remote = init_ack_payload.tag;
	*seq_num_remote_initial = takion->tag_remote; //init_ack_payload.initial_seq_num;

	if(init_ack_payload.outbound_streams == 0 || init_ack_payload.inbound_streams == 0 || init_ack_payload.outbound_streams > TAKION_INBOUND_STREAMS || init_ack_payload.inbound_streams < TAKION_OUTBOUND_STREAMS)
	{
		CHIAKI_LOGE(takion->log, "Takion min/max check failed");
		return CHIAKI_ERR_INVALID_RESPONSE;
	}

	// COOKIE ->
	tries = 0;
	for(; tries < MAX_CONNECT_RESEND_TRIES; tries++)
	{
		if(tries > 0)
			CHIAKI_LOGW(takion->log, "Takion hasn't received cookie ack yet, resending cookie [attempt %d] ...", tries + 1);
		err = takion_send_message_cookie(takion, init_ack_payload.cookie);
		if(err != CHIAKI_ERR_SUCCESS)
		{
			CHIAKI_LOGE(takion->log, "Takion failed to send cookie");
			return err;
		}

		CHIAKI_LOGI(takion->log, "Takion sent cookie");


		// COOKIE_ACK <-

		err = takion_recv_message_cookie_ack(takion);
		if(err == CHIAKI_ERR_SUCCESS)
			break;
	}
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(takion->log, "Takion failed to receive cookie ack");
		return err;
	}

	CHIAKI_LOGI(takion->log, "Takion received cookie ack");


	// done!

	CHIAKI_LOGI(takion->log, "Takion connected");

	return CHIAKI_ERR_SUCCESS;
}

static void takion_data_drop(uint64_t seq_num, void *elem_user, void *cb_user)
{
	ChiakiTakion *takion = cb_user;
	CHIAKI_LOGE(takion->log, "Takion dropping data with seq num %#llx", (unsigned long long)seq_num);
	TakionDataPacketEntry *entry = elem_user;
	free(entry->packet_buf);
	free(entry);
}

static void takion_av_drop(uint64_t seq_num, void *elem_user, void *cb_user)
{
	ChiakiTakion *takion = cb_user;
	(void)seq_num;
	chiaki_takion_av_drop_log_record(&takion->av_drop_log);
	TakionAVPacketEntry *entry = elem_user;
	free(entry->buf);
	free(entry);
}

// Only report aggregated queue discards outside the per-packet drop callback.
static void takion_av_drop_reasons(ChiakiTakion *takion, const char *type, const ChiakiReorderQueue *q)
{
    CHIAKI_LOGD(takion->log, "Takion %s discard reasons cumulative: duplicate=%llu late=%llu capacity=%llu ambiguous=%llu explicit=%llu cleanup=%llu",
        type, (unsigned long long)q->drop_duplicate, (unsigned long long)q->drop_late, (unsigned long long)q->drop_capacity,
        (unsigned long long)q->drop_ambiguous, (unsigned long long)q->drop_explicit, (unsigned long long)q->drop_cleanup);
}

static bool takion_av_drop_log_report(ChiakiTakion *takion, uint64_t now_us, bool final)
{
    bool traced = false;
    ChiakiTakionAudioSequenceTrace *sequence = &takion->audio_sequence_trace;
    if(sequence->audio_packets && (final || now_us - takion->audio_sequence_trace_at_us >= 5000000u)) {
        CHIAKI_LOGD(takion->log, "Local audio frame ordering: cumulative datagrams=%llu haptics=%llu audio index gap slots=%llu previously observed haptics matches=%llu nonforward audio=%llu (diagnostic, not wire loss)",
            (unsigned long long)sequence->audio_packets, (unsigned long long)sequence->haptic_packets,
            (unsigned long long)sequence->audio_gap_slots, (unsigned long long)sequence->haptic_gap_matches,
            (unsigned long long)sequence->nonforward_audio);
        takion->audio_sequence_trace_at_us = now_us;
        traced = true;
    }
    if(takion->audio_reorder_trace_count && (final || now_us - takion->audio_reorder_trace_at_us >= 5000000u)) {
        CHIAKI_LOGD(takion->log, "Audio AV reorder residence: %llu sampled packets avg %.2f ms max %.2f ms (queue entry to dispatch)",
            (unsigned long long)takion->audio_reorder_trace_count,
            takion->audio_reorder_trace_sum_us / (1000.0 * takion->audio_reorder_trace_count),
            takion->audio_reorder_trace_max_us / 1000.0);
        takion->audio_reorder_trace_at_us = now_us;
        takion->audio_reorder_trace_count = takion->audio_reorder_trace_sum_us = takion->audio_reorder_trace_max_us = 0;
        traced = true;
    }
    uint64_t delta, total;
    if(!chiaki_takion_av_drop_log_take(&takion->av_drop_log, now_us, final, &delta, &total))
        return traced;
    CHIAKI_LOGD(takion->log, "Takion AV queue drops: %llu since last summary, cumulative %llu%s (queue discards, not wire loss)",
        (unsigned long long)delta, (unsigned long long)total,
        final ? " [final, includes shutdown cleanup]" : "");
    if(takion->audio_queue_initialized) takion_av_drop_reasons(takion, "audio", &takion->audio_queue);
    if(takion->video_queue_initialized) takion_av_drop_reasons(takion, "video", &takion->video_queue);

    return true;
}

// Use the same deadline for dispatch and socket wakeup. This avoids a busy
// receive loop when away recovery extends the actual deadline.
static uint32_t takion_av_reorder_budget(ChiakiTakion *takion, uint64_t queued, bool audio, uint64_t now_us)
{
    if(takion->away_path) {
        const uint64_t at = __atomic_load_n(&takion->control_rtt_at_us, __ATOMIC_ACQUIRE);
        const uint64_t live = at && now_us >= at && now_us - at < 3000000u
            ? __atomic_load_n(&takion->control_rtt_us, __ATOMIC_RELAXED) : 0;
        const uint64_t jitter = live > takion->path_rtt_us ? live - takion->path_rtt_us : 0;
        return chiaki_away_reorder_budget_us(jitter, takion->video_reorder_timeout_us, audio,
            __atomic_load_n(&takion->away_video_recovery, __ATOMIC_RELAXED));
    }
    uint32_t budget_us = chiaki_video_reorder_budget_for_path(takion->video_reorder_timeout_us, queued, takion->path_rtt_us);
	// Later packets already queued behind this gap may be the FEC units for the
	// same frame. On a WAN path, wait out the path maximum before discarding them.
	if(takion->path_rtt_us >= CHIAKI_VIDEO_REORDER_WAN_RTT_US && queued > 0
		&& budget_us < CHIAKI_VIDEO_REORDER_WAN_MAX_US)
		budget_us = CHIAKI_VIDEO_REORDER_WAN_MAX_US;
	if(chiaki_beta49_recovery_enabled() && takion->path_rtt_us >= CHIAKI_VIDEO_REORDER_WAN_RTT_US)
	{
		uint64_t rtt = __atomic_load_n(&takion->control_rtt_us, __ATOMIC_RELAXED);
		uint64_t jitter = rtt > takion->path_rtt_us ? rtt - takion->path_rtt_us : 0;
		bool loss_or_jitter = takion->av_reorder_skips > 0 || jitter >= 4000;
		bool severe = jitter >= 12000 || takion->av_reorder_skips >= 8;
		uint32_t frames = chiaki_away_jitter_frames(true, loss_or_jitter, severe);
		uint32_t away_wait = chiaki_away_jitter_wait_us(frames, 60);
		if(away_wait && budget_us < away_wait)
			budget_us = away_wait;
	}
    if(audio && takion->version >= 20 && takion->direct_low_rtt_audio)
    {
        uint64_t at = __atomic_load_n(&takion->control_rtt_at_us, __ATOMIC_ACQUIRE);
        uint64_t ack = at && now_us >= at && now_us - at < 3000000u
            ? __atomic_load_n(&takion->control_rtt_us, __ATOMIC_RELAXED) : 0;
        budget_us = chiaki_audio_reorder_budget_v20_pressure(budget_us, takion->path_rtt_us, ack, now_us, takion->audio_reorder_pressure_until_us);
    }
    return budget_us;
}

/**
 * Pull and dispatch all in-order entries from the given AV queue.
 * If the head packet is missing, wait for the bounded adaptive deadline before
 * skipping it, then retry. This handles WiFi jitter without stalling on lost packets.
 */
static void takion_av_queue_flush_with_timeout(ChiakiTakion *takion, ChiakiReorderQueue *queue,
		int64_t *head_wait_start_us, uint64_t *head_wait_seq_num)
{
	int64_t now = chiaki_time_now_monotonic_us();
	bool made_progress = true;

	while(made_progress)
	{
		made_progress = false;

		uint64_t seq_num;
		TakionAVPacketEntry *entry;
		while(chiaki_reorder_queue_pull(queue, &seq_num, (void **)&entry))
		{
			made_progress = true;
			if(*head_wait_start_us != 0 && seq_num == *head_wait_seq_num)
			{
				int64_t elapsed = chiaki_time_now_monotonic_us() - *head_wait_start_us;
				if(elapsed >= 0 && queue == &takion->video_queue)
				{
					uint32_t prev = takion->video_reorder_timeout_us;
					takion->video_reorder_timeout_us = chiaki_video_reorder_deadline_for_path(prev, (uint64_t)elapsed, takion->path_rtt_us);
					if(takion->video_reorder_timeout_us > prev + 2000)
						CHIAKI_LOGD(takion->log, "Video reorder deadline increased: %u -> %u us (gap recovered)", prev, takion->video_reorder_timeout_us);
				}
				*head_wait_start_us = 0;
			}
            if(entry->audio_enqueue_us) {
                uint64_t t = chiaki_time_now_monotonic_us();
                if(t >= entry->audio_enqueue_us) {
                    uint64_t residence = t - entry->audio_enqueue_us;
                    ++takion->audio_reorder_trace_count;
                    takion->audio_reorder_trace_sum_us += residence;
                    if(residence > takion->audio_reorder_trace_max_us)
                        takion->audio_reorder_trace_max_us = residence;
                }
            }
			if(takion->cb)
			{
				ChiakiTakionEvent event = { 0 };
				event.type = CHIAKI_TAKION_EVENT_TYPE_AV;
				event.av = &entry->packet;
				takion->cb(&event, takion->cb_user);
			}
			free(entry->buf);
			free(entry);
		}

		if(made_progress)
			*head_wait_start_us = 0;
		now = chiaki_time_now_monotonic_us();

		if(chiaki_reorder_queue_count(queue) == 0)
			break;

		if(*head_wait_start_us != 0 && queue->begin != *head_wait_seq_num)
		{
			if(queue->seq_num_gt(queue->begin, *head_wait_seq_num))
			{
				// The missing head advanced within the same loss burst. Keep the
				// original timeout budget but track the new missing sequence.
				*head_wait_seq_num = queue->begin;
			}
			else
			{
				// A genuinely new gap appeared; start a fresh timeout window.
				*head_wait_start_us = now;
				*head_wait_seq_num = queue->begin;
				break;
			}
		}

		// Head slot is missing (packet lost or not yet arrived)
		if(*head_wait_start_us == 0)
		{
			*head_wait_start_us = now;
			*head_wait_seq_num = queue->begin;
			break;
		}

		uint32_t budget_us = takion_av_reorder_budget(takion, queue->count, queue == &takion->audio_queue, (uint64_t)now);
		if(now - *head_wait_start_us < budget_us)
			break;

		// Timeout exceeded: skip directly to the first buffered packet so startup
		// and burst reordering only pay a single timeout.
		uint64_t skipped = 0;
		while(skipped < queue->count)
		{
			uint64_t seq_num_peek;
			void *entry_user;
			if(chiaki_reorder_queue_peek(queue, skipped, &seq_num_peek, &entry_user))
				break;
			skipped++;
		}
		if(skipped >= queue->count)
			break;

		__atomic_add_fetch(&takion->av_reorder_skips, skipped, __ATOMIC_RELAXED);
        const unsigned path = queue == &takion->audio_queue ? 1u : 0u;
        const uint64_t path_total = __atomic_add_fetch(&takion->av_reorder_path_skips[path], skipped, __ATOMIC_RELAXED);
        // Only affect direct V20 audio, and only after a short deadline actually
        // expired. Do not extend the hold on every fallback-budget timeout.
        if(queue == &takion->audio_queue && takion->version >= 20 &&
            takion->direct_low_rtt_audio && budget_us <= 20000u)
            takion->audio_reorder_pressure_until_us = (uint64_t)now + 1000000u;
        // Keep loss accounting exact, but avoid synchronous per-gap logging on the receive thread.
        // Preserve the shared one-log-per-second Local limiter; only Away
        // uses independent audio/video log windows. Both count every skipped slot.
        const unsigned log_path = takion->away_path ? path : 0u;
        if(!takion->av_reorder_path_log_at_us[log_path] || (uint64_t)now - takion->av_reorder_path_log_at_us[log_path] >= 1000000u)
        {
            const uint64_t combined = __atomic_load_n(&takion->av_reorder_skips, __ATOMIC_RELAXED);
            if(takion->away_path)
                CHIAKI_LOGD(takion->log, "Takion AV reorder timeout: %s, skipped %llu since last log, cumulative %llu (this path), combined %llu, deadline %u us (not wire loss)",
                    path ? "audio" : "video", (unsigned long long)(path_total - takion->av_reorder_path_log_prev[log_path]),
                    (unsigned long long)path_total, (unsigned long long)combined, budget_us);
            else
                CHIAKI_LOGD(takion->log, "Takion AV reorder timeout: %s, skipped %llu since last log, cumulative %llu, deadline %u us (not wire loss)",
                    path ? "audio" : "video", (unsigned long long)(combined - takion->av_reorder_path_log_prev[log_path]),
                    (unsigned long long)combined, budget_us);
            takion->av_reorder_path_log_at_us[log_path] = (uint64_t)now;
            takion->av_reorder_path_log_prev[log_path] = takion->away_path ? path_total : combined;
        }
		queue->begin = queue->seq_num_add(queue->begin, skipped);
		queue->count -= skipped;
		*head_wait_start_us = 0;
		made_progress = true;
	}
}

static void takion_av_queues_flush_with_timeout(ChiakiTakion *takion)
{
	if(takion->video_queue_initialized)
	{
		takion_av_queue_flush_with_timeout(takion, &takion->video_queue,
			&takion->video_queue_head_wait_start_us, &takion->video_queue_head_wait_seq_num);
	}
	if(takion->audio_queue_initialized)
	{
		takion_av_queue_flush_with_timeout(takion, &takion->audio_queue,
			&takion->audio_queue_head_wait_start_us, &takion->audio_queue_head_wait_seq_num);
	}
}

static uint64_t takion_av_queue_next_timeout_ms(ChiakiTakion *takion, int64_t head_wait_start_us, uint64_t queued, int64_t now, uint64_t timeout_ms, bool audio)
{
	if(head_wait_start_us == 0)
		return timeout_ms;
	int64_t remaining_us = (int64_t)takion_av_reorder_budget(takion, queued, audio, (uint64_t)now) - (now - head_wait_start_us);
	if(remaining_us <= 0)
		return 0;
	uint64_t candidate_timeout_ms = (uint64_t)((remaining_us + 999) / 1000);
	return candidate_timeout_ms < timeout_ms ? candidate_timeout_ms : timeout_ms;
}

static uint64_t takion_av_queues_next_timeout_ms(ChiakiTakion *takion)
{
	int64_t now = chiaki_time_now_monotonic_us();
	uint64_t timeout_ms = UINT64_MAX;
    if(takion->video_queue_initialized)
        timeout_ms = takion_av_queue_next_timeout_ms(takion, takion->video_queue_head_wait_start_us, takion->video_queue.count, now, timeout_ms, false);
    if(timeout_ms == 0 || !takion->audio_queue_initialized)
        return timeout_ms;
    return takion_av_queue_next_timeout_ms(takion, takion->audio_queue_head_wait_start_us, takion->audio_queue.count, now, timeout_ms, true);
}

static void *takion_thread_func(void *user)
{
	ChiakiTakion *takion = user;
	chiaki_thread_set_affinity(CHIAKI_THREAD_NAME_TAKION);
#ifdef __ANDROID__
	int priority_result = setpriority(PRIO_PROCESS, 0, -8);
    errno = 0;
    int actual_priority = getpriority(PRIO_PROCESS, 0);
    int priority_errno = errno;
    CHIAKI_LOGI(takion->log, "Takion RX priority requested=-8 accepted=%s effective=%d available=%s",
        priority_result == 0 ? "yes" : "no", actual_priority, priority_errno == 0 ? "yes" : "no");
#endif

	takion->video_queue_initialized = false;
	takion->video_queue_head_wait_start_us = 0;
	takion->video_queue_head_wait_seq_num = 0;
	takion->audio_queue_initialized = false;
	takion->audio_queue_head_wait_start_us = 0;
	takion->audio_queue_head_wait_seq_num = 0;
	takion->video_reorder_timeout_us = chiaki_video_reorder_seed_us(takion->path_rtt_us);
	if(takion->path_rtt_us >= CHIAKI_VIDEO_REORDER_WAN_RTT_US)
		CHIAKI_LOGI(takion->log, "Takion AV reorder seed %u us from path RTT %.2f ms",
			takion->video_reorder_timeout_us, takion->path_rtt_us / 1000.0);

	uint32_t seq_num_remote_initial;
	if(takion_handshake(takion, &seq_num_remote_initial) != CHIAKI_ERR_SUCCESS)
		goto beach;

	if(chiaki_reorder_queue_init_32(&takion->data_queue, TAKION_REORDER_QUEUE_SIZE_EXP, seq_num_remote_initial) != CHIAKI_ERR_SUCCESS)
		goto beach;

	chiaki_reorder_queue_set_drop_cb(&takion->data_queue, takion_data_drop, takion);

	// The send buffer size MUST be consistent with the acked seqnums array size in takion_handle_packet_message_data_ack()
	if(chiaki_takion_send_buffer_init(&takion->send_buffer, takion, TAKION_SEND_BUFFER_SIZE) != CHIAKI_ERR_SUCCESS)
		goto error_reoder_queue;


	if(takion->cb)
	{
		ChiakiTakionEvent event = { 0 };
		event.type = CHIAKI_TAKION_EVENT_TYPE_CONNECTED;
		takion->cb(&event, takion->cb_user);
	}

	bool crypt_available = takion->gkcrypt_remote ? true : false;
    uint64_t rx_slow_last_log = 0, rx_slow_max_us = 0;
    unsigned rx_slow_count = 0;
    // The AV queues and their drop callbacks are owned by this receive thread.
    chiaki_takion_av_drop_log_init(&takion->av_drop_log, chiaki_time_now_monotonic_us());
    takion->audio_reorder_trace_at_us = chiaki_time_now_monotonic_us();
    takion->audio_reorder_trace_count = takion->audio_reorder_trace_sum_us = takion->audio_reorder_trace_max_us = 0;
    memset(&takion->audio_sequence_trace, 0, sizeof(takion->audio_sequence_trace));
    takion->audio_sequence_trace_at_us = takion->audio_reorder_trace_at_us;
    takion->audio_frame_order_logged = false;

	while(true)
	{
		if(takion->enable_crypt && !crypt_available && takion->gkcrypt_remote)
		{
			crypt_available = true;
			CHIAKI_LOGI(takion->log, "Crypt has become available. Re-checking MACs of %llu packets", (unsigned long long)chiaki_reorder_queue_count(&takion->data_queue));
			for(uint64_t i=0; i<chiaki_reorder_queue_count(&takion->data_queue); i++)
			{
				TakionDataPacketEntry *packet;
				bool peeked = chiaki_reorder_queue_peek(&takion->data_queue, i, NULL, (void **)&packet);
				if(!peeked)
					continue;
				if(packet->packet_size == 0)
					continue;
				uint8_t base_type = (uint8_t)(packet->packet_buf[0] & TAKION_PACKET_BASE_TYPE_MASK);
				// data packets are chunk-based control packets, which never carry the v20 extended header
				if(takion_handle_packet_mac(takion, base_type, packet->packet_buf, packet->packet_size, 0) != CHIAKI_ERR_SUCCESS)
				{
					CHIAKI_LOGW(takion->log, "Found an invalid MAC");
					chiaki_reorder_queue_drop(&takion->data_queue, i);
				}
			}

		}

		if(takion->postponed_packets && takion->gkcrypt_remote)
		{
			// there are some postponed packets that were waiting until crypt is initialized and it is now :-)

			CHIAKI_LOGI(takion->log, "Takion flushing %llu postpone packet(s)", (unsigned long long)takion->postponed_packets_count);

			for(size_t i=0; i<takion->postponed_packets_count; i++)
			{
				ChiakiTakionPostponedPacket *packet = &takion->postponed_packets[i];
				takion_handle_packet(takion, packet->buf, packet->buf_size, 0); // postponed AV, never an RTT observation
			}
			free(takion->postponed_packets);
			takion->postponed_packets = NULL;
			takion->postponed_packets_size = 0;
			takion->postponed_packets_count = 0;
		}

		uint64_t recv_timeout_ms = takion_av_queues_next_timeout_ms(takion);
		if(recv_timeout_ms == 0)
		{
			takion_av_queues_flush_with_timeout(takion);
            takion_av_drop_log_report(takion, chiaki_time_now_monotonic_us(), false);
			continue;
		}
		size_t received_size = 1500;
		uint8_t *buf = malloc(received_size);
		if(!buf)
			break;
		uint64_t received_us = 0;
		ChiakiErrorCode err = takion_recv(takion, buf, &received_size, recv_timeout_ms, &received_us);
		if(err != CHIAKI_ERR_SUCCESS)
		{
			free(buf);
			if(err == CHIAKI_ERR_TIMEOUT)
			{
				takion_av_queues_flush_with_timeout(takion);
                takion_av_drop_log_report(takion, chiaki_time_now_monotonic_us(), false);
				continue;
			}
			break;
		}
		// The packet handler takes ownership and uses the exact received length.
		// Avoid a second allocator operation on the latency-sensitive RX path.
		uint64_t rx_start = chiaki_time_now_monotonic_us();
        takion_handle_packet(takion, buf, received_size, received_us);
        uint64_t rx_end = chiaki_time_now_monotonic_us();
        // Include the infrequent aggregate log cost in the existing RX timing.
        if(takion_av_drop_log_report(takion, rx_end, false))
            rx_end = chiaki_time_now_monotonic_us();
        uint64_t rx_elapsed = rx_end - rx_start;
        if(rx_elapsed >= 4000u) {
            takion->last_slow_rx_at_us = rx_end;
            takion->last_slow_rx_duration_us = rx_elapsed;
            ++rx_slow_count;
            if(rx_elapsed > rx_slow_max_us) rx_slow_max_us = rx_elapsed;
        }
        // Measure local handler work separately from network ACK RTT. Never
        // subtract it from RTT or alter the ordering of control/AV packets.
        if(rx_slow_count && (!rx_slow_last_log || rx_end - rx_slow_last_log >= 5000000u)) {
            CHIAKI_LOGI(takion->log, "Takion RX handler: %u dispatches >=4 ms, max %.3f ms (local handling, not network RTT)",
                rx_slow_count, rx_slow_max_us / 1000.0);
            rx_slow_last_log = rx_end;
            rx_slow_count = 0;
            rx_slow_max_us = 0;
        }
	}

	chiaki_takion_send_buffer_fini(&takion->send_buffer);

	if(takion->video_queue_initialized)
	{
		chiaki_reorder_queue_fini(&takion->video_queue);
		takion_av_drop_reasons(takion, "video final", &takion->video_queue);
		takion->video_queue_initialized = false;
	}
	if(takion->audio_queue_initialized)
	{
		chiaki_reorder_queue_fini(&takion->audio_queue);
		takion_av_drop_reasons(takion, "audio final", &takion->audio_queue);
		takion->audio_queue_initialized = false;
	}
    takion_av_drop_log_report(takion, chiaki_time_now_monotonic_us(), true);

error_reoder_queue:
	chiaki_reorder_queue_fini(&takion->data_queue);

beach:
	if(takion->cb)
	{
		ChiakiTakionEvent event = { 0 };
		event.type = CHIAKI_TAKION_EVENT_TYPE_DISCONNECT;
		takion->cb(&event, takion->cb_user);
	}
	if(takion->close_socket)
	{
		if(!CHIAKI_SOCKET_IS_INVALID(takion->sock))
		{
			CHIAKI_SOCKET_CLOSE(takion->sock);
			takion->sock = CHIAKI_INVALID_SOCKET;
		}
	}
	return NULL;
}

static ChiakiErrorCode takion_recv(ChiakiTakion *takion, uint8_t *buf, size_t *buf_size, uint64_t timeout_ms, uint64_t *received_us)
{
	ChiakiErrorCode err = chiaki_stop_pipe_select_single(&takion->stop_pipe, takion->sock, false, timeout_ms);
	if(err == CHIAKI_ERR_TIMEOUT || err == CHIAKI_ERR_CANCELED)
		return err;
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(takion->log, "Takion select failed: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
		return err;
	}

	CHIAKI_SSIZET_TYPE received_sz = recv(takion->sock, buf, *buf_size, 0);
	if(received_us && received_sz > 0) *received_us = chiaki_time_now_monotonic_us();
	if(received_sz <= 0)
	{
		if(received_sz < 0)
			CHIAKI_LOGE(takion->log, "Takion recv failed: " CHIAKI_SOCKET_ERROR_FMT, CHIAKI_SOCKET_ERROR_VALUE);
		else
			CHIAKI_LOGE(takion->log, "Takion recv returned 0");
		return CHIAKI_ERR_NETWORK;
	}
	*buf_size = (size_t)received_sz;
	return CHIAKI_ERR_SUCCESS;
}

static ChiakiErrorCode takion_handle_packet_mac(ChiakiTakion *takion, uint8_t base_type, uint8_t *buf, size_t buf_size, size_t ext)
{
	if(!takion->gkcrypt_remote)
		return CHIAKI_ERR_SUCCESS;

	uint8_t mac[CHIAKI_GKCRYPT_GMAC_SIZE];
	uint8_t mac_expected[CHIAKI_GKCRYPT_GMAC_SIZE];
	uint64_t key_pos;
	ChiakiErrorCode err = chiaki_takion_packet_read_key_pos(takion, buf, buf_size, ext, &key_pos);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(takion->log, "Takion failed to pull key_pos out of received packet");
		return err;
	}
	err = takion_packet_mac_ext(takion->gkcrypt_remote, buf, buf_size, ext, key_pos, mac_expected, mac);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(takion->log, "Takion failed to calculate mac for received packet");
		return err;
	}

	if(memcmp(mac_expected, mac, sizeof(mac)) != 0)
	{
		CHIAKI_LOGE(takion->log, "Takion packet MAC mismatch for packet type %#x with key_pos %#llx", base_type, key_pos);
		chiaki_log_hexdump(takion->log, CHIAKI_LOG_ERROR, buf, buf_size);
		CHIAKI_LOGV(takion->log, "GMAC:");
		chiaki_log_hexdump(takion->log, CHIAKI_LOG_DEBUG, mac, sizeof(mac));
		CHIAKI_LOGV(takion->log, "GMAC expected:");
		chiaki_log_hexdump(takion->log, CHIAKI_LOG_DEBUG, mac_expected, sizeof(mac_expected));
		return CHIAKI_ERR_INVALID_MAC;
	}

	chiaki_key_state_commit(&takion->key_state, key_pos);

	return CHIAKI_ERR_SUCCESS;
}

static void takion_postpone_packet(ChiakiTakion *takion, uint8_t *buf, size_t buf_size)
{
	if(!takion->postponed_packets)
	{
		takion->postponed_packets = calloc(TAKION_POSTPONE_PACKETS_SIZE, sizeof(ChiakiTakionPostponedPacket));
		if(!takion->postponed_packets)
			return;
		takion->postponed_packets_size = TAKION_POSTPONE_PACKETS_SIZE;
		takion->postponed_packets_count = 0;
	}

	if(takion->postponed_packets_count >= takion->postponed_packets_size)
	{
		CHIAKI_LOGE(takion->log, "Should postpone a packet, but there is no space left");
		return;
	}

	CHIAKI_LOGI(takion->log, "Postpone packet of size %#llx", (unsigned long long)buf_size);
	ChiakiTakionPostponedPacket *packet = &takion->postponed_packets[takion->postponed_packets_count++];
	packet->buf = buf;
	packet->buf_size = buf_size;
}

/**
 * @param buf ownership of this buf is taken.
 */
static void takion_handle_packet(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, uint64_t received_us)
{
	assert(buf_size > 0);
	uint8_t base_type = (uint8_t)(buf[0] & TAKION_PACKET_BASE_TYPE_MASK);
	size_t ext = takion_ext_for_type(takion, base_type);
	if(buf_size < 1 + ext)
	{
		free(buf);
		return;
	}

	if(takion_handle_packet_mac(takion, base_type, buf, buf_size, ext) != CHIAKI_ERR_SUCCESS)
	{
		free(buf);
		return;
	}

	if(ext && takion->gkcrypt_remote)
		takion_ext_header_read(takion, buf, buf_size);

	switch(base_type)
	{
		case TAKION_PACKET_TYPE_CONTROL:
			takion_handle_packet_message(takion, buf, buf_size, received_us);
			break;
		case TAKION_PACKET_TYPE_VIDEO:
		case TAKION_PACKET_TYPE_AUDIO:
			if(takion->enable_crypt && !takion->gkcrypt_remote)
				takion_postpone_packet(takion, buf, buf_size);
			else
				takion_handle_packet_av(takion, base_type, buf, buf_size);
			break;
		default:
			CHIAKI_LOGW(takion->log, "Takion packet with unknown type %#x received", base_type);
			chiaki_log_hexdump(takion->log, CHIAKI_LOG_WARNING, buf, buf_size);
			free(buf);
			break;
	}
}


static void takion_handle_packet_message(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, uint64_t received_us)
{
	TakionMessage msg;
	ChiakiErrorCode err = takion_parse_message(takion, buf+1, buf_size-1, &msg);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		free(buf);
		return;
	}

	//CHIAKI_LOGD(takion->log, "Takion received message with tag %#x, key pos %#x, type (%#x, %#x), payload size %#x, payload:", msg.tag, msg.key_pos, msg.type_a, msg.type_b, msg.payload_size);
	//chiaki_log_hexdump(takion->log, CHIAKI_LOG_DEBUG, buf, buf_size);

	switch(msg.chunk_type)
	{
		case TAKION_CHUNK_TYPE_DATA:
			takion_handle_packet_message_data(takion, buf, buf_size, msg.chunk_flags, msg.payload, msg.payload_size);
			break;
		case TAKION_CHUNK_TYPE_DATA_ACK:
			takion_handle_packet_message_data_ack(takion, msg.chunk_flags, msg.payload, msg.payload_size, received_us);
			free(buf);
			break;
		default:
			CHIAKI_LOGW(takion->log, "Takion received message with unknown chunk type = %#x", msg.chunk_type);
			free(buf);
			break;
	}
}

static void takion_flush_data_queue(ChiakiTakion *takion)
{
	uint64_t seq_num = 0;
	bool ack = false;
	while(true)
	{
		TakionDataPacketEntry *entry;
		bool pulled = chiaki_reorder_queue_pull(&takion->data_queue, &seq_num, (void **)&entry);
		if(!pulled)
			break;
		ack = true;

		if(entry->payload_size < 9)
		{
			free(entry->packet_buf);
			free(entry);
			continue;
		}

		uint16_t zero_a = *((chiaki_unaligned_uint16_t *)(entry->payload + 6));
		uint8_t data_type = entry->payload[8]; // & 0xf

		if(zero_a != 0)
			CHIAKI_LOGW(takion->log, "Takion received data with unexpected nonzero %#x at buf+6", zero_a);

		if(data_type != CHIAKI_TAKION_MESSAGE_DATA_TYPE_PROTOBUF
				&& data_type != CHIAKI_TAKION_MESSAGE_DATA_TYPE_RUMBLE
				&& data_type != CHIAKI_TAKION_MESSAGE_DATA_TYPE_TRIGGER_EFFECTS
				&& data_type != CHIAKI_TAKION_MESSAGE_DATA_TYPE_PAD_INFO)
		{
			CHIAKI_LOGW(takion->log, "Takion received data with unexpected data type %#x", data_type);
			chiaki_log_hexdump(takion->log, CHIAKI_LOG_WARNING, entry->packet_buf, entry->packet_size);
		}
		else if(takion->cb)
		{
			ChiakiTakionEvent event = { 0 };
			event.type = CHIAKI_TAKION_EVENT_TYPE_DATA;
			event.data.data_type = (ChiakiTakionMessageDataType)data_type;
			event.data.buf = entry->payload + 9;
			event.data.buf_size = (size_t)(entry->payload_size - 9);
			takion->cb(&event, takion->cb_user);
		}

		free(entry->packet_buf);
		free(entry);
	}

	if(ack)
		chiaki_takion_send_message_data_ack(takion, (uint32_t)seq_num);
}

static void takion_handle_packet_message_data(ChiakiTakion *takion, uint8_t *packet_buf, size_t packet_buf_size, uint8_t type_b, uint8_t *payload, size_t payload_size)
{
	if(type_b != 1)
		CHIAKI_LOGW(takion->log, "Takion received data with type_b = %#x (was expecting %#x)", type_b, 1);

	if(payload_size < 9)
	{
		CHIAKI_LOGE(takion->log, "Takion received data with a size less than the header size");
		return;
	}

	TakionDataPacketEntry *entry = malloc(sizeof(TakionDataPacketEntry));
	if(!entry)
		return;

	entry->type_b = type_b;
	entry->packet_buf = packet_buf;
	entry->packet_size = packet_buf_size;
	entry->payload = payload;
	entry->payload_size = payload_size;
	entry->channel = ntohs(*((chiaki_unaligned_uint16_t *)(payload + 4)));
	ChiakiSeqNum32 seq_num = ntohl(*((chiaki_unaligned_uint32_t *)(payload + 0)));

	// A retransmitted already-delivered DATA usually means our ACK was lost.
	// Re-ACK the last contiguous sequence, never replay the payload or ACK a gap.
	if(chiaki_seq_num_32_lt(seq_num, (ChiakiSeqNum32)takion->data_queue.begin))
	{
		chiaki_takion_send_message_data_ack(takion, (uint32_t)takion->data_queue.begin - 1u);
		free(entry->packet_buf);
		free(entry);
		return;
	}
	chiaki_reorder_queue_push(&takion->data_queue, seq_num, entry);
	takion_flush_data_queue(takion);
}

static void takion_handle_packet_message_data_ack(ChiakiTakion *takion, uint8_t flags, uint8_t *buf, size_t buf_size, uint64_t received_us)
{
	if(!chiaki_takion_ack_valid(buf, buf_size))
	{
		CHIAKI_LOGW(takion->log, "Takion received malformed data ACK (size %zu)", buf_size);
		return;
	}

	uint32_t cumulative_seq_num = ntohl(*((chiaki_unaligned_uint32_t *)(buf + 0)));
	uint32_t a_rwnd = ntohl(*((chiaki_unaligned_uint32_t *)(buf + 4)));
	uint16_t gap_ack_blocks_count = ntohs(*((chiaki_unaligned_uint16_t *)(buf + 8)));
	uint16_t dup_tsns_count = ntohs(*((chiaki_unaligned_uint16_t *)(buf + 0xa)));

	CHIAKI_LOGV(takion->log, "Takion received data ack with cumulative_seq_num = %#x, a_rwnd = %#x, gap_ack_blocks_count = %#x, dup_tsns_count = %#x",
			cumulative_seq_num, a_rwnd, gap_ack_blocks_count, dup_tsns_count);

	ChiakiSeqNum32 acked_seq_nums[TAKION_SEND_BUFFER_SIZE];
	size_t acked_seq_nums_count = 0;
	if(chiaki_mutex_lock(&takion->seq_num_local_mutex) != CHIAKI_ERR_SUCCESS)
		return;
	chiaki_takion_send_buffer_ack_timed(&takion->send_buffer, cumulative_seq_num, acked_seq_nums, &acked_seq_nums_count, received_us);
	chiaki_mutex_unlock(&takion->seq_num_local_mutex);

	for(size_t i=0; i<acked_seq_nums_count; i++)
	{
		ChiakiTakionEvent event = { 0 };
		event.type = CHIAKI_TAKION_EVENT_TYPE_DATA_ACK;
		event.data_ack.seq_num = acked_seq_nums[i];
		takion->cb(&event, takion->cb_user);
	}
}

/**
 * Write a Takion message header of size MESSAGE_HEADER_SIZE to buf.
 *
 * This includes chunk_type, chunk_flags and payload_size
 *
 * @param raw_payload_size size of the actual data of the payload excluding type_a, type_b and payload_size
 */
static void takion_write_message_header(uint8_t *buf, uint32_t tag, uint64_t key_pos, uint8_t chunk_type, uint8_t chunk_flags, size_t payload_data_size)
{
	*((chiaki_unaligned_uint32_t *)(buf + 0)) = htonl(tag);
	memset(buf + 4, 0, CHIAKI_GKCRYPT_GMAC_SIZE);
	*((chiaki_unaligned_uint32_t *)(buf + 8)) = htonl(key_pos);
	*(buf + 0xc) = chunk_type;
	*(buf + 0xd) = chunk_flags;
	*((chiaki_unaligned_uint16_t *)(buf + 0xe)) = htons((uint16_t)(payload_data_size + 4));
}

static ChiakiErrorCode takion_parse_message(ChiakiTakion *takion, uint8_t *buf, size_t buf_size, TakionMessage *msg)
{
	if(buf_size < TAKION_MESSAGE_HEADER_SIZE)
	{
		CHIAKI_LOGE(takion->log, "Takion message received that is too short");
		return CHIAKI_ERR_INVALID_DATA;
	}

	msg->tag = ntohl(*((chiaki_unaligned_uint32_t *)buf));
	uint32_t key_pos_low = ntohl(*((chiaki_unaligned_uint32_t *)(buf + 0x8)));
	msg->key_pos = chiaki_key_state_request_pos(&takion->key_state, key_pos_low, true);
	msg->chunk_type = buf[0xc];
	msg->chunk_flags = buf[0xd];
	msg->payload_size = ntohs(*((chiaki_unaligned_uint16_t *)(buf + 0xe)));

	if(msg->tag != takion->tag_local)
	{
		CHIAKI_LOGE(takion->log, "Takion received message tag mismatch");
		return CHIAKI_ERR_INVALID_DATA;
	}

	if(buf_size != msg->payload_size + 0xc)
	{
		CHIAKI_LOGE(takion->log, "Takion received message payload size mismatch");
		return CHIAKI_ERR_INVALID_DATA;
	}

	msg->payload_size -= 0x4;

	if(msg->payload_size > 0)
		msg->payload = buf + 0x10;
	else
		msg->payload = NULL;

	return CHIAKI_ERR_SUCCESS;
}

static ChiakiErrorCode takion_send_message_init(ChiakiTakion *takion, TakionMessagePayloadInit *payload)
{
	uint8_t message[1 + TAKION_MESSAGE_HEADER_SIZE + 0x10];
	message[0] = TAKION_PACKET_TYPE_CONTROL;
	takion_write_message_header(message + 1, takion->tag_remote, 0, TAKION_CHUNK_TYPE_INIT, 0, 0x10);

	uint8_t *pl = message + 1 + TAKION_MESSAGE_HEADER_SIZE;
	*((chiaki_unaligned_uint32_t *)(pl + 0)) = htonl(payload->tag);
	*((chiaki_unaligned_uint32_t *)(pl + 4)) = htonl(payload->a_rwnd);
	*((chiaki_unaligned_uint16_t *)(pl + 8)) = htons(payload->outbound_streams);
	*((chiaki_unaligned_uint16_t *)(pl + 0xa)) = htons(payload->inbound_streams);
	*((chiaki_unaligned_uint32_t *)(pl + 0xc)) = htonl(payload->initial_seq_num);

	return chiaki_takion_send_raw(takion, message, sizeof(message));
}

static ChiakiErrorCode takion_send_message_cookie(ChiakiTakion *takion, uint8_t *cookie)
{
	uint8_t message[1 + TAKION_MESSAGE_HEADER_SIZE + TAKION_COOKIE_SIZE];
	message[0] = TAKION_PACKET_TYPE_CONTROL;
	takion_write_message_header(message + 1, takion->tag_remote, 0, TAKION_CHUNK_TYPE_COOKIE, 0, TAKION_COOKIE_SIZE);
	memcpy(message + 1 + TAKION_MESSAGE_HEADER_SIZE, cookie, TAKION_COOKIE_SIZE);
	return chiaki_takion_send_raw(takion, message, sizeof(message));
}

static ChiakiErrorCode takion_recv_message_init_ack(ChiakiTakion *takion, TakionMessagePayloadInitAck *payload)
{
	uint8_t message[1 + TAKION_MESSAGE_HEADER_SIZE + 0x10 + TAKION_COOKIE_SIZE];
	size_t received_size = sizeof(message);
	ChiakiErrorCode err = takion_recv(takion, message, &received_size, TAKION_EXPECT_TIMEOUT_MS, NULL);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	if(received_size < sizeof(message))
	{
		CHIAKI_LOGE(takion->log, "Takion received packet of size %zu while expecting init ack packet of exactly %zu", received_size, sizeof(message));
		return CHIAKI_ERR_INVALID_RESPONSE;
	}

	if(message[0] != TAKION_PACKET_TYPE_CONTROL)
	{
		CHIAKI_LOGE(takion->log, "Takion received packet of type %#x while expecting init ack message with type %#x", message[0], TAKION_PACKET_TYPE_CONTROL);
		return CHIAKI_ERR_INVALID_RESPONSE;
	}

	TakionMessage msg;
	err = takion_parse_message(takion, message + 1, received_size - 1, &msg);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(takion->log, "Failed to parse message while expecting init ack");
		return CHIAKI_ERR_INVALID_RESPONSE;
	}

	if(msg.chunk_type != TAKION_CHUNK_TYPE_INIT_ACK || msg.chunk_flags != 0x0)
	{
		CHIAKI_LOGE(takion->log, "Takion received unexpected message with type (%#x, %#x) while expecting init ack", msg.chunk_type, msg.chunk_flags);
		return CHIAKI_ERR_INVALID_RESPONSE;
	}

	assert(msg.payload_size == 0x10 + TAKION_COOKIE_SIZE);

	uint8_t *pl = msg.payload;
	payload->tag = ntohl(*((chiaki_unaligned_uint32_t *)(pl + 0)));
	payload->a_rwnd = ntohl(*((chiaki_unaligned_uint32_t *)(pl + 4)));
	payload->outbound_streams = ntohs(*((chiaki_unaligned_uint16_t *)(pl + 8)));
	payload->inbound_streams = ntohs(*((chiaki_unaligned_uint16_t *)(pl + 0xa)));
	payload->initial_seq_num = ntohl(*((chiaki_unaligned_uint32_t *)(pl + 0xc)));
	memcpy(payload->cookie, pl + 0x10, TAKION_COOKIE_SIZE);

	return CHIAKI_ERR_SUCCESS;
}

static ChiakiErrorCode takion_recv_message_cookie_ack(ChiakiTakion *takion)
{
	uint8_t message[1 + TAKION_MESSAGE_HEADER_SIZE];
	size_t received_size = sizeof(message);
	ChiakiErrorCode err = takion_recv(takion, message, &received_size, TAKION_EXPECT_TIMEOUT_MS, NULL);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;

	if(message[0xd] == TAKION_CHUNK_TYPE_INIT_ACK)
	{
		CHIAKI_LOGI(takion->log, "Received second init ack, looking for cookie ack in next message");
		err = takion_recv(takion, message, &received_size, TAKION_EXPECT_TIMEOUT_MS, NULL);
		if(err != CHIAKI_ERR_SUCCESS)
			return err;
	}

	if(received_size < sizeof(message))
	{
		CHIAKI_LOGE(takion->log, "Takion received packet of size %zu while expecting cookie ack packet of exactly %zu", received_size, sizeof(message));
		return CHIAKI_ERR_INVALID_RESPONSE;
	}

	if(message[0] != TAKION_PACKET_TYPE_CONTROL)
	{
		CHIAKI_LOGE(takion->log, "Takion received packet of type %#x while expecting cookie ack message with type %#x", message[0], TAKION_PACKET_TYPE_CONTROL);
		return CHIAKI_ERR_INVALID_RESPONSE;
	}

	TakionMessage msg;
	err = takion_parse_message(takion, message + 1, received_size - 1, &msg);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		CHIAKI_LOGE(takion->log, "Failed to parse message while expecting cookie ack");
		return CHIAKI_ERR_INVALID_RESPONSE;
	}

	if(msg.chunk_type != TAKION_CHUNK_TYPE_COOKIE_ACK || msg.chunk_flags != 0x0)
	{
		CHIAKI_LOGE(takion->log, "Takion received unexpected message with type (%#x, %#x) while expecting cookie ack", msg.chunk_type, msg.chunk_flags);
		return CHIAKI_ERR_INVALID_RESPONSE;
	}

	assert(msg.payload_size == 0);

	return CHIAKI_ERR_SUCCESS;
}

static void takion_handle_packet_av(ChiakiTakion *takion, uint8_t base_type, uint8_t *buf, size_t buf_size)
{
	// HHIxIIx
	// buf ownership is taken by this function (freed on error or transferred to queue entry).
	assert(base_type == TAKION_PACKET_TYPE_VIDEO || base_type == TAKION_PACKET_TYPE_AUDIO);
	if((takion->disable_audio_video & CHIAKI_VIDEO_DISABLED) && (base_type == TAKION_PACKET_TYPE_VIDEO))
	{
		free(buf);
		return;
	}
	ChiakiTakionAVPacket packet;
	ChiakiErrorCode err = takion->av_packet_parse(&packet, &takion->key_state, buf, buf_size);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		if(err == CHIAKI_ERR_BUF_TOO_SMALL)
			CHIAKI_LOGE(takion->log, "Takion received AV packet that was too small");
		free(buf);
		return;
	}
	if((takion->disable_audio_video & CHIAKI_AUDIO_DISABLED) && (base_type == TAKION_PACKET_TYPE_AUDIO) && !packet.is_haptics)
	{
		free(buf);
		return;
	}

	bool is_video = (base_type == TAKION_PACKET_TYPE_VIDEO);
    packet.audio_frame_ordered = false;
	// DUALPLAY: Senkusha probes reuse packet_index 0. The AV reorder queue then drops every
	// echo after the first ("Takion dropping AV packet with index 0"), so only one pong
	// arrives and outbound MTU collapses to 576. Unencrypted Takion is Senkusha only.
	if(!takion->enable_crypt)
	{
		if(takion->cb)
		{
			ChiakiTakionEvent event = { 0 };
			event.type = CHIAKI_TAKION_EVENT_TYPE_AV;
			event.av = &packet;
			takion->cb(&event, takion->cb_user);
		}
		free(buf);
		return;
	}
    bool local_frames = !is_video && chiaki_takion_local_audio_frame_order(takion->enable_crypt,
        takion->version, takion->direct_low_rtt_audio, takion->path_rtt_us);
    if(local_frames) {
        chiaki_takion_audio_sequence_observe(&takion->audio_sequence_trace,
            packet.is_haptics, packet.packet_index, chiaki_time_now_monotonic_us());
        if(!packet.is_haptics) {
            // A prior packet-level queue, if initialized before V20 negotiation,
            // must not retain stale audio or a scheduled reorder timeout.
            if(takion->audio_queue_initialized) {
                chiaki_reorder_queue_fini(&takion->audio_queue);
                takion_av_drop_reasons(takion, "audio pre-direct cleanup", &takion->audio_queue);
                takion->audio_queue_initialized = false;
                takion->audio_queue_head_wait_start_us = 0;
                takion->audio_queue_head_wait_seq_num = 0;
            }
            if(!takion->audio_frame_order_logged) {
                takion->audio_frame_order_logged = true;
                CHIAKI_LOGI(takion->log, "Takion Local V20 audio: frame-index/FEC ordering only, no redundant packet-index waiting");
            }
            packet.audio_frame_ordered = true;
        }
    }
    // Haptics remain immediately dispatched; Local audio uses its own bounded
    // frame/FEC receiver rather than waiting on the mixed packet index.
    if(!is_video && (packet.is_haptics || packet.audio_frame_ordered))
    {
		if(takion->cb)
		{
			ChiakiTakionEvent event = { 0 };
			event.type = CHIAKI_TAKION_EVENT_TYPE_AV;
			event.av = &packet;
			takion->cb(&event, takion->cb_user);
		}
		free(buf);
		return;
	}
	ChiakiReorderQueue *queue = is_video ? &takion->video_queue : &takion->audio_queue;
	bool *initialized = is_video ? &takion->video_queue_initialized : &takion->audio_queue_initialized;
	int64_t *head_wait = is_video ? &takion->video_queue_head_wait_start_us : &takion->audio_queue_head_wait_start_us;
	uint64_t *head_wait_seq_num = is_video ? &takion->video_queue_head_wait_seq_num : &takion->audio_queue_head_wait_seq_num;
	size_t size_exp = is_video ? TAKION_AV_VIDEO_REORDER_QUEUE_SIZE_EXP : TAKION_AV_AUDIO_REORDER_QUEUE_SIZE_EXP;

	if(!*initialized)
	{
		ChiakiSeqNum16 queue_begin = packet.packet_index;
		if(packet.unit_index > 0)
			queue_begin = (ChiakiSeqNum16)(packet.packet_index - packet.unit_index);
		if(chiaki_reorder_queue_init_16(queue, size_exp, queue_begin) != CHIAKI_ERR_SUCCESS)
		{
			// Fallback: dispatch immediately without reordering
			if(takion->cb)
			{
				ChiakiTakionEvent event = { 0 };
				event.type = CHIAKI_TAKION_EVENT_TYPE_AV;
				event.av = &packet;
				takion->cb(&event, takion->cb_user);
			}
			free(buf);
			return;
		}
		chiaki_reorder_queue_set_drop_strategy(queue, CHIAKI_REORDER_QUEUE_DROP_STRATEGY_BEGIN);
		chiaki_reorder_queue_set_drop_cb(queue, takion_av_drop, takion);
		*initialized = true;
		*head_wait = 0;
		*head_wait_seq_num = queue_begin;
	}

	TakionAVPacketEntry *entry = malloc(sizeof(TakionAVPacketEntry));
	if(!entry)
	{
		free(buf);
		return;
	}
	entry->base_type = base_type;
	entry->buf = buf;
	entry->buf_size = buf_size;
	entry->packet = packet;
	entry->audio_enqueue_us = !is_video && (packet.packet_index % 8u) == 0u ? chiaki_time_now_monotonic_us() : 0;

	chiaki_reorder_queue_push(queue, packet.packet_index, entry);
	takion_av_queue_flush_with_timeout(takion, queue, head_wait, head_wait_seq_num);
}

static ChiakiErrorCode av_packet_parse(bool v12, bool v20, ChiakiTakionAVPacket *packet, ChiakiKeyState *key_state, uint8_t *buf, size_t buf_size)
{
	memset(packet, 0, sizeof(ChiakiTakionAVPacket));

	size_t ext = v20 ? CHIAKI_TAKION_EXT_HEADER_SIZE : 0;
	if(buf_size < 1 + ext)
		return CHIAKI_ERR_BUF_TOO_SMALL;

	uint8_t base_type = buf[0] & TAKION_PACKET_BASE_TYPE_MASK;

	if(base_type != TAKION_PACKET_TYPE_VIDEO && base_type != TAKION_PACKET_TYPE_AUDIO)
		return CHIAKI_ERR_INVALID_DATA;

	packet->is_video = base_type == TAKION_PACKET_TYPE_VIDEO;

	packet->uses_nalu_info_structs = ((buf[0] >> 4) & 1) != 0;

	uint8_t *av = buf + 1 + ext;
	size_t av_size = buf_size - 1 - ext;
	size_t av_header_size = v12
		? (packet->is_video ? CHIAKI_TAKION_V12_AV_HEADER_SIZE_VIDEO : CHIAKI_TAKION_V12_AV_HEADER_SIZE_AUDIO)
		: (packet->is_video ? CHIAKI_TAKION_V9_AV_HEADER_SIZE_VIDEO : CHIAKI_TAKION_V9_AV_HEADER_SIZE_AUDIO);
	if(av_size < av_header_size + 1)
		return CHIAKI_ERR_BUF_TOO_SMALL;

	packet->packet_index = ntohs(*((chiaki_unaligned_uint16_t *)(av + 0)));
	packet->frame_index = ntohs(*((chiaki_unaligned_uint16_t *)(av + 2)));

	uint32_t dword_2 = ntohl(*((chiaki_unaligned_uint32_t *)(av + 4)));
	if(packet->is_video)
	{
		packet->unit_index = (uint16_t)((dword_2 >> 0x15) & 0x7ff);
		packet->units_in_frame_total = (uint16_t)(((dword_2 >> 0xa) & 0x7ff) + 1);
		packet->units_in_frame_fec = (uint16_t)(dword_2 & 0x3ff);
	}
	else
	{
		packet->unit_index = (uint16_t)((dword_2 >> 0x18) & 0xff);
		packet->units_in_frame_total = (uint16_t)(((dword_2 >> 0x10) & 0xff) + 1);
		packet->units_in_frame_fec = (uint16_t)(dword_2 & 0xffff);
	}
	// v20 audio: bits 12-15 are a mode. In mode 2 the low 12 bits are the FEC unit count and every
	// unit has the same size (data size / total units); translated below to the v12 layout.
	uint8_t v20_audio_mode = (v20 && !packet->is_video) ? (uint8_t)((dword_2 >> 12) & 0xf) : 0;
	uint16_t v20_audio_fec = (uint16_t)(dword_2 & 0xfff);

	packet->codec = av[8];
	uint32_t key_pos_low = ntohl(*((chiaki_unaligned_uint32_t *)(av + 0xd)));
	packet->key_pos = chiaki_key_state_request_pos(key_state, key_pos_low, true);

	uint8_t unknown_1 = av[0x11]; (void)unknown_1;

	av += 0x11;
	av_size -= 0x11;

	if(packet->is_video)
	{
		packet->word_at_0x18 = ntohs(*((chiaki_unaligned_uint16_t *)(av + 0)));
		packet->adaptive_stream_index = av[2] >> 5;
		av += 3;
		av_size -= 3;
	}
	else
	{
		av += 1;
		av_size -= 1;
		// unknown
	}

	// TODO: parsing for uses_nalu_info_structs (before: packet.byte_at_0x1a)

	if(packet->is_video)
	{
		packet->byte_at_0x2c = av[0];
		//av += 2;
		//av_size -= 2;
	}

	if(packet->uses_nalu_info_structs)
	{
        if(av_size < 3) return CHIAKI_ERR_BUF_TOO_SMALL;
		av += 3;
		av_size -= 3;
	}

	if(v12 && !packet->is_video)
	{
        if(!av_size) return CHIAKI_ERR_BUF_TOO_SMALL;
		// v20 uses the high nibble of this byte for something new
		packet->is_haptics = (v20 ? (*av & 0xf) : *av) == 0x02;
		av += 1;
		av_size -= 1;
	}

	packet->data = av;
	packet->data_size = av_size;

	if(v20_audio_mode == 2)
	{
		size_t total = packet->units_in_frame_total;
		size_t unit_size = total ? av_size / total : 0;
		if(!total || v20_audio_fec >= total || total - v20_audio_fec > 0xf || v20_audio_fec > 0xf || !unit_size || unit_size > 0xff || av_size % total != 0)
			return CHIAKI_ERR_INVALID_DATA;
		packet->units_in_frame_fec = (uint16_t)((unit_size << 8) | (v20_audio_fec << 4) | (total - v20_audio_fec));
	}
	else if(v20_audio_mode != 0)
	{
		// Mode 1 is multichannel (one whole unit per packet), only sent when the client asks for
		// surround audio, which iPlay5 doesn't. Drop rather than misparse.
		return CHIAKI_ERR_INVALID_DATA;
	}

	return CHIAKI_ERR_SUCCESS;
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_v9_av_packet_parse(ChiakiTakionAVPacket *packet, ChiakiKeyState *key_state, uint8_t *buf, size_t buf_size)
{
	return av_packet_parse(false, false, packet, key_state, buf, buf_size);
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_v12_av_packet_parse(ChiakiTakionAVPacket *packet, ChiakiKeyState *key_state, uint8_t *buf, size_t buf_size)
{
	return av_packet_parse(true, false, packet, key_state, buf, buf_size);
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_v20_av_packet_parse(ChiakiTakionAVPacket *packet, ChiakiKeyState *key_state, uint8_t *buf, size_t buf_size)
{
	return av_packet_parse(true, true, packet, key_state, buf, buf_size);
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_v7_av_packet_format_header(uint8_t *buf, size_t buf_size, size_t *header_size_out, ChiakiTakionAVPacket *packet)
{
	size_t header_size = CHIAKI_TAKION_V7_AV_HEADER_SIZE_BASE;
	if(packet->is_video)
		header_size += CHIAKI_TAKION_V7_AV_HEADER_SIZE_VIDEO_ADD;
	if(packet->uses_nalu_info_structs)
		header_size += CHIAKI_TAKION_V7_AV_HEADER_SIZE_NALU_INFO_STRUCTS_ADD;
	*header_size_out = header_size;

	if(header_size > buf_size)
		return CHIAKI_ERR_BUF_TOO_SMALL;

	buf[0] = packet->is_video ? TAKION_PACKET_TYPE_VIDEO : TAKION_PACKET_TYPE_AUDIO;
	if(packet->uses_nalu_info_structs)
		buf[0] |= 0x10;

	*(chiaki_unaligned_uint16_t *)(buf + 1) = htons(packet->packet_index);
	*(chiaki_unaligned_uint16_t *)(buf + 3) = htons(packet->frame_index);

	*(chiaki_unaligned_uint32_t *)(buf + 5) = htonl(
			(packet->units_in_frame_fec & 0x3ff)
			| (((packet->units_in_frame_total - 1) & 0x7ff) << 0xa)
			| ((packet->unit_index & 0xffff) << 0x15));

	buf[9] = packet->codec & 0xff;

	*(chiaki_unaligned_uint32_t *)(buf + 0xa) = 0; // unknown

	*(chiaki_unaligned_uint32_t *)(buf + 0xe) = (uint32_t)packet->key_pos;

	uint8_t *cur = buf + 0x12;
	if(packet->is_video)
	{
		*(chiaki_unaligned_uint16_t *)cur = htons(packet->word_at_0x18);
		cur[2] = packet->adaptive_stream_index << 5;
		cur += 3;
	}

	if(packet->uses_nalu_info_structs)
	{
		*(chiaki_unaligned_uint16_t *)cur = 0; // unknown
		cur[2] = 0; // unknown
	}

	return CHIAKI_ERR_SUCCESS;
}

CHIAKI_EXPORT ChiakiErrorCode chiaki_takion_v7_av_packet_parse(ChiakiTakionAVPacket *packet, ChiakiKeyState *key_state, uint8_t *buf, size_t buf_size)
{
	memset(packet, 0, sizeof(ChiakiTakionAVPacket));

	if(buf_size < 1)
		return CHIAKI_ERR_BUF_TOO_SMALL;

	uint8_t base_type = buf[0] & TAKION_PACKET_BASE_TYPE_MASK;

	if(base_type != TAKION_PACKET_TYPE_VIDEO && base_type != TAKION_PACKET_TYPE_AUDIO)
		return CHIAKI_ERR_INVALID_DATA;

	packet->is_video = base_type == TAKION_PACKET_TYPE_VIDEO;
	packet->uses_nalu_info_structs = ((buf[0] >> 4) & 1) != 0;

	size_t header_size = CHIAKI_TAKION_V7_AV_HEADER_SIZE_BASE;
	if(packet->is_video)
		header_size += CHIAKI_TAKION_V7_AV_HEADER_SIZE_VIDEO_ADD;
	if(packet->uses_nalu_info_structs)
		header_size += CHIAKI_TAKION_V7_AV_HEADER_SIZE_NALU_INFO_STRUCTS_ADD;

	if(buf_size < header_size)
		return CHIAKI_ERR_BUF_TOO_SMALL;

	packet->packet_index = ntohs(*((chiaki_unaligned_uint16_t *)(buf + 1)));
	packet->frame_index = ntohs(*((chiaki_unaligned_uint16_t *)(buf + 3)));

	uint32_t dword_2 = ntohl(*((chiaki_unaligned_uint32_t *)(buf + 5)));
	packet->unit_index = (uint16_t)((dword_2 >> 0x15) & 0x7ff);
	packet->units_in_frame_total = (uint16_t)(((dword_2 >> 0xa) & 0x7ff) + 1);
	packet->units_in_frame_fec = (uint16_t)(dword_2 & 0x3ff);

	packet->codec = buf[9];
	// unknown *(chiaki_unaligned_uint32_t *)(buf + 0xa)
	packet->key_pos = ntohl(*((chiaki_unaligned_uint32_t *)(buf + 0xe)));

	buf += 0x12;
	buf_size -= 0x12;

	if(packet->is_video)
	{
		packet->word_at_0x18 = ntohs(*((chiaki_unaligned_uint16_t *)(buf + 0)));
		packet->adaptive_stream_index = buf[2] >> 5;
		buf += 3;
		buf_size -= 3;
	}

	if(packet->uses_nalu_info_structs)
	{
		buf += 3;
		buf_size -= 3;
		// unknown
	}

	packet->data = buf;
	packet->data_size = buf_size;

	return CHIAKI_ERR_SUCCESS;
}

static ChiakiErrorCode takion_read_extra_sock_messages(ChiakiTakion *takion)
{
	// Stop trying after 1s
	uint64_t expired = 1000 + chiaki_time_now_monotonic_ms();
    while (true)
    {
		uint64_t now = chiaki_time_now_monotonic_ms();
		if(now > expired)
			return CHIAKI_ERR_TIMEOUT;
		uint8_t buf[1500];
		ChiakiErrorCode err = chiaki_stop_pipe_select_single(&takion->stop_pipe, takion->sock, false, 200);
		if(err != CHIAKI_ERR_SUCCESS)
			return err;
        CHIAKI_SSIZET_TYPE len = recv(takion->sock, (CHIAKI_SOCKET_BUF_TYPE) buf, sizeof(buf), 0);
        if (len < 0)
            return CHIAKI_ERR_NETWORK;
	}
}
