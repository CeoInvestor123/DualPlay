// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include <chiaki/packetstats.h>
#include <chiaki/log.h>
#include <assert.h>

CHIAKI_EXPORT ChiakiErrorCode chiaki_packet_stats_init(ChiakiPacketStats *stats)
{
	ChiakiErrorCode err = chiaki_mutex_init(&stats->mutex, false);
	if(err != CHIAKI_ERR_SUCCESS)
		return err;
	err = chiaki_mutex_lock(&stats->mutex);
	assert(err == CHIAKI_ERR_SUCCESS);
	stats->gen_received = 0;
	stats->gen_lost = 0;
	stats->seq_min = 0;
	stats->seq_max = 0;
	stats->seq_received = 0;
	stats->seq_initialized = false;
	stats->seq_seen = 0;
	stats->video_seq_initialized = false;
	stats->video_seq_max = 0;
	stats->total_received = 0;
	stats->total_lost = 0;
	err = chiaki_mutex_unlock(&stats->mutex);
	return err;
}

CHIAKI_EXPORT void chiaki_packet_stats_fini(ChiakiPacketStats *stats)
{
	chiaki_mutex_fini(&stats->mutex);
}

static void reset_stats(ChiakiPacketStats *stats)
{
	stats->gen_received = 0;
	stats->gen_lost = 0;
	stats->seq_min = stats->seq_max;
	stats->seq_received = 0;
	stats->seq_seen = 0;
}

CHIAKI_EXPORT void chiaki_packet_stats_reset(ChiakiPacketStats *stats)
{
	chiaki_mutex_lock(&stats->mutex);
	reset_stats(stats);
	chiaki_mutex_unlock(&stats->mutex);
}

CHIAKI_EXPORT void chiaki_packet_stats_push_generation(ChiakiPacketStats *stats, uint64_t received, uint64_t lost)
{
	chiaki_mutex_lock(&stats->mutex);
	stats->gen_received += received;
	stats->gen_lost += lost;
	chiaki_mutex_unlock(&stats->mutex);
}

// Ordered video packet indices expose entirely missing frames as well as partial frames.
// Ignore duplicates/late packets and preserve the last index across feedback resets.
CHIAKI_EXPORT void chiaki_packet_stats_push_video_seq(ChiakiPacketStats *stats, ChiakiSeqNum16 seq_num)
{
	chiaki_mutex_lock(&stats->mutex);
	if(!stats->video_seq_initialized)
	{
		stats->video_seq_initialized = true;
		stats->video_seq_max = seq_num;
		stats->gen_received++;
	}
	else if(chiaki_seq_num_16_gt(seq_num, stats->video_seq_max))
	{
		uint16_t distance = (uint16_t)(seq_num - stats->video_seq_max);
		stats->gen_received++;
		stats->gen_lost += distance - 1;
		stats->video_seq_max = seq_num;
	}
	chiaki_mutex_unlock(&stats->mutex);
}

CHIAKI_EXPORT void chiaki_packet_stats_push_seq(ChiakiPacketStats *stats, ChiakiSeqNum16 seq_num)
{
	chiaki_mutex_lock(&stats->mutex);
	if(!stats->seq_initialized)
	{
		stats->seq_initialized = true;
		stats->seq_min = (ChiakiSeqNum16)(seq_num - 1);
		stats->seq_max = seq_num;
	}
	// Do not let duplicate or already reported late audio frames mask real losses.
    if(chiaki_seq_num_16_gt(seq_num, stats->seq_min))
    {
        if(chiaki_seq_num_16_gt(seq_num, stats->seq_max))
        {
            uint16_t advance = (uint16_t)(seq_num - stats->seq_max);
            stats->seq_seen = advance >= 64 ? 0 : stats->seq_seen << advance;
            stats->seq_max = seq_num;
        }
        uint16_t back = (uint16_t)(stats->seq_max - seq_num);
        if(back < 64 && !(stats->seq_seen & (UINT64_C(1) << back)))
        {
            stats->seq_seen |= UINT64_C(1) << back;
            stats->seq_received++;
        }
    }
	chiaki_mutex_unlock(&stats->mutex);
}

CHIAKI_EXPORT void chiaki_packet_stats_get(ChiakiPacketStats *stats, bool reset, uint64_t *received, uint64_t *lost)
{
	chiaki_mutex_lock(&stats->mutex);

	// gen
	*received = stats->gen_received;
	*lost = stats->gen_lost;

	//CHIAKI_LOGD(NULL, "gen received: %llu, lost: %llu",
	//		(unsigned long long)stats->gen_received,
	//		(unsigned long long)stats->gen_lost);

	// seq
	// Wrap in 16-bit sequence space before promoting to a packet count.
	uint64_t seq_diff = (ChiakiSeqNum16)(stats->seq_max - stats->seq_min);
	uint64_t seq_lost = stats->seq_received >= seq_diff ? 0 : seq_diff - stats->seq_received;
	*received += stats->seq_received;
	*lost += seq_lost;

	//CHIAKI_LOGD(NULL, "seq received: %llu, lost: %llu",
	//		(unsigned long long)stats->seq_received,
	//		(unsigned long long)seq_lost);

	if(reset)
	{
		stats->total_received += *received;
		stats->total_lost += *lost;
		reset_stats(stats);
	}
	chiaki_mutex_unlock(&stats->mutex);
}

CHIAKI_EXPORT void chiaki_packet_stats_get_totals(ChiakiPacketStats *stats, uint64_t *received, uint64_t *lost)
{
	chiaki_mutex_lock(&stats->mutex);
	*received = stats->total_received;
	*lost = stats->total_lost;
	chiaki_mutex_unlock(&stats->mutex);
}
