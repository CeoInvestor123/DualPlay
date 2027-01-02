// DUALPLAY: host test that a recreated AMediaCodec is primed with cached HEVC VPS/SPS/PPS.
// Amlogic c2.amlogic.hevc.decoder accepts IDR input without parameter sets and then outputs 0 frames.
#include "video-decoder.h"
#include <media/NdkMediaCodec.h>
#include <chiaki/log.h>
#include <chiaki/time.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <pthread.h>

struct AMediaCodec { int started; };
struct ANativeWindow { int dummy; };
struct AMediaFormat { int has_csd0; size_t csd0_size; };

static int g_failures;
static int g_block_input;
static int g_stall_next;
static int g_in_stall;
static pthread_t g_test_thread;
static unsigned char g_input[8192];
static uint8_t g_queued[128][8192];
static size_t g_queued_size[128];
static uint32_t g_queued_flags[128];
static int g_queued_count;
static int g_csd0_on_configure;
static size_t g_csd0_size;
static int g_codecs, g_deleted;

#define FAIL(...) do { fprintf(stderr, "FAIL: " __VA_ARGS__); fprintf(stderr, "\n"); g_failures++; } while(0)

ANativeWindow *ANativeWindow_fromSurface(JNIEnv *e, jobject s) { (void)e; (void)s; return calloc(1, sizeof(ANativeWindow)); }
void ANativeWindow_release(ANativeWindow *w) { free(w); }
AMediaFormat *AMediaFormat_new(void) { return calloc(1, sizeof(AMediaFormat)); }
void AMediaFormat_delete(AMediaFormat *f) { free(f); }
void AMediaFormat_setString(AMediaFormat *f, const char *k, const char *v) { (void)f; (void)k; (void)v; }
void AMediaFormat_setInt32(AMediaFormat *f, const char *k, int32_t v) { (void)f; (void)k; (void)v; }
void AMediaFormat_setBuffer(AMediaFormat *f, const char *k, const void *data, size_t size)
{
	(void)data;
	if(k && strcmp(k, "csd-0") == 0)
	{
		f->has_csd0 = 1;
		f->csd0_size = size;
	}
}
bool AMediaFormat_getInt32(AMediaFormat *f, const char *k, int32_t *v) { (void)f; (void)k; (void)v; return false; }
AMediaCodec *AMediaCodec_createDecoderByType(const char *m) { (void)m; g_codecs++; return calloc(1, sizeof(AMediaCodec)); }
AMediaCodec *AMediaCodec_createCodecByName(const char *name) { (void)name; return NULL; }
media_status_t AMediaCodec_setParameters(AMediaCodec *c, const AMediaFormat *params) { (void)c; (void)params; return 0; }
media_status_t AMediaCodec_getName(AMediaCodec *c, char **n) { (void)c; *n = NULL; return -1; }
void AMediaCodec_releaseName(AMediaCodec *c, char *n) { (void)c; (void)n; }
media_status_t AMediaCodec_configure(AMediaCodec *c, AMediaFormat *f, ANativeWindow *w, void *x, uint32_t fl)
{
	(void)c; (void)w; (void)x; (void)fl;
	if(f && f->has_csd0)
	{
		g_csd0_on_configure++;
		g_csd0_size = f->csd0_size;
	}
	return 0;
}
media_status_t AMediaCodec_start(AMediaCodec *c) { c->started = 1; return 0; }
media_status_t AMediaCodec_setOutputSurface(AMediaCodec *c, ANativeWindow *w) { (void)c; (void)w; return 0; }
media_status_t AMediaCodec_stop(AMediaCodec *c) { c->started = 0; return 0; }
media_status_t AMediaCodec_delete(AMediaCodec *c) { g_deleted++; free(c); return 0; }
ssize_t AMediaCodec_dequeueInputBuffer(AMediaCodec *c, int64_t t) { (void)c; (void)t; int mode = __atomic_load_n(&g_block_input, __ATOMIC_RELAXED); return (mode == 1 || (mode == 2 && !pthread_equal(pthread_self(), g_test_thread))) ? -1 : 0; }
uint8_t *AMediaCodec_getInputBuffer(AMediaCodec *c, size_t i, size_t *sz) { (void)c; (void)i; *sz = sizeof(g_input); return g_input; }
media_status_t AMediaCodec_queueInputBuffer(AMediaCodec *c, size_t i, int32_t o, size_t s, uint64_t t, uint32_t f)
{
	(void)c; (void)i; (void)o; (void)t;
	if(__atomic_exchange_n(&g_stall_next, 0, __ATOMIC_ACQ_REL)) {
        __atomic_store_n(&g_in_stall, 1, __ATOMIC_RELEASE);
        usleep(100000);
        __atomic_store_n(&g_in_stall, 0, __ATOMIC_RELEASE);
    }
    if(g_queued_count < 128 && s <= sizeof(g_queued[0]))
	{
		memcpy(g_queued[g_queued_count], g_input, s);
		g_queued_size[g_queued_count] = s;
		g_queued_flags[g_queued_count] = f;
		g_queued_count++;
	}
	return 0;
}
ssize_t AMediaCodec_dequeueOutputBuffer(AMediaCodec *c, AMediaCodecBufferInfo *info, int64_t t)
{
	(void)c; (void)info; (void)t;
	usleep(200);
	return AMEDIACODEC_INFO_TRY_AGAIN_LATER;
}
media_status_t AMediaCodec_releaseOutputBuffer(AMediaCodec *c, size_t i, bool r) { (void)c; (void)i; (void)r; return 0; }
AMediaFormat *AMediaCodec_getOutputFormat(AMediaCodec *c) { (void)c; return NULL; }

