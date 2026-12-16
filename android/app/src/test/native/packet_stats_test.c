// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include <chiaki/packetstats.h>
#include <assert.h>
#include <stdio.h>

int main(void)
{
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
    assert(received == 2 && lost == 0);
    chiaki_packet_stats_push_generation(&stats, 80, 20);
    chiaki_packet_stats_get(&stats, true, &received, &lost);
    assert(received == 80 && lost == 20);
    chiaki_packet_stats_get_totals(&stats, &received, &lost);
    assert(received == 85 && lost == 21);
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
