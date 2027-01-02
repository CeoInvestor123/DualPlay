// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <chiaki/reorderqueue.h>

static unsigned discarded;
static void drop(uint64_t seq, void *elem, void *user)
{
    (void)seq; (void)elem; (void)user; ++discarded;
}
int main(void)
{
    ChiakiReorderQueue q;
    assert(chiaki_reorder_queue_init_16(&q, 2, 100) == CHIAKI_ERR_SUCCESS);
    chiaki_reorder_queue_set_drop_cb(&q, drop, NULL);
    chiaki_reorder_queue_set_drop_strategy(&q, CHIAKI_REORDER_QUEUE_DROP_STRATEGY_BEGIN);
    chiaki_reorder_queue_push(&q, 101, NULL);
    chiaki_reorder_queue_push(&q, 101, NULL);
    chiaki_reorder_queue_push(&q, 99, NULL);
    assert(q.drop_duplicate == 1 && q.drop_late == 1 && discarded == 2);
    chiaki_reorder_queue_push(&q, 106, NULL);
    assert(q.drop_capacity == 1 && discarded == 3);
    chiaki_reorder_queue_fini(&q);
    assert(q.drop_cleanup == 1 && discarded == 4);
    assert(q.drop_ambiguous == 0 && q.drop_explicit == 0);
    puts("Reorder queue drop reasons: duplicate, late, capacity, shutdown counted independently");
}
