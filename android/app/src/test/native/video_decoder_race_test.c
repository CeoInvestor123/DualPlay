// NIXANI v42: host-side regression test for the pause crash (SIGABRT in ~MediaCodec from set_surface(NULL)).
// Builds video-decoder.c against a fake NDK media codec that fails loudly when the codec is used while / after it is deleted, then
// hammers set_surface(NULL)/set_surface(window) on one thread while another keeps feeding video samples (what the network thread does).
// Run: ./run.sh   (gcc with AddressSanitizer; no Android device)
#include "video-decoder.h"
#include <media/NdkMediaCodec.h>
#include <chiaki/log.h>
#include <chiaki/time.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <pthread.h>

struct AMediaCodec { atomic_int busy; atomic_int stopped; atomic_int deleted; };
struct ANativeWindow { int dummy; };
struct AMediaFormat { int dummy; };
static atomic_int g_failures, g_codecs, g_deleted, g_windows, g_output_calls, g_rendered, g_swaps;
static unsigned char g_buf[4096];
static atomic_int g_named_attempts, g_runtime_params;

#define FAIL(...) do { fprintf(stderr, "FAIL: " __VA_ARGS__); fprintf(stderr, "\n"); atomic_fetch_add(&g_failures, 1); } while(0)
#define ENTER(c) do { if(atomic_fetch_add(&(c)->busy, 1) != 0) FAIL("%s overlaps another codec operation", __func__); if(atomic_load(&(c)->stopped)) FAIL("%s on stopped codec", __func__); if(atomic_load(&(c)->deleted)) FAIL("%s on a deleted codec", __func__); } while(0)
#define LEAVE(c) atomic_fetch_sub(&(c)->busy, 1)

ANativeWindow *ANativeWindow_fromSurface(JNIEnv *e, jobject s) { (void)e; (void)s; atomic_fetch_add(&g_windows, 1); return calloc(1, sizeof(ANativeWindow)); }
void ANativeWindow_release(ANativeWindow *w) { atomic_fetch_sub(&g_windows, 1); free(w); }
AMediaFormat *AMediaFormat_new(void) { return calloc(1, sizeof(AMediaFormat)); }
void AMediaFormat_delete(AMediaFormat *f) { free(f); }
void AMediaFormat_setString(AMediaFormat *f, const char *k, const char *v) { (void)f; (void)k; (void)v; }
void AMediaFormat_setInt32(AMediaFormat *f, const char *k, int32_t v) { (void)f; (void)k; (void)v; }
void AMediaFormat_setBuffer(AMediaFormat *f, const char *k, const void *data, size_t size) { (void)f; (void)k; (void)data; (void)size; }
bool AMediaFormat_getInt32(AMediaFormat *f, const char *k, int32_t *v) { (void)f; (void)k; (void)v; return false; }
AMediaCodec *AMediaCodec_createDecoderByType(const char *m) { (void)m; atomic_fetch_add(&g_codecs, 1); return calloc(1, sizeof(AMediaCodec)); }
AMediaCodec *AMediaCodec_createCodecByName(const char *name) {
	if(strcmp(name, "c2.qti.hevc.decoder.low_latency") && strcmp(name, "c2.exynos.hevc.decoder") && strcmp(name, "c2.qti.avc.decoder.low_latency") && strcmp(name, "c2.exynos.h264.decoder")) FAIL("unexpected preferred decoder %s", name);
	// Alternate between present and absent to cover platform fallback.
	if(atomic_fetch_add(&g_named_attempts, 1) % 2 == 0) return NULL;
	return AMediaCodec_createDecoderByType(name);
}
media_status_t AMediaCodec_setParameters(AMediaCodec *c, const AMediaFormat *params) { (void)params; ENTER(c); atomic_fetch_add(&g_runtime_params, 1); LEAVE(c); return 0; }
media_status_t AMediaCodec_getName(AMediaCodec *c, char **n) { (void)c; *n = NULL; return -1; }
void AMediaCodec_releaseName(AMediaCodec *c, char *n) { (void)c; (void)n; }
media_status_t AMediaCodec_configure(AMediaCodec *c, AMediaFormat *f, ANativeWindow *w, void *x, uint32_t fl) { (void)c; (void)f; (void)w; (void)x; (void)fl; return 0; }
media_status_t AMediaCodec_start(AMediaCodec *c) { (void)c; return 0; }
media_status_t AMediaCodec_setOutputSurface(AMediaCodec *c, ANativeWindow *w) { ENTER(c); (void)w; atomic_fetch_add(&g_swaps, 1); LEAVE(c); return 0; }
media_status_t AMediaCodec_stop(AMediaCodec *c) { ENTER(c); usleep(500); atomic_store(&c->stopped, 1); LEAVE(c); return 0; }
media_status_t AMediaCodec_delete(AMediaCodec *c)
{
	if(atomic_load(&c->busy)) FAIL("codec deleted while another thread is inside a call on it");
	atomic_store(&c->deleted, 1);
	atomic_fetch_add(&g_deleted, 1);
	free(c); // AddressSanitizer flags any later use (and a second delete)
	return 0;
}
static atomic_int g_input_calls, g_input_retries;
ssize_t AMediaCodec_dequeueInputBuffer(AMediaCodec *c, int64_t t) { if(t != 0) FAIL("blocking input dequeue"); ENTER(c); usleep(200); int call = atomic_fetch_add(&g_input_calls, 1); ssize_t r = atomic_load(&c->stopped) || call % 3 == 0 ? -1 : 0; if(r < 0) atomic_fetch_add(&g_input_retries, 1); LEAVE(c); return r; }
uint8_t *AMediaCodec_getInputBuffer(AMediaCodec *c, size_t i, size_t *sz) { (void)i; ENTER(c); *sz = sizeof(g_buf); LEAVE(c); return g_buf; }
media_status_t AMediaCodec_queueInputBuffer(AMediaCodec *c, size_t i, int32_t o, size_t s, uint64_t t, uint32_t f) { (void)i; (void)o; (void)s; (void)t; (void)f; ENTER(c); usleep(100); LEAVE(c); return 0; }
ssize_t AMediaCodec_dequeueOutputBuffer(AMediaCodec *c, AMediaCodecBufferInfo *info, int64_t t) { (void)t; ENTER(c); usleep(300); int n = atomic_fetch_add(&g_output_calls, 1); ssize_t r = AMEDIACODEC_INFO_TRY_AGAIN_LATER; if(n % 3 == 0) { memset(info, 0, sizeof(*info)); info->size = 100; r = 0; } LEAVE(c); return r; }
media_status_t AMediaCodec_releaseOutputBuffer(AMediaCodec *c, size_t i, bool r) { (void)i; (void)r; ENTER(c); if(r) atomic_fetch_add(&g_rendered, 1); LEAVE(c); return 0; }
AMediaFormat *AMediaCodec_getOutputFormat(AMediaCodec *c) { (void)c; return NULL; }

