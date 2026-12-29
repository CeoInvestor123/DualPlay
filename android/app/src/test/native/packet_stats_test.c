// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include <chiaki/packetstats.h>
#include <chiaki/reorderdeadline.h>
#include <assert.h>
#include <stdio.h>

int main(void)
{
    assert(chiaki_video_reorder_deadline(16000, 5000) == 15000);
    assert(chiaki_video_reorder_deadline(16000, 14000) == 28000);
    assert(chiaki_video_reorder_deadline(28000, 1000000) == 40000);
    // v54 applies pressure at span 80 (was 96); test both sides of the new boundary.
    assert(chiaki_video_reorder_budget(40000, 79) == 40000);
    assert(chiaki_video_reorder_budget(40000, 80) == 40000);
    assert(chiaki_video_reorder_seed_us(24310) == 36310);
    assert(chiaki_video_reorder_budget_for_path(22000, 80, 24310) == 80000);
    assert(chiaki_video_reorder_budget(40000, 95) == 40000);
    assert(chiaki_video_reorder_budget(40000, 96) == 40000);
    assert(chiaki_video_reorder_budget(4000, 128) == 40000);
    assert(chiaki_video_reorder_budget(40000, 0) == 40000);
    uint32_t timeout = 40000;
    for(int i = 0; i < 100; i++) timeout = chiaki_video_reorder_deadline(timeout, 1000);
    assert(timeout == 12000);
    ChiakiPacketStats stats;
    uint64_t received, lost;
    assert(chiaki_packet_stats_init(&stats) == CHIAKI_ERR_SUCCESS);
    // First packet may start at any sequence number.
    chiaki_packet_stats_push_seq(&stats, 65534);
    chiaki_packet_stats_push_seq(&stats, 65535);
    chiaki_packet_stats_get(&stats, true, &received, &lost);
    assert(received == 2 && lost == 0);
    // Wrap around with one missing packet (0).
    chiaki_packet_stats_push_seq(&stats, 1);
    chiaki_packet_stats_get(&stats, true, &received, &lost);
    assert(received == 1 && lost == 1);
    // Duplicates/late packets must never create a false huge loss.
    chiaki_packet_stats_push_seq(&stats, 2);
    chiaki_packet_stats_push_seq(&stats, 2);
    chiaki_packet_stats_get(&stats, true, &received, &lost);
    assert(received == 1 && lost == 0);
    chiaki_packet_stats_push_generation(&stats, 80, 20);
    chiaki_packet_stats_get(&stats, true, &received, &lost);
    assert(received == 80 && lost == 20);
    chiaki_packet_stats_get_totals(&stats, &received, &lost);
    assert(received == 84 && lost == 21);
    // Multi-frame source packet indices and out-of-order source frames, no duplicate credit.
    chiaki_packet_stats_push_seq(&stats, 3);
    chiaki_packet_stats_push_seq(&stats, 5);
    chiaki_packet_stats_push_seq(&stats, 4);
    chiaki_packet_stats_push_seq(&stats, 4);
    chiaki_packet_stats_push_seq(&stats, 2); // already reported
    chiaki_packet_stats_get(&stats, true, &received, &lost);
    assert(received == 3 && lost == 0);
    chiaki_packet_stats_push_seq(&stats, 8);
    chiaki_packet_stats_push_seq(&stats, 8);
    chiaki_packet_stats_get(&stats, true, &received, &lost);
    assert(received == 1 && lost == 2);
    // Video gap covers whole absent frames and survives congestion resets.
    chiaki_packet_stats_push_video_seq(&stats, 65534);
    chiaki_packet_stats_push_video_seq(&stats, 65535);
    chiaki_packet_stats_get(&stats, true, &received, &lost);
    assert(received == 2 && lost == 0);
    chiaki_packet_stats_push_video_seq(&stats, 9);
    chiaki_packet_stats_push_video_seq(&stats, 9);
    chiaki_packet_stats_push_video_seq(&stats, 8);
    chiaki_packet_stats_get(&stats, true, &received, &lost);
    assert(received == 1 && lost == 9);
    chiaki_packet_stats_fini(&stats);
    puts("Packet stats rollover, duplicate, generation, and cumulative count tests: OK");
    return 0;
}
