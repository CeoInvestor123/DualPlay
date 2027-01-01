// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
// Link the real decoder against a deliberately stalled MediaCodec.
#include <assert.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <media/NdkMediaCodec.h>
#include "audio-decoder.h"

struct AMediaCodec { uint8_t input[1500]; };
struct AMediaFormat { int unused; };
static atomic_bool configured, hold_codec, entered_codec, rx_returned;
static atomic_uint input_submissions;
static pthread_t caller;

AMediaCodec *AMediaCodec_createDecoderByType(const char *mime) { (void)mime; return calloc(1, sizeof(AMediaCodec)); }
media_status_t AMediaCodec_configure(AMediaCodec *c, AMediaFormat *f, ANativeWindow *w, void *crypto, uint32_t flags)
{ (void)c; (void)f; (void)w; (void)crypto; (void)flags; return AMEDIA_OK; }
media_status_t AMediaCodec_start(AMediaCodec *c) { (void)c; return AMEDIA_OK; }
media_status_t AMediaCodec_stop(AMediaCodec *c) { (void)c; return AMEDIA_OK; }
media_status_t AMediaCodec_delete(AMediaCodec *c) { free(c); return AMEDIA_OK; }
AMediaFormat *AMediaFormat_new(void) { return calloc(1, sizeof(AMediaFormat)); }
void AMediaFormat_delete(AMediaFormat *f) { free(f); }
void AMediaFormat_setString(AMediaFormat *f, const char *k, const char *v) { (void)f; (void)k; (void)v; }
void AMediaFormat_setInt32(AMediaFormat *f, const char *k, int32_t v) { (void)f; (void)k; (void)v; }
ssize_t AMediaCodec_dequeueInputBuffer(AMediaCodec *c, int64_t timeout_us)
{
    (void)c; (void)timeout_us;
    if(atomic_load(&hold_codec)) {
        assert(!pthread_equal(pthread_self(), caller));
        atomic_store(&entered_codec, true);
        while(atomic_load(&hold_codec)) usleep(1000);
    }
    return 0;
}
uint8_t *AMediaCodec_getInputBuffer(AMediaCodec *c, size_t idx, size_t *size)
{ (void)idx; *size = sizeof(c->input); return c->input; }
media_status_t AMediaCodec_queueInputBuffer(AMediaCodec *c, size_t idx, int32_t off, size_t size, uint64_t time, uint32_t flags)
{ (void)c; (void)idx; (void)off; (void)size; (void)time; (void)flags; atomic_fetch_add(&input_submissions,1); return AMEDIA_OK; }
ssize_t AMediaCodec_dequeueOutputBuffer(AMediaCodec *c, AMediaCodecBufferInfo *info, int64_t timeout_us)
{ (void)c; (void)info; (void)timeout_us; usleep(1000); return AMEDIACODEC_INFO_TRY_AGAIN_LATER; }
uint8_t *AMediaCodec_getOutputBuffer(AMediaCodec *c, size_t idx, size_t *size)
{ (void)c; (void)idx; *size=0; return NULL; }
media_status_t AMediaCodec_releaseOutputBuffer(AMediaCodec *c, size_t idx, bool render)
{ (void)c; (void)idx; (void)render; return AMEDIA_OK; }
static void settings(uint32_t channels, uint32_t rate, void *user)
{ (void)user; assert(channels==2 && rate==48000); atomic_store(&configured,true); }

static void wait_flag(atomic_bool *flag)
{
    for(int i=0; i<2000 && !atomic_load(flag); ++i) usleep(1000);
    assert(atomic_load(flag));
}
static void *burst(void *user)
{
    ChiakiAudioSink *sink=user;
    uint8_t bytes[100]={0};
    for(int i=0;i<12;i++) sink->frame_cb(bytes,sizeof(bytes),sink->user);
    atomic_store(&rx_returned,true);
    return NULL;
}
int main(void)
{
    caller=pthread_self();
    AndroidChiakiAudioDecoder decoder={0};
    assert(android_chiaki_audio_decoder_init(&decoder,NULL)==CHIAKI_ERR_SUCCESS);
    android_chiaki_audio_decoder_set_async(&decoder,true);
    android_chiaki_audio_decoder_set_cb(&decoder,settings,NULL,NULL);
    ChiakiAudioSink sink;
    android_chiaki_audio_decoder_get_sink(&decoder,&sink);
    ChiakiAudioHeader header={.channels=2,.bits=16,.rate=48000,.frame_size=480};
    sink.header_cb(&header,sink.user);
    wait_flag(&configured);
    assert(atomic_load(&input_submissions)==3); // config is before frames
    atomic_store(&hold_codec,true);
    uint8_t bytes[100]={0};
    sink.frame_cb(bytes,sizeof(bytes),sink.user);
    wait_flag(&entered_codec);
    pthread_t rx;
    assert(pthread_create(&rx,NULL,burst,&sink)==0);
    wait_flag(&rx_returned); // codec remains stalled; RX must return independently
    pthread_join(rx,NULL);
    chiaki_mutex_lock(&decoder.input_mutex);
    assert(decoder.input_queue.count==4 && decoder.input_queue.overflow==8);
    chiaki_mutex_unlock(&decoder.input_mutex);
    atomic_store(&hold_codec,false);
    android_chiaki_audio_decoder_fini(&decoder);
    // Away keeps its original synchronous setup and input submission.
    atomic_store(&configured,false);
    atomic_store(&input_submissions,0);
    AndroidChiakiAudioDecoder away={0};
    assert(android_chiaki_audio_decoder_init(&away,NULL)==CHIAKI_ERR_SUCCESS);
    android_chiaki_audio_decoder_set_async(&away,false);
    android_chiaki_audio_decoder_set_cb(&away,settings,NULL,NULL);
    android_chiaki_audio_decoder_get_sink(&away,&sink);
    sink.header_cb(&header,sink.user);
    assert(atomic_load(&configured) && atomic_load(&input_submissions)==3);
    sink.frame_cb(bytes,sizeof(bytes),sink.user);
    assert(atomic_load(&input_submissions)==4);
    android_chiaki_audio_decoder_fini(&away);
    AndroidChiakiAudioDecoder unused={0};
    assert(android_chiaki_audio_decoder_init(&unused,NULL)==CHIAKI_ERR_SUCCESS);
    android_chiaki_audio_decoder_fini(&unused);
    puts("Local audio sink remains responsive while MediaCodec stalls; ordered config, bounded backlog, Away and shutdown passed");
}