const char *chiaki_codec_name(ChiakiCodec c) { (void)c; return "stub"; } // common.c is not linked into the host test
static AndroidChiakiVideoDecoder dec;
static atomic_int stop_feeding;
static void *feeder(void *u)
{
	(void)u;
	while(!atomic_load(&stop_feeding))
	{
		android_chiaki_video_decoder_video_sample(g_buf, 1200, 0, false, &dec);
		usleep(300);
	}
	return NULL;
}

static void quiet_log(ChiakiLogLevel l, const char *msg, void *u) { (void)l; (void)msg; (void)u; }

int main(void)
{
	ChiakiLog log;
	chiaki_log_init(&log, 0, quiet_log, NULL);
	if(android_chiaki_video_decoder_init(&dec, &log, 1920, 1080, CHIAKI_CODEC_H265, 60) != CHIAKI_ERR_SUCCESS) return 2;
	pthread_t th;
	pthread_create(&th, NULL, feeder, NULL);
	int cycles = 300;
	for(int i = 0; i < cycles; i++)
	{
		android_chiaki_video_decoder_set_surface(&dec, NULL, (jobject)1); // surface (re)created
		usleep(2000 + (i % 7) * 500);
		if(i % 5 == 0)
			android_chiaki_video_decoder_set_surface(&dec, NULL, (jobject)2); // surface swapped without a detach
		android_chiaki_video_decoder_set_surface(&dec, NULL, NULL); // surfaceDestroyed (pause / background / PiP leaving)
		if(i % 11 == 0)
			android_chiaki_video_decoder_set_surface(&dec, NULL, NULL); // detaching twice must be harmless
	}
	android_chiaki_video_decoder_set_surface(&dec, NULL, (jobject)1);
	usleep(5000);
	atomic_store(&stop_feeding, 1);
	pthread_join(th, NULL);
	android_chiaki_video_decoder_fini(&dec); // session end while attached
	int leaked_codecs = atomic_load(&g_codecs) - atomic_load(&g_deleted);
	printf("cycles=%d codecs=%d deleted=%d windows_leaked=%d failures=%d\n", cycles, atomic_load(&g_codecs), atomic_load(&g_deleted), atomic_load(&g_windows), atomic_load(&g_failures));
	if(atomic_load(&g_input_retries) == 0) FAIL("input backpressure path not exercised");
	if(dec.frames_surface_released != (uint64_t)atomic_load(&g_rendered)) FAIL("surface-release count differs from actual successful calls");
	if(atomic_load(&g_rendered) == 0 || atomic_load(&g_swaps) == 0) FAIL("expected rendered frames and surface swaps");
	if(atomic_load(&g_named_attempts) < 2 || atomic_load(&g_runtime_params) == 0) FAIL("preferred/fallback paths or runtime parameters not exercised");
	if(leaked_codecs != 0) FAIL("%d codec(s) leaked", leaked_codecs);
	if(atomic_load(&g_windows) != 0) FAIL("%d window(s) leaked", atomic_load(&g_windows));
	puts(atomic_load(&g_failures) ? "RESULT: FAILED" : "RESULT: OK");
	return atomic_load(&g_failures) ? 1 : 0;
}