const char *chiaki_codec_name(ChiakiCodec c) { (void)c; return "stub"; }

static void quiet_log(ChiakiLogLevel l, const char *msg, void *u) { (void)l; (void)msg; (void)u; }

// Minimal Annex-B HEVC VPS/SPS/PPS (nal_unit_type 32/33/34) plus a dummy IDR (type 19).
static const uint8_t k_header[] = {
	0x00, 0x00, 0x00, 0x01, 0x40, 0x01, 0x0c, 0x01,
	0x00, 0x00, 0x00, 0x01, 0x42, 0x01, 0x01, 0x60,
	0x00, 0x00, 0x00, 0x01, 0x44, 0x01, 0xc0, 0xf3
};
static const uint8_t k_idr[] = {
	0x00, 0x00, 0x00, 0x01, 0x26, 0x01, 0xaa, 0xbb, 0xcc
};

static bool wait_fifo_empty(AndroidChiakiVideoDecoder *d)
{
    for(int i=0;i<500;i++) {
        chiaki_mutex_lock(&d->pending_mutex);
        bool done = d->pending_input_count == 0;
        chiaki_mutex_unlock(&d->pending_mutex);
        if(done) return true;
        usleep(1000);
    }
    return false;
}
int main(void)
{
	ChiakiLog log;
	AndroidChiakiVideoDecoder dec;
	chiaki_log_init(&log, 0, quiet_log, NULL);
	if(android_chiaki_video_decoder_init(&dec, &log, 1920, 1080, CHIAKI_CODEC_H265, 60) != CHIAKI_ERR_SUCCESS)
		return 2;

	android_chiaki_video_decoder_set_surface(&dec, NULL, (jobject)1);
	if(!android_chiaki_video_decoder_has_codec(&dec))
		FAIL("decoder missing after first attach");
	if(g_csd0_on_configure != 0)
		FAIL("first configure should not invent codec config");

	if(!android_chiaki_video_decoder_video_sample((uint8_t *)k_header, sizeof(k_header), 0, false, &dec))
		FAIL("profile header sample rejected");
	if(dec.codec_config_size != sizeof(k_header) || memcmp(dec.codec_config, k_header, sizeof(k_header)) != 0)
		FAIL("profile header was not cached");

	if(!wait_fifo_empty(&dec)) FAIL("initial header did not drain");
    int queued_after_header = g_queued_count;
	android_chiaki_video_decoder_set_surface(&dec, NULL, NULL); // Home / surfaceDestroyed
	if(android_chiaki_video_decoder_has_codec(&dec))
		FAIL("codec still present after detach");
	if(dec.codec_config_size != sizeof(k_header))
		FAIL("cached codec config was lost on detach");

	// Header can also arrive while the surface is gone; keep the latest copy.
	android_chiaki_video_decoder_video_sample((uint8_t *)k_header, sizeof(k_header), 0, false, &dec);

	g_queued_count = 0;
	g_csd0_on_configure = 0;
	android_chiaki_video_decoder_set_surface(&dec, NULL, (jobject)1); // surfaceCreated
	if(!android_chiaki_video_decoder_has_codec(&dec))
		FAIL("decoder missing after resume attach");
	if(g_csd0_on_configure < 1 || g_csd0_size != sizeof(k_header))
		FAIL("recreated decoder was not configured with cached csd-0");
	if(g_queued_count < 1)
		FAIL("cached codec config was not replayed after decoder recreation");
	if(g_queued_flags[0] != AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG)
		FAIL("replayed header was not flagged CODEC_CONFIG (flags=%u)", g_queued_flags[0]);
	if(g_queued_size[0] != sizeof(k_header) || memcmp(g_queued[0], k_header, sizeof(k_header)) != 0)
		FAIL("replayed codec config bytes differ from the cached header");

	int queued_before_idr = g_queued_count;
	if(!android_chiaki_video_decoder_video_sample((uint8_t *)k_idr, sizeof(k_idr), 0, false, &dec))
		FAIL("recovery IDR rejected");
	if(!wait_fifo_empty(&dec)) FAIL("recovery IDR did not drain");
	if(g_queued_count != queued_before_idr + 2)
		FAIL("recovery IDR was not preceded by cached codec config (queued %d -> %d)", queued_before_idr, g_queued_count);
	if(g_queued_flags[queued_before_idr] != AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG)
		FAIL("picture after resume was not preceded by CODEC_CONFIG");
	if(g_queued_size[queued_before_idr] != sizeof(k_header) || memcmp(g_queued[queued_before_idr], k_header, sizeof(k_header)) != 0)
		FAIL("codec config immediately before the recovery IDR does not match the cache");
	if(g_queued_flags[queued_before_idr + 1] & AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG)
		FAIL("IDR was incorrectly flagged as codec config");
	if(g_queued_size[queued_before_idr + 1] != sizeof(k_idr) || memcmp(g_queued[queued_before_idr + 1], k_idr, sizeof(k_idr)) != 0)
		FAIL("recovery IDR bytes were altered");

	// FSR direct fallback: detach and recreate without another profile-header sample.
	android_chiaki_video_decoder_set_surface(&dec, NULL, NULL);
	g_queued_count = 0;
	g_csd0_on_configure = 0;
	android_chiaki_video_decoder_set_surface(&dec, NULL, (jobject)1);
	if(g_csd0_on_configure < 1 || g_csd0_size != sizeof(k_header))
		FAIL("FSR fallback decoder was not configured with cached csd-0");
	if(g_queued_count < 1 || g_queued_flags[0] != AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG)
		FAIL("FSR fallback did not replay cached codec config at codec start");
	int before_fsr_idr = g_queued_count;
	if(!android_chiaki_video_decoder_video_sample((uint8_t *)k_idr, sizeof(k_idr), 0, false, &dec))
		FAIL("FSR recovery IDR rejected");
	if(!wait_fifo_empty(&dec)) FAIL("FSR IDR did not drain");
	if(g_queued_count != before_fsr_idr + 2)
		FAIL("FSR recovery IDR was not preceded by cached codec config");
	if(g_queued_flags[before_fsr_idr] != AMEDIACODEC_BUFFER_FLAG_CODEC_CONFIG
		|| memcmp(g_queued[before_fsr_idr], k_header, sizeof(k_header)) != 0)
		FAIL("FSR path did not place the cached header immediately before the IDR");

	// Backpressure must never let more recent frames bypass queued references.
	const uint8_t older[] = {0,0,0,1,0x02,1,0xA1};
	const uint8_t newer[] = {0,0,0,1,0x02,1,0xB2};
	g_test_thread = pthread_self();
	__atomic_store_n(&g_block_input, 1, __ATOMIC_RELAXED);
	int before_fifo = g_queued_count;
	if(!android_chiaki_video_decoder_video_sample((uint8_t*)older, sizeof(older), 0, false, &dec)) FAIL("older FIFO frame rejected");
	__atomic_store_n(&g_block_input, 2, __ATOMIC_RELAXED); // direct path has a buffer, worker does not
	if(!android_chiaki_video_decoder_video_sample((uint8_t*)newer, sizeof(newer), 0, false, &dec)) FAIL("newer FIFO frame rejected");
	if(g_queued_count != before_fifo) FAIL("newer frame bypassed pending FIFO");
	__atomic_store_n(&g_block_input, 0, __ATOMIC_RELAXED);
	for(int i=0;i<100;i++) {
		chiaki_mutex_lock(&dec.pending_mutex);
		bool done = dec.pending_input_count == 0;
		chiaki_mutex_unlock(&dec.pending_mutex);
		if(done) break;
		usleep(1000);
	}
	chiaki_mutex_lock(&dec.codec_mutex);
	if(g_queued_count != before_fifo+2 || memcmp(g_queued[before_fifo], older, sizeof(older)) ||
		memcmp(g_queued[before_fifo+1], newer, sizeof(newer))) FAIL("pending FIFO order incorrect");
	chiaki_mutex_unlock(&dec.codec_mutex);

	// Codec worker can stall for 100ms, but RX admission still happens during it.
    __atomic_store_n(&g_stall_next, 1, __ATOMIC_RELEASE);
    if(!android_chiaki_video_decoder_video_sample((uint8_t*)older, sizeof(older), 0, false, &dec)) FAIL("stall setup failed");
    for(int i=0;i<100 && !__atomic_load_n(&g_in_stall, __ATOMIC_ACQUIRE);i++) usleep(1000);
    if(!__atomic_load_n(&g_in_stall, __ATOMIC_ACQUIRE)) FAIL("codec stall did not start");
    if(!android_chiaki_video_decoder_video_sample((uint8_t*)newer, sizeof(newer), 0, false, &dec)) FAIL("RX admission during vendor call failed");
    if(!__atomic_load_n(&g_in_stall, __ATOMIC_ACQUIRE)) FAIL("RX waited for stalled vendor call");
    if(!wait_fifo_empty(&dec)) FAIL("stall queue did not drain");

    // Model a codec that has already released a picture (the host stub has no real output).
	chiaki_mutex_lock(&dec.codec_mutex);
	dec.last_release_us = chiaki_time_now_monotonic_us();
	__atomic_store_n(&dec.frames_surface_released, 1, __ATOMIC_RELAXED);
	__atomic_store_n(&dec.codec_picture_released, true, __ATOMIC_RELEASE);
    chiaki_mutex_lock(&dec.pending_mutex);
    dec.first_input_us = dec.last_release_us - 415000u;
    chiaki_mutex_unlock(&dec.pending_mutex);
	chiaki_mutex_unlock(&dec.codec_mutex);
    __atomic_store_n(&g_block_input, 1, __ATOMIC_RELAXED);
    for(int n = 0; n < 12; n++)
        if(!android_chiaki_video_decoder_video_sample((uint8_t *)newer, sizeof(newer), 0, false, &dec))
            FAIL("415 ms post-first-picture 12-unit startup burst rejected");
    __atomic_store_n(&g_block_input, 0, __ATOMIC_RELAXED);
    for(int i = 0; i < 200; i++) {
        chiaki_mutex_lock(&dec.pending_mutex);
        bool done = dec.pending_input_count == 0;
        chiaki_mutex_unlock(&dec.pending_mutex);
        if(done) break;
        usleep(1000);
    }
    chiaki_mutex_lock(&dec.pending_mutex);
    if(dec.pending_input_count) FAIL("startup burst did not drain");
    dec.first_input_us = chiaki_time_now_monotonic_us() - 1100000u;
    chiaki_mutex_unlock(&dec.pending_mutex);
	// Game relaunch recreates the codec while a previous pending queue may still exist.
	// Detach must drop that queue, and a full queue must refuse new frames instead of writing past the array.
	__atomic_store_n(&g_block_input, 1, __ATOMIC_RELAXED);
    for(int n = 0; n < 12; n++) {
        if(!android_chiaki_video_decoder_video_sample((uint8_t *)newer, sizeof(newer), 0, false, &dec))
            FAIL("short steady-state burst rejected at %d", n);
    }
    chiaki_mutex_lock(&dec.pending_mutex);
    if(dec.pending_input_count != 12)
        FAIL("short burst did not preserve encoded references (%u)", dec.pending_input_count);
    dec.pending_input_arrival_us[0] = chiaki_time_now_monotonic_us() - 20000u;
    chiaki_mutex_unlock(&dec.pending_mutex);
    for(int n = 0; n < 4; n++) {
        if(!android_chiaki_video_decoder_video_sample((uint8_t *)newer, sizeof(newer), 0, false, &dec))
            FAIL("20ms backlog rejected before bounded capacity");
    }
    if(android_chiaki_video_decoder_video_sample((uint8_t *)newer, sizeof(newer), 0, false, &dec))
        FAIL("pending queue exceeded 16 slots");
    chiaki_mutex_lock(&dec.pending_mutex);
    if(dec.pending_input_count != 16) FAIL("full transient queue count mismatch");
    dec.pending_input_arrival_us[0] = chiaki_time_now_monotonic_us() - 160000u;
    chiaki_mutex_unlock(&dec.pending_mutex);
    if(android_chiaki_video_decoder_video_sample((uint8_t *)newer, sizeof(newer), 0, false, &dec))
        FAIL("sustained backlog exceeded limit");
    android_chiaki_video_decoder_set_surface(&dec, NULL, NULL);
	chiaki_mutex_lock(&dec.pending_mutex);
	if(dec.pending_input_count != 0)
		FAIL("decoder detach left %u pending inputs", dec.pending_input_count);
	chiaki_mutex_unlock(&dec.pending_mutex);
	android_chiaki_video_decoder_set_surface(&dec, NULL, (jobject)1);
	if(!android_chiaki_video_decoder_has_codec(&dec))
		FAIL("decoder missing after relaunch attach");
	__atomic_store_n(&g_block_input, 1, __ATOMIC_RELAXED);
	// The prior codec rendered a picture; its session counter is intentionally retained.
	if(__atomic_load_n(&dec.frames_surface_released, __ATOMIC_RELAXED) != 1 ||
		__atomic_load_n(&dec.codec_picture_released, __ATOMIC_ACQUIRE))
		FAIL("relaunch did not reset per-codec picture state independently of session stats");
	for(int n = 0; n < 23; n++)
		if(!android_chiaki_video_decoder_video_sample((uint8_t *)newer, sizeof(newer), 0, false, &dec))
			FAIL("cold relaunch rejected input %d before 24-slot bound (including cached config)", n);
	if(android_chiaki_video_decoder_video_sample((uint8_t *)newer, sizeof(newer), 0, false, &dec))
		FAIL("cold relaunch exceeded 24 slots");
	chiaki_mutex_lock(&dec.pending_mutex);
	if(dec.pending_input_count != 24)
		FAIL("cold relaunch queue count %u, expected 24", dec.pending_input_count);
	chiaki_mutex_unlock(&dec.pending_mutex);
	__atomic_store_n(&g_block_input, 0, __ATOMIC_RELAXED);

	android_chiaki_video_decoder_fini(&dec);
	if(g_codecs != g_deleted)
		FAIL("codec leak: created %d deleted %d", g_codecs, g_deleted);
	(void)queued_after_header;
	puts(g_failures ? "RESULT: FAILED" : "RESULT: OK");
	return g_failures ? 1 : 0;
}
