// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#ifndef CHIAKI_FEEDBACKSENDER_H
#define CHIAKI_FEEDBACKSENDER_H

#include "controller.h"
#include "takion.h"
#include "thread.h"
#include "common.h"
#include "feedbackinterval.h"

#define CHIAKI_FEEDBACK_HISTORY_PACKET_BUF_SIZE 0x300
#define CHIAKI_FEEDBACK_HISTORY_PACKET_QUEUE_SIZE 0x40

#ifdef __cplusplus
extern "C" {
#endif

typedef struct chiaki_feedback_sender_t
{
	ChiakiLog *log;
	ChiakiTakion *takion;
	ChiakiThread thread;

	ChiakiSeqNum16 state_seq_num;

	ChiakiSeqNum16 history_seq_num;
	ChiakiFeedbackHistoryBuffer history_buf;
	uint8_t history_packets[CHIAKI_FEEDBACK_HISTORY_PACKET_QUEUE_SIZE][CHIAKI_FEEDBACK_HISTORY_PACKET_BUF_SIZE];
	size_t history_packet_sizes[CHIAKI_FEEDBACK_HISTORY_PACKET_QUEUE_SIZE];
	size_t history_packet_begin;
	size_t history_packet_len;

	bool should_stop;
	ChiakiControllerState controller_state_prev;
	ChiakiControllerState controller_state_history_prev;
	ChiakiControllerState controller_state;
	bool controller_state_changed;
	bool history_dirty;
	// NIXANI: Latency: statistics for the "Latency: input" log line (guarded by state_mutex)
	uint64_t lat_pending_since_us; // 0 = nothing pending; else when the oldest unsent change arrived
	uint64_t lat_last_change_us;
    uint64_t source_state_submitted_us; // native setter arrival for the same timestamped state
    uint64_t source_state_us; // latest changed analog state; zero if no measured Android event
    uint64_t source_delay_sum_us, source_delay_max_us;
    uint32_t source_sends;
    uint32_t source_delay_histogram[1002]; // 1 ms upper-bound bins; overflow >1000 ms
	uint64_t lat_stat_start_us;
	uint32_t lat_changes;
	uint64_t lat_interval_sum_us;
	uint64_t lat_interval_max_us;
	uint32_t lat_sends;
	uint64_t lat_delay_sum_us;
	uint64_t lat_delay_max_us;
	ChiakiMutex state_mutex;
	ChiakiCond state_cond;
} ChiakiFeedbackSender;

CHIAKI_EXPORT void chiaki_feedback_sender_set_local_interval(unsigned int ms);



CHIAKI_EXPORT ChiakiErrorCode chiaki_feedback_sender_init(ChiakiFeedbackSender *feedback_sender, ChiakiTakion *takion);
CHIAKI_EXPORT void chiaki_feedback_sender_fini(ChiakiFeedbackSender *feedback_sender);
CHIAKI_EXPORT ChiakiErrorCode chiaki_feedback_sender_set_controller_state(ChiakiFeedbackSender *feedback_sender, ChiakiControllerState *state);
CHIAKI_EXPORT ChiakiErrorCode chiaki_feedback_sender_set_controller_state_timed(ChiakiFeedbackSender *feedback_sender, ChiakiControllerState *state, uint64_t source_us);

#ifdef __cplusplus
}
#endif

#endif // CHIAKI_FEEDBACKSENDER_H
