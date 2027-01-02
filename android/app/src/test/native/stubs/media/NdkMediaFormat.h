#ifndef STUB_NMF_H
#define STUB_NMF_H
#include <stdint.h>
#include <stdbool.h>
typedef struct AMediaFormat AMediaFormat;
#define AMEDIAFORMAT_KEY_MIME "mime"
#define AMEDIAFORMAT_KEY_CHANNEL_COUNT "channel-count"
#define AMEDIAFORMAT_KEY_SAMPLE_RATE "sample-rate"
#define AMEDIAFORMAT_KEY_WIDTH "width"
#define AMEDIAFORMAT_KEY_HEIGHT "height"
AMediaFormat *AMediaFormat_new(void);
void AMediaFormat_delete(AMediaFormat *f);
void AMediaFormat_setString(AMediaFormat *f, const char *k, const char *v);
void AMediaFormat_setInt32(AMediaFormat *f, const char *k, int32_t v);
void AMediaFormat_setBuffer(AMediaFormat *f, const char *k, const void *data, size_t size);
bool AMediaFormat_getInt32(AMediaFormat *f, const char *k, int32_t *v);
#endif
