// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
#ifndef CHIAKI_TAKION_AV_DROP_LOG_H
#define CHIAKI_TAKION_AV_DROP_LOG_H

#include <stdbool.h>
#include <stdint.h>

#define CHIAKI_TAKION_AV_DROP_LOG_INTERVAL_US UINT64_C(5000000)

// Receive-thread owned. The callback records one queue discard without
// formatting, clock reads, locking or I/O. These are not wire-loss counts.
typedef struct chiaki_takion_av_drop_log_t
{
    uint64_t total;
    uint64_t reported;
    uint64_t last_report_us;
} ChiakiTakionAvDropLog;

static inline void chiaki_takion_av_drop_log_init(ChiakiTakionAvDropLog *log, uint64_t now_us)
{
    log->total = 0;
    log->reported = 0;
    log->last_report_us = now_us;
}

static inline void chiaki_takion_av_drop_log_record(ChiakiTakionAvDropLog *log)
{
    ++log->total;
}

// Active-stream summaries are rate-limited. The final report includes any
// remaining drops (including queue cleanup), even inside the last interval.
static inline bool chiaki_takion_av_drop_log_take(ChiakiTakionAvDropLog *log,
        uint64_t now_us, bool final, uint64_t *delta, uint64_t *total)
{
    if(!log->total)
        return false;
    if(!final && (log->total == log->reported || now_us < log->last_report_us ||
            now_us - log->last_report_us < CHIAKI_TAKION_AV_DROP_LOG_INTERVAL_US))
        return false;

    *delta = log->total - log->reported;
    *total = log->total;
    log->reported = log->total;
    log->last_report_us = now_us;
    return true;
}

#endif
