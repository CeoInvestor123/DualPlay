#ifndef STUB_NMC_H
#define STUB_NMC_H
#include <stdint.h>
#include <stddef.h>
#include <stdbool.h>
#include <sys/types.h>
#include <android/native_window_jni.h>
#include <media/NdkMediaFormat.h>
typedef struct AMediaCodec AMediaCodec;
typedef int media_status_t;
#define AMEDIA_OK 0
#define AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG 2
#define AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM 4
#define AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED (-2)
#define AMEDIACODEC_INFO_TRY_AGAIN_LATER (-1)
#define AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED (-3)
typedef struct { int32_t offset; int32_t size; int64_t presentationTimeUs; uint32_t flags; } AMediaCodecBufferInfo;
AMediaCodec *AMediaCodec_createDecoderByType(const char *mime);
AMediaCodec *AMediaCodec_createCodecByName(const char *name);
media_status_t AMediaCodec_setParameters(AMediaCodec *c, const AMediaFormat *params);
media_status_t AMediaCodec_getName(AMediaCodec *c, char **name);
void AMediaCodec_releaseName(AMediaCodec *c, char *name);
media_status_t AMediaCodec_configure(AMediaCodec *c, AMediaFormat *f, ANativeWindow *w, void *crypto, uint32_t flags);
media_status_t AMediaCodec_start(AMediaCodec *c);
media_status_t AMediaCodec_stop(AMediaCodec *c);
media_status_t AMediaCodec_delete(AMediaCodec *c);
media_status_t AMediaCodec_setOutputSurface(AMediaCodec *c, ANativeWindow *w);
ssize_t AMediaCodec_dequeueInputBuffer(AMediaCodec *c, int64_t timeoutUs);
uint8_t *AMediaCodec_getInputBuffer(AMediaCodec *c, size_t idx, size_t *out_size);
media_status_t AMediaCodec_queueInputBuffer(AMediaCodec *c, size_t idx, int32_t off, size_t size, uint64_t time, uint32_t flags);
ssize_t AMediaCodec_dequeueOutputBuffer(AMediaCodec *c, AMediaCodecBufferInfo *info, int64_t timeoutUs);
media_status_t AMediaCodec_releaseOutputBuffer(AMediaCodec *c, size_t idx, bool render);
AMediaFormat *AMediaCodec_getOutputFormat(AMediaCodec *c);
uint8_t *AMediaCodec_getOutputBuffer(AMediaCodec *c, size_t idx, size_t *out_size);
#endif
