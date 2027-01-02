// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#include <chiaki/takionavdroplog.h>
#include <assert.h>
#include <stdio.h>

int main(void)
{
    ChiakiTakionAvDropLog log;
    uint64_t delta = 0, total = 0;
    const uint64_t start = 1000000;
    chiaki_takion_av_drop_log_init(&log, start);
    assert(!chiaki_takion_av_drop_log_take(&log, start + 5000000, false, &delta, &total));
    assert(!chiaki_takion_av_drop_log_take(&log, start, true, &delta, &total));

    for(uint64_t i = 0; i < 11541; ++i)
        chiaki_takion_av_drop_log_record(&log);
    assert(log.total == 11541);
    assert(!chiaki_takion_av_drop_log_take(&log, start + 4999999, false, &delta, &total));
    assert(chiaki_takion_av_drop_log_take(&log, start + 5000000, false, &delta, &total));
    assert(delta == 11541 && total == 11541);
    assert(!chiaki_takion_av_drop_log_take(&log, start + 5000000, false, &delta, &total));

    for(unsigned i = 0; i < 22; ++i)
        chiaki_takion_av_drop_log_record(&log);
    assert(!chiaki_takion_av_drop_log_take(&log, start + 5000001, false, &delta, &total));
    assert(!chiaki_takion_av_drop_log_take(&log, start + 4999999, false, &delta, &total));
    assert(chiaki_takion_av_drop_log_take(&log, start + 10000000, false, &delta, &total));
    assert(delta == 22 && total == 11563);

    // A short final interval and teardown drops must not disappear.
    chiaki_takion_av_drop_log_record(&log);
    chiaki_takion_av_drop_log_record(&log);
    assert(chiaki_takion_av_drop_log_take(&log, start + 10000001, true, &delta, &total));
    assert(delta == 2 && total == 11565);
    assert(log.reported == log.total);
    // If there were no additional teardown drops, the final delta is zero.
    assert(chiaki_takion_av_drop_log_take(&log, start + 10000001, true, &delta, &total));
    assert(delta == 0 && total == 11565);

    // Replay the observed session-sized workload and verify exact aggregation.
    chiaki_takion_av_drop_log_init(&log, 0);
    uint64_t reports = 0, sum = 0, last_report = 0;
    const uint64_t duration_us = UINT64_C(522000000);
    const uint64_t drops = 11541;
    for(uint64_t i = 1; i <= drops; ++i)
    {
        uint64_t now = i * duration_us / drops;
        chiaki_takion_av_drop_log_record(&log);
        if(chiaki_takion_av_drop_log_take(&log, now, false, &delta, &total))
        {
            assert(now - last_report >= CHIAKI_TAKION_AV_DROP_LOG_INTERVAL_US);
            ++reports;
            sum += delta;
            assert(sum == total && total == i);
            last_report = now;
        }
    }
    assert(chiaki_takion_av_drop_log_take(&log, duration_us, true, &delta, &total));
    sum += delta;
    assert(sum == drops && total == drops);
    assert(reports <= duration_us / CHIAKI_TAKION_AV_DROP_LOG_INTERVAL_US);
    printf("Session replay: %llu drops, %llu periodic summaries plus final\n",
        (unsigned long long)total, (unsigned long long)reports);

    // A counter larger than 32 bits must retain its exact delta.
    chiaki_takion_av_drop_log_init(&log, 0);
    log.total = UINT64_C(4294967296);
    chiaki_takion_av_drop_log_record(&log);
    assert(chiaki_takion_av_drop_log_take(&log, 5000000, false, &delta, &total));
    assert(delta == UINT64_C(4294967297) && total == delta);
    chiaki_takion_av_drop_log_init(&log, 123);
    assert(log.total == 0 && log.reported == 0 && log.last_report_us == 123);
    puts("Takion AV drop aggregation: PASS");
    return 0;
}
