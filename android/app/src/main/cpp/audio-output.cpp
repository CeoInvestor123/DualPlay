// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include "audio-output.h"
#include "audio-latency-policy.h"

#include "audio-pcm-ring.h"

#include <chiaki/log.h>
#include <chiaki/thread.h>

#include <oboe/Oboe.h>

#include <atomic>
#include <mutex>
#include <thread>
#include <chrono>
#include <string.h>
#include <time.h>
#include <chiaki/time.h>

// NIXANI: "Low latency mode" flag lives in video-decoder.c
extern "C" bool android_chiaki_low_latency(void);
static std::atomic<bool> nixani_swap_stereo { false };
// 20 ms or below retains the device's low-latency default. Larger explicit
// settings request additional hardware-output headroom, not a fake metric.
static std::atomic<int> first_sin_audio_buffer_ms { 20 };
extern "C" void android_chiaki_set_audio_buffer_ms(int ms) {
    first_sin_audio_buffer_ms.store(ms < 10 ? 10 : ms > 80 ? 80 : ms, std::memory_order_relaxed);
}
extern "C" void android_chiaki_set_swap_stereo(bool enabled) { nixani_swap_stereo.store(enabled); }
extern "C" bool android_chiaki_swap_stereo(void) { return nixani_swap_stereo.load(); }

// NIXANI v37: auto-pause mutes the audio output (silence is written, the audio keeps being consumed)
static std::atomic<bool> nixani_audio_muted { false };

extern "C" void android_chiaki_set_audio_muted(bool muted)
{
	nixani_audio_muted.store(muted, std::memory_order_relaxed);
}

static std::atomic<int> nixani_audio_volume_percent { 100 };

extern "C" void android_chiaki_set_audio_volume(int percent)
{
	if(percent < 0) percent = 0;
	if(percent > 100) percent = 100;
	nixani_audio_volume_percent.store(percent, std::memory_order_relaxed);
}

static constexpr size_t PCM_RING_CAPACITY = 32 * 1024;
using AudioBuffer = AudioPcmRing<PCM_RING_CAPACITY>;

class AudioOutput;

class AudioOutputCallback: public oboe::AudioStreamCallback
{
private:
	AudioOutput *audio_output;

public:
	AudioOutputCallback(AudioOutput *audio_output) : audio_output(audio_output) {}
	oboe::DataCallbackResult onAudioReady(oboe::AudioStream *stream, void *audioData, int32_t numFrames) override;
	void onErrorBeforeClose(oboe::AudioStream *stream, oboe::Result error) override;
	void onErrorAfterClose(oboe::AudioStream *stream, oboe::Result error) override;
};

struct AudioOutput
{
	ChiakiLog *log;
	oboe::ManagedStream stream;
	AudioOutputCallback stream_callback;
	AudioBuffer buf;

	// NIXANI: Latency: bytes pushed by the decoder thread / taken by the audio callback; their difference is the buffered audio
	std::atomic<uint64_t> pushed_bytes { 0 };
	std::atomic<uint64_t> popped_bytes { 0 };
	std::atomic<uint32_t> pcm_frame_bytes { 2 * sizeof(int16_t) };
	uint64_t stage_received_bytes = 0; // audio callback only; includes bytes pulled or discarded from the ring
    std::atomic<uint32_t> ring_snapshot_bytes {0}, stage_snapshot_bytes {0};
    std::atomic<uint64_t> stale_pcm_frames {0}, local_overflow_frames {0};
    std::atomic<bool> reset_local_pcm {false};
	std::atomic<uint32_t> trims { 0 };
    std::atomic<uint32_t> emergency_trims { 0 };
    std::atomic<uint64_t> emergency_trim_frames { 0 };
    uint64_t last_trim_us = 0; // callback only

	// NIXANI v33: gradual audio catch-up (audio callback thread only). Samples read from buf wait in stage[] and are
	// played back with linear interpolation; while catching up the playback step is slightly above 1.0 (faster playback).
	static const size_t STAGE_CAP = 32768; // int16 samples (about 340 ms of stereo 48 kHz)
	int16_t stage[STAGE_CAP];
	size_t stage_len = 0;   // samples in stage
	double stage_pos = 0.0; // read position in frames (fractional)
	bool catching_up = false;
	double target_ms = 35.0; // callback-owned adaptive queue target
	std::atomic<bool> away { false };
	std::atomic<uint32_t> path_seed_ms { 0 };
	uint32_t applied_seed_ms = 0; // callback only
	bool applied_seed_away = false;
	uint64_t last_underflow_us = 0;
	uint64_t last_target_increase_us = 0;
	uint64_t last_target_decay_us = 0;
	std::atomic<uint64_t> resume_at_us { 0 };
	std::atomic<uint32_t> underflows { 0 };
	std::atomic<uint64_t> missing_pcm_frames { 0 };
	std::atomic<uint32_t> target_tenths_ms { 350 };
	uint64_t high_since_us = 0;
	uint32_t bytes_per_ms = 192; // 48 kHz stereo 16 bit until settings() says otherwise
	uint64_t stat_start_us = 0;
	uint64_t stat_sum_bytes = 0;
	uint64_t stat_max_bytes = 0;
	uint64_t last_pcm_arrival_us = 0;
	uint64_t stat_max_pcm_gap_us = 0;
    uint64_t last_pcm_duration_us = 0; // producer only
    double away_jitter_estimate_ms = 0; // producer only
    std::atomic<uint32_t> away_jitter_tenths_ms {0}, away_jitter_samples {0};
    std::atomic<uint64_t> away_refill_frames {0};
    std::atomic<uint32_t> away_refill_callbacks {0};
    bool local_refilling = true;
    uint64_t local_refill_since_us = 0;
    std::atomic<uint32_t> local_refill_callbacks {0};
    std::atomic<uint64_t> local_refill_frames {0};
    bool away_refilling = true; // callback only
    uint64_t away_refill_since_us = 0; // callback only
	uint32_t stat_samples = 0;

	AudioOutput() : stream_callback(this) {}

	// NIXANI v38: a phone call disconnects the Oboe/AAudio stream (ErrorDisconnected) and it was never reopened: no audio after the call.
	std::mutex stream_mutex;          // serialises open / close / reopen (never taken on the audio callback thread)
	bool local_exclusive_attempted = false; // stream_mutex; one trial per stream session
	uint64_t last_output_latency_log_us = 0; // guarded by stream_mutex
	uint32_t cfg_channels = 0;
	uint32_t cfg_rate = 0;
	std::atomic<bool> reopen_needed { false };
	std::atomic<bool> reopen_running { false };
	std::atomic<bool> freed { false };
	std::atomic<uint32_t> reopens { 0 };
	std::atomic<uint64_t> pushed_frames_total { 0 };
	std::atomic<uint64_t> callback_count { 0 };
	uint64_t check_pushed = 0;
	uint64_t check_callbacks = 0;
	uint64_t check_time_us = 0;
	uint64_t reopen_attempts = 0;
	uint64_t next_reopen_us = 0;
};

/** Opens (or reopens) the Oboe stream of ao with the stored channel count and rate. Caller holds stream_mutex. */
static bool audio_output_try_open_stream(AudioOutput *ao, oboe::SharingMode sharing)
{
	uint32_t channels = ao->cfg_channels;
	uint32_t rate = ao->cfg_rate;
	oboe::AudioStreamBuilder builder;
	builder.setPerformanceMode(oboe::PerformanceMode::LowLatency)
		->setSharingMode(sharing)
		->setFormat(oboe::AudioFormat::I16)
		->setChannelCount(channels)
		->setSampleRate(rate)
		->setCallback(&ao->stream_callback);

	auto result = builder.openManagedStream(ao->stream);
	if(result == oboe::Result::OK)
	{
        const int requested_ms = first_sin_audio_buffer_ms.load(std::memory_order_relaxed);
        if(requested_ms > 20 || !ao->away.load(std::memory_order_relaxed)) {
            const int32_t capacity = ao->stream->getBufferCapacityInFrames();
            const int32_t requested_frames = (int32_t)((uint64_t)ao->stream->getSampleRate() * requested_ms / 1000u);
            // Do not force below two hardware bursts. Report the actual negotiated buffer.
            const int32_t stable_frames = !ao->away.load(std::memory_order_relaxed) && 2 * ao->stream->getFramesPerBurst() > requested_frames
                ? 2 * ao->stream->getFramesPerBurst() : requested_frames;
            if(capacity > 0 && requested_frames > 0) {
                auto resized = ao->stream->setBufferSizeInFrames(stable_frames < capacity ? stable_frames : capacity);
                CHIAKI_LOGI(ao->log, "Audio output buffer requested %d ms: %s; actual %d frames",
                    requested_ms, oboe::convertToText(resized.error()), (int)ao->stream->getBufferSizeInFrames());
            }
        }
		CHIAKI_LOGI(ao->log, "Audio Output opened Oboe stream");
		CHIAKI_LOGI(ao->log, "Latency: audio output: %s, %s, burst %d frames, buffer %d of %d frames, PCM ring capacity %.0f ms, stage capacity %.0f ms",
			ao->stream->getPerformanceMode() == oboe::PerformanceMode::LowLatency ? "low-latency mode" : "normal mode",
			ao->stream->getSharingMode() == oboe::SharingMode::Exclusive ? "exclusive" : "shared",
			(int)ao->stream->getFramesPerBurst(), (int)ao->stream->getBufferSizeInFrames(), (int)ao->stream->getBufferCapacityInFrames(),
			(double)PCM_RING_CAPACITY / ao->bytes_per_ms, (double)(AudioOutput::STAGE_CAP * sizeof(int16_t)) / ao->bytes_per_ms);
		CHIAKI_LOGI(ao->log, "Audio policy: Local 20–28 ms adaptive target with bounded burst recovery; Away measured PCM jitter target with bounded refill and trim hysteresis; PCM ring publishes partial chunks immediately");
	}
	else
	{
		CHIAKI_LOGE(ao->log, "Audio Output failed to open Oboe stream: %s", oboe::convertToText(result));
		return false;
	}

	result = ao->stream->start();
	if(result == oboe::Result::OK)
		CHIAKI_LOGI(ao->log, "Audio Output started Oboe stream");
	else
	{
		CHIAKI_LOGE(ao->log, "Audio Output failed to start Oboe stream: %s", oboe::convertToText(result));
		ao->stream->close();
		ao->stream = nullptr;
		return false;
	}
	return true;
}

// Try exclusive only for Local. Route changes/reopens use the established shared
// path; a failed exclusive open/start never leaves the session without fallback.
static bool audio_output_open_stream(AudioOutput *ao)
{
    if(!ao->away.load(std::memory_order_relaxed) && !ao->local_exclusive_attempted) {
        ao->local_exclusive_attempted = true;
        CHIAKI_LOGI(ao->log, "Audio output: Local exclusive trial; shared fallback on failure or reopen");
        if(audio_output_try_open_stream(ao, oboe::SharingMode::Exclusive)) return true;
        if(ao->stream) {
            ao->stream->close();
            ao->stream = nullptr;
        }
        CHIAKI_LOGI(ao->log, "Audio output: falling back to shared mode");
    }
    return audio_output_try_open_stream(ao, oboe::SharingMode::Shared);
}

/** Reopens the stream on a separate thread (closing a disconnected stream may block). */
static void audio_output_request_reopen(AudioOutput *ao, const char *why)
{
	if(ao->freed.load() || ao->cfg_rate == 0)
		return;
	bool expected = false;
	if(!ao->reopen_running.compare_exchange_strong(expected, true))
		return;
	CHIAKI_LOGI(ao->log, "Audio: reopening the audio output (%s)", why);
	std::thread([ao]() {
		{
			std::lock_guard<std::mutex> lock(ao->stream_mutex);
			if(!ao->freed.load())
			{
				if(ao->stream)
				{
					ao->stream->stop();
					ao->stream->close();
					ao->stream = nullptr;
				}
				// Old output samples can be hundreds of ms stale after a route change.
                // Only the callback owns the ring's read cursor and staging.
                if(!ao->away.load(std::memory_order_relaxed))
                    ao->reset_local_pcm.store(true, std::memory_order_release);
                bool ok = audio_output_open_stream(ao);
				ao->reopen_attempts++;
				if(ok)
				{
					ao->reopen_needed.store(false);
					ao->reopens.fetch_add(1);
					ao->reopen_attempts = 0;
					CHIAKI_LOGI(ao->log, "Audio: audio output reopened (reopen #%u)", (unsigned)ao->reopens.load());
				}
				else
				{
					ao->stream = nullptr;
					ao->reopen_needed.store(true);
					ao->next_reopen_us = chiaki_time_now_monotonic_us() + 1000000;
					CHIAKI_LOGE(ao->log, "Audio: audio output could not be reopened, retrying in 1 s");
				}
			}
		}
		ao->reopen_running.store(false);
	}).detach();
}

/**
 * NIXANI v38: called by the stream screen when a call ends, the audio route changes or the app resumes: reopens the output if it is dead,
 * and otherwise makes sure it is started.
 */
extern "C" void android_chiaki_audio_output_on_resume(void *audio_output, const char *why)
{
	if(!audio_output)
		return;
	auto ao = reinterpret_cast<AudioOutput *>(audio_output);
	if(ao->freed.load())
		return;
	ao->resume_at_us.store(chiaki_time_now_monotonic_us(), std::memory_order_relaxed);
	CHIAKI_LOGI(ao->log, "Latency: audio resume sync armed (%s)", why ? why : "resume");
}

extern "C" void android_chiaki_audio_output_check(void *audio_output, const char *why)
{
	if(!audio_output)
		return;
	auto ao = reinterpret_cast<AudioOutput *>(audio_output);
	if(ao->freed.load() || ao->cfg_rate == 0)
		return;
	bool dead = ao->reopen_needed.load() || !ao->stream;
	if(!dead)
	{
		auto st = ao->stream->getState();
		dead = st == oboe::StreamState::Disconnected || st == oboe::StreamState::Closed;
	}
	if(dead)
		audio_output_request_reopen(ao, why);
	else
	{
		auto st = ao->stream->getState();
		if(st == oboe::StreamState::Paused || st == oboe::StreamState::Stopped)
		{
			auto r = ao->stream->start();
			CHIAKI_LOGI(ao->log, "Audio: output was %s (%s), start: %s", st == oboe::StreamState::Paused ? "paused" : "stopped", why, oboe::convertToText(r));
		}
	}
}

extern "C" void *android_chiaki_audio_output_new(ChiakiLog *log)
{
	auto r = new AudioOutput();
	r->log = log;
	return r;
}

extern "C" void android_chiaki_audio_output_free(void *audio_output)
{
	if(!audio_output)
		return;
	auto ao = reinterpret_cast<AudioOutput *>(audio_output);
	ao->freed.store(true);
	{
		std::lock_guard<std::mutex> lock(ao->stream_mutex);
		if(ao->stream) // NIXANI: stop the callback thread before the stream (and the callback object inside ao) goes away
		{
			ao->stream->stop();
			ao->stream->close();
		}
		ao->stream = nullptr;
	}
	while(ao->reopen_running.load()) // a reopen thread may still be using ao
		std::this_thread::sleep_for(std::chrono::milliseconds(10));
	delete ao;
}

extern "C" void android_chiaki_audio_output_set_away(void *audio_output, bool away)
{
	if(!audio_output)
		return;
	reinterpret_cast<AudioOutput *>(audio_output)->away.store(away, std::memory_order_relaxed);
}

extern "C" void android_chiaki_audio_output_set_path_rtt_ms(void *audio_output, uint32_t rtt_ms)
{
	if(!audio_output)
		return;
	auto ao = reinterpret_cast<AudioOutput *>(audio_output);
	ao->path_seed_ms.store((uint32_t)audio_latency_target_for_rtt_ms((double)rtt_ms), std::memory_order_release);
}

extern "C" void android_chiaki_audio_output_settings(uint32_t channels, uint32_t rate, void *audio_output)
{
	auto ao = reinterpret_cast<AudioOutput *>(audio_output);
	ao->bytes_per_ms = (uint32_t)(rate * channels * sizeof(int16_t) / 1000);
	if(ao->bytes_per_ms == 0)
		ao->bytes_per_ms = 192;

	ao->pcm_frame_bytes.store(channels * sizeof(int16_t), std::memory_order_relaxed);
	ao->cfg_channels = channels;
	ao->cfg_rate = rate;
	{
		std::lock_guard<std::mutex> lock(ao->stream_mutex);
		audio_output_open_stream(ao);
	}
}

extern "C" uint32_t android_chiaki_audio_output_away_jitter(void *audio_output, uint32_t *samples)
{
    auto *ao = static_cast<AudioOutput *>(audio_output);
    if(samples) *samples = ao ? ao->away_jitter_samples.load(std::memory_order_acquire) : 0;
    return ao ? ao->away_jitter_tenths_ms.load(std::memory_order_relaxed) : 0;
}

extern "C" uint32_t android_chiaki_audio_output_buffered_tenths_ms(void *audio_output)
{
	if(!audio_output)
		return 0;
	auto ao = reinterpret_cast<AudioOutput *>(audio_output);
	uint64_t pushed = ao->pushed_bytes.load(std::memory_order_relaxed);
	uint64_t popped = ao->popped_bytes.load(std::memory_order_relaxed);
	if(pushed <= popped || ao->bytes_per_ms == 0)
		return 0;
	return (uint32_t)((pushed - popped) * 10 / ao->bytes_per_ms);
}

// Rate-limited, best-effort output timestamp on the stats polling thread.
extern "C" void android_chiaki_audio_output_poll_latency(void *audio_output)
{
    if(!audio_output) return;
    auto ao = reinterpret_cast<AudioOutput *>(audio_output);
    std::unique_lock<std::mutex> lock(ao->stream_mutex, std::try_to_lock);
    if(!lock.owns_lock() || ao->freed.load() || !ao->stream ||
        ao->stream->getState() != oboe::StreamState::Started) return;
    uint64_t now_us = chiaki_time_now_monotonic_us();
    if(ao->last_output_latency_log_us && now_us - ao->last_output_latency_log_us < 5000000u) return;
    ao->last_output_latency_log_us = now_us;
    int64_t position = 0, timestamp_ns = 0;
    auto result = ao->stream->getTimestamp(CLOCK_MONOTONIC, &position, &timestamp_ns);
    double latency = -1.0;
    struct timespec now = {};
    if(result == oboe::Result::OK && clock_gettime(CLOCK_MONOTONIC, &now) == 0)
    {
        int64_t written = ao->stream->getFramesWritten();
        int64_t now_ns = (int64_t)now.tv_sec * 1000000000LL + now.tv_nsec;
        latency = audio_latency_estimate_output_ms(written, position, timestamp_ns, now_ns, ao->stream->getSampleRate());
    }
    CHIAKI_LOGI(ao->log, "Audio PCM depth at last callback: ring %.1f ms, stage %.1f ms, stale frames discarded %llu, overflow frames rejected %llu (excludes encoded queue and device)",
        ao->ring_snapshot_bytes.load(std::memory_order_relaxed) / (double)ao->bytes_per_ms,
        ao->stage_snapshot_bytes.load(std::memory_order_relaxed) / (double)ao->bytes_per_ms,
        (unsigned long long)ao->stale_pcm_frames.load(std::memory_order_relaxed),
        (unsigned long long)ao->local_overflow_frames.load(std::memory_order_relaxed));
    if(latency >= 0.0)
        CHIAKI_LOGI(ao->log, "Audio output presentation estimate: %.1f ms (Oboe timestamp; excludes app queue and external TV delay)", latency);
    else
        CHIAKI_LOGI(ao->log, "Audio output presentation estimate: unavailable (%s)", result == oboe::Result::OK ? "invalid or stale timestamp" : oboe::convertToText(result));
}

extern "C" void android_chiaki_audio_output_frame(int16_t *buf, size_t samples_count, void *audio_output)
{
	auto ao = reinterpret_cast<AudioOutput *>(audio_output);

	// NIXANI v38: safety net. If audio keeps arriving but the output callback stopped running (dead stream), reopen it.
	{
		ao->pushed_frames_total.fetch_add(1, std::memory_order_relaxed);
		uint64_t t = chiaki_time_now_monotonic_us();
		if(ao->check_time_us == 0)
		{
			ao->check_time_us = t;
			ao->check_pushed = ao->pushed_frames_total.load();
			ao->check_callbacks = ao->callback_count.load();
		}
		else if(t - ao->check_time_us >= 2000000)
		{
			uint64_t pushed_now = ao->pushed_frames_total.load();
			uint64_t cb_now = ao->callback_count.load();
			if(pushed_now - ao->check_pushed >= 20 && cb_now == ao->check_callbacks && !ao->reopen_running.load() && t >= ao->next_reopen_us)
			{
				CHIAKI_LOGW(ao->log, "Audio: %llu audio packets arrived in 2 s but the output callback did not run: the output is dead",
					(unsigned long long)(pushed_now - ao->check_pushed));
				audio_output_request_reopen(ao, "output callback stopped running");
			}
			ao->check_time_us = t;
			ao->check_pushed = pushed_now;
			ao->check_callbacks = cb_now;
		}
	}

	size_t buf_size = samples_count * sizeof(int16_t);
	size_t pushed = ao->buf.Push(reinterpret_cast<uint8_t *>(buf), buf_size, ao->pcm_frame_bytes.load(std::memory_order_relaxed));
	ao->pushed_bytes.fetch_add(pushed, std::memory_order_relaxed);
	if(pushed < buf_size) {
        if(!ao->away.load(std::memory_order_relaxed)) {
            uint32_t frame_bytes = ao->pcm_frame_bytes.load(std::memory_order_relaxed);
            if(frame_bytes) ao->local_overflow_frames.fetch_add((buf_size-pushed)/frame_bytes, std::memory_order_relaxed);
        } else {
            CHIAKI_LOGW(ao->log, "Audio Output Buffer Overflow!");
        }
    }

	// NIXANI: Latency: how much audio is waiting to be played (average / max, every 5 s)
	uint64_t now_us = chiaki_time_now_monotonic_us();
    if(ao->last_pcm_arrival_us && now_us >= ao->last_pcm_arrival_us) {
        const uint64_t gap = now_us - ao->last_pcm_arrival_us;
        if(gap <= 1000000u) {
            ao->stat_max_pcm_gap_us = std::max(ao->stat_max_pcm_gap_us, gap);
            if(ao->away.load(std::memory_order_relaxed) && ao->last_pcm_duration_us) {
                ao->away_jitter_estimate_ms = audio_away_jitter_update(ao->away_jitter_estimate_ms, gap, ao->last_pcm_duration_us);
                ao->away_jitter_tenths_ms.store((uint32_t)(ao->away_jitter_estimate_ms * 10.0), std::memory_order_relaxed);
                ao->away_jitter_samples.fetch_add(1, std::memory_order_release);
            }
        }
    }
    ao->last_pcm_duration_us = ao->bytes_per_ms ? (uint64_t)buf_size * 1000u / ao->bytes_per_ms : 0;
	ao->last_pcm_arrival_us = now_us;
	uint64_t pushed_now = ao->pushed_bytes.load(std::memory_order_relaxed);
	uint64_t popped_now = ao->popped_bytes.load(std::memory_order_relaxed);
	uint64_t fill = pushed_now > popped_now ? pushed_now - popped_now : 0;
	if(ao->stat_start_us == 0)
		ao->stat_start_us = now_us;
	ao->stat_sum_bytes += fill;
	if(fill > ao->stat_max_bytes)
		ao->stat_max_bytes = fill;
	ao->stat_samples++;
	if(now_us - ao->stat_start_us >= 5000000)
	{
		CHIAKI_LOGI(ao->log, "Latency: audio buffered before the output: avg %.1f ms, max %.1f ms, %u audio catch-up(s) in total, target %.1f ms, underflow callbacks %u (low latency mode %s)",
			(double)ao->stat_sum_bytes / ao->stat_samples / ao->bytes_per_ms, (double)ao->stat_max_bytes / ao->bytes_per_ms,
			(unsigned)ao->trims.load(std::memory_order_relaxed), ao->target_tenths_ms.load(std::memory_order_relaxed) / 10.0, (unsigned)ao->underflows.load(std::memory_order_relaxed), android_chiaki_low_latency() ? "on" : "off");
		CHIAKI_LOGI(ao->log, "Latency: audio emergency trims total %u, trimmed sample frames total %llu (crossfaded; callback logging deferred)",
            ao->emergency_trims.load(std::memory_order_relaxed),
            (unsigned long long)ao->emergency_trim_frames.load(std::memory_order_relaxed));
        CHIAKI_LOGI(ao->log, "Audio delivery: largest decoded PCM arrival gap %.1f ms in window, missing PCM output frames total %llu (not wire loss)",
            ao->stat_max_pcm_gap_us / 1000.0, (unsigned long long)ao->missing_pcm_frames.load(std::memory_order_relaxed));
        if(ao->away.load(std::memory_order_relaxed))
            CHIAKI_LOGI(ao->log, "Away audio: measured excess PCM gap estimate %.1f ms, samples %u, target %.1f ms, deliberate refill callbacks %u, refill silent frames %llu (included in missing PCM frames); no hardware RTT-derived jitter claim",
                ao->away_jitter_tenths_ms.load(std::memory_order_relaxed) / 10.0,
                ao->away_jitter_samples.load(std::memory_order_relaxed), ao->target_tenths_ms.load(std::memory_order_relaxed) / 10.0,
                ao->away_refill_callbacks.load(std::memory_order_relaxed), (unsigned long long)ao->away_refill_frames.load(std::memory_order_relaxed));
        else
            CHIAKI_LOGI(ao->log, "Audio Local refill: callbacks=%u missing_frames=%llu (startup/starvation; 20–28 ms adaptive target)",
                ao->local_refill_callbacks.load(std::memory_order_relaxed), (unsigned long long)ao->local_refill_frames.load(std::memory_order_relaxed));
        ao->stat_max_pcm_gap_us = 0;
        ao->stat_start_us = now_us;
        ao->stat_sum_bytes = 0;
		ao->stat_max_bytes = 0;
		ao->stat_samples = 0;
	}
}

// NIXANI v33: helpers for the staging buffer -------------------------------------------------------------
static size_t stage_frames(const AudioOutput *ao, int32_t channels)
{
	return channels > 0 ? ao->stage_len / (size_t)channels : 0;
}

/** Move everything that is queued in buf into stage (audio callback thread). */
static void stage_fill(AudioOutput *ao, int32_t channels)
{
	while(ao->stage_len < AudioOutput::STAGE_CAP)
	{
		size_t room_bytes = (AudioOutput::STAGE_CAP - ao->stage_len) * sizeof(int16_t);
		size_t got = ao->buf.Pop(reinterpret_cast<uint8_t *>(ao->stage + ao->stage_len), room_bytes, (size_t)channels * sizeof(int16_t));
		if(got == 0)
			break;
		ao->stage_len += got / sizeof(int16_t);
		ao->stage_received_bytes += got;
	}
}

/** Drop the frames that were fully played (keep the frame at the read position, needed for interpolation). */
static void stage_compact(AudioOutput *ao, int32_t channels)
{
	size_t drop_frames = (size_t)ao->stage_pos;
	if(drop_frames == 0)
		return;
	size_t drop = drop_frames * (size_t)channels;
	if(drop > ao->stage_len)
		drop = ao->stage_len;
	memmove(ao->stage, ao->stage + drop, (ao->stage_len - drop) * sizeof(int16_t));
	ao->stage_len -= drop;
	ao->stage_pos -= (double)drop_frames;
	if(ao->stage_pos < 0.0)
		ao->stage_pos = 0.0;
}

static double fill_ms_of(AudioOutput *ao, int32_t channels, int32_t rate)
{
	size_t queued = stage_frames(ao, channels);
	size_t played = (size_t)ao->stage_pos;
	size_t left = queued > played ? queued - played : 0;
	return rate > 0 ? left * 1000.0 / rate : 0.0;
}

oboe::DataCallbackResult AudioOutputCallback::onAudioReady(oboe::AudioStream *stream, void *audio_data, int32_t num_frames)
{
	AudioOutput *ao = audio_output;
	ao->callback_count.fetch_add(1, std::memory_order_relaxed);
	if(stream->getFormat() != oboe::AudioFormat::I16)
	{
		CHIAKI_LOGE(audio_output->log, "Oboe stream has invalid format in callback");
		return oboe::DataCallbackResult::Stop;
	}

	int32_t channels = stream->getChannelCount();
	int32_t rate = stream->getSampleRate();
	if(channels <= 0)
		channels = 2;
	int16_t *out = reinterpret_cast<int16_t *>(audio_data);
	const bool low = android_chiaki_low_latency();

    const bool away = ao->away.load(std::memory_order_relaxed);
    uint64_t now_us = chiaki_time_now_monotonic_us();
    uint64_t resume_at = ao->resume_at_us.load(std::memory_order_relaxed);
    uint64_t since_resume_us = resume_at == 0 || now_us < resume_at ? 3000000 : now_us - resume_at;
    if(low && !away && rate > 0) {
        const size_t frame_bytes = (size_t)channels * sizeof(int16_t);
        const size_t ring_frames = ao->buf.Available(frame_bytes) / frame_bytes;
        const bool reset = ao->reset_local_pcm.exchange(false, std::memory_order_acq_rel);
        const size_t high = (size_t)(audio_latency_trim_water(20.0, false, since_resume_us, now_us - ao->last_underflow_us) * rate / 1000.0);
        const size_t keep = (size_t)(audio_latency_trim_keep_for_path(20.0, false, UINT64_MAX) * rate / 1000.0);
        // If the ring alone is already too deep, trimming only stage would
        // leave another backlog waiting. Drop the oldest staged/ring PCM.
        if(reset || ring_frames > high) {
            if(reset) { ao->local_refilling = true; ao->local_refill_since_us = 0; }
            size_t discard_bytes = ao->buf.Discard((reset ? ring_frames : ring_frames - keep) * frame_bytes, frame_bytes);
            ao->stage_received_bytes += discard_bytes;
            ao->stale_pcm_frames.fetch_add(stage_frames(ao, channels) + discard_bytes / frame_bytes, std::memory_order_relaxed);
            ao->stage_len = 0;
            ao->stage_pos = 0;
            ao->catching_up = false;
            ao->high_since_us = 0;
        }
    }
    stage_fill(ao, channels);
    double fill_ms = fill_ms_of(ao, channels, rate);
    const uint32_t seed = ao->path_seed_ms.load(std::memory_order_acquire);
    if(low && seed && (seed != ao->applied_seed_ms || away != ao->applied_seed_away))
    {
        ao->target_ms = audio_latency_apply_seed(ao->target_ms, seed, away, ao->applied_seed_ms == 0, ao->last_underflow_us != 0);
        ao->applied_seed_ms = seed;
        ao->applied_seed_away = away;
    }
	// Clamp even without a seed update, e.g. when returning from Away.
	if(low && !away) {
        ao->target_ms = audio_latency_local_target(ao->target_ms);
        if(ao->last_underflow_us && now_us - ao->last_underflow_us >= 10000000u &&
            now_us - ao->last_target_decay_us >= 5000000u) {
            ao->target_ms = audio_latency_local_target(ao->target_ms - 2.0);
            ao->last_target_decay_us = now_us;
        }
    }
    if(low && away) {
        if(ao->away_jitter_samples.load(std::memory_order_acquire) >= 4) {
            const double measured = audio_away_target_for_jitter(ao->away_jitter_tenths_ms.load(std::memory_order_relaxed) / 10.0);
            if(measured > ao->target_ms) ao->target_ms = measured;
            else if(now_us - ao->last_underflow_us >= 5000000u && now_us - ao->last_target_decay_us >= 2000000u) {
                ao->target_ms = std::max(measured, ao->target_ms - 5.0);
                ao->last_target_decay_us = now_us;
            }
        }
    }
    const double callback_ms = rate > 0 ? num_frames * 1000.0 / rate : 0.0;
    bool refill_wait = false;
    if(low && !away && ao->local_refilling) {
        if(!ao->local_refill_since_us) ao->local_refill_since_us = now_us;
        refill_wait = audio_local_refill_wait(fill_ms, ao->target_ms, callback_ms, now_us - ao->local_refill_since_us);
        if(!refill_wait) { ao->local_refilling = false; ao->local_refill_since_us = 0; }
        ao->catching_up = false;
        ao->high_since_us = 0;
    }
    if(low && away && ao->away_refilling) {
        if(!ao->away_refill_since_us) ao->away_refill_since_us = now_us;
        refill_wait = audio_away_refill_wait(fill_ms, ao->target_ms, callback_ms, now_us - ao->away_refill_since_us);
        if(!refill_wait) {
            ao->away_refilling = false;
            ao->away_refill_since_us = 0;
        }
        ao->catching_up = false;
        ao->high_since_us = 0;
    }
	ao->target_tenths_ms.store((uint32_t)(ao->target_ms * 10), std::memory_order_relaxed);

	// NIXANI v33: decide whether to catch up. Use a starvation-adaptive target; play 4 % faster only above the high watermark. No samples are cut.
	if(low && !refill_wait)
	{
		if(!ao->catching_up)
		{
			if(fill_ms > ao->target_ms + audio_latency_margin(ao->target_ms) &&
				(away ? audio_latency_can_catch_up(now_us - ao->last_underflow_us) : audio_latency_can_catch_up_now(now_us - ao->last_underflow_us, since_resume_us)))
			{
				if(ao->high_since_us == 0)
					ao->high_since_us = now_us;
				else if(audio_latency_should_catch_up(fill_ms, ao->target_ms, now_us - ao->high_since_us))
				{
					ao->catching_up = true;
					ao->trims.fetch_add(1, std::memory_order_relaxed);
				}
			}
			else
				ao->high_since_us = 0;
		}
		else if(fill_ms <= ao->target_ms)
		{
			ao->catching_up = false;
			ao->high_since_us = 0;
		}
	}
	else
		ao->catching_up = false;

	// Bound severe audio backlog with adaptive jitter headroom and a crossfade.
	if(low && ((!refill_wait && fill_ms >= audio_latency_trim_water(ao->target_ms, away, since_resume_us, now_us - ao->last_underflow_us)) || ao->stage_len >= AudioOutput::STAGE_CAP))
	{
		size_t avail = stage_frames(ao, channels);
		size_t keep = (size_t)(audio_latency_trim_keep_for_path(ao->target_ms, away, ao->last_trim_us ? now_us - ao->last_trim_us : UINT64_MAX) * rate / 1000.0);
		size_t fade = (size_t)(5.0 * rate / 1000.0);
		if(avail > keep + fade + 1)
		{
			size_t drop = avail - keep;
			// crossfade: the fade region just before the kept audio blends from the audio being skipped into the kept audio
			for(size_t i = 0; i < fade; i++)
			{
				double w = (double)i / (double)fade;
				for(int32_t c = 0; c < channels; c++)
				{
					double a = ao->stage[(drop - fade + i) * (size_t)channels + (size_t)c];
					double b = ao->stage[(drop + i) * (size_t)channels + (size_t)c];
					ao->stage[(drop - fade + i) * (size_t)channels + (size_t)c] = (int16_t)(a * (1.0 - w) + b * w);
				}
			}
			memmove(ao->stage, ao->stage + (drop - fade) * (size_t)channels, (ao->stage_len - (drop - fade) * (size_t)channels) * sizeof(int16_t));
			ao->stage_len -= (drop - fade) * (size_t)channels;
			ao->stage_pos = 0.0;
			ao->trims.fetch_add(1, std::memory_order_relaxed);
			ao->last_trim_us = now_us;
            ao->emergency_trims.fetch_add(1, std::memory_order_relaxed);
            ao->emergency_trim_frames.fetch_add(drop - fade, std::memory_order_relaxed);
            if(!away) ao->stale_pcm_frames.fetch_add(drop - fade, std::memory_order_relaxed);
		}
	}

	const double step = audio_latency_playback_step(ao->catching_up, fill_ms_of(ao, channels, rate), ao->target_ms, callback_ms);
	size_t avail_frames = stage_frames(ao, channels);
	int32_t produced = 0;
    // For this Local regression test, restore the 49.10 per-frame output
    // path rather than the 49.16 direct-copy shortcut; Away keeps the shortcut.
    size_t direct = away && !refill_wait ? audio_latency_direct_copy_frames(ao->stage_pos, step, avail_frames,
        num_frames > 0 ? (size_t)num_frames : 0) : 0;
    if(direct) {
        memcpy(out, ao->stage + (size_t)ao->stage_pos * (size_t)channels,
            direct * (size_t)channels * sizeof(int16_t));
        ao->stage_pos += (double)direct;
        produced = (int32_t)direct;
    }
	for(int32_t i = produced; !refill_wait && i < num_frames; i++)
	{
		size_t idx = (size_t)ao->stage_pos;
		if(idx + 1 >= avail_frames)
		{
			// not enough for interpolation: play the last frame if there is one, then stop
			if(idx < avail_frames && step == 1.0)
			{
				for(int32_t c = 0; c < channels; c++)
					out[(size_t)i * (size_t)channels + (size_t)c] = ao->stage[idx * (size_t)channels + (size_t)c];
				ao->stage_pos = (double)(idx + 1);
				produced++;
			}
			break;
		}
		double frac = ao->stage_pos - (double)idx;
		for(int32_t c = 0; c < channels; c++)
		{
			double s0 = ao->stage[idx * (size_t)channels + (size_t)c];
			double s1 = ao->stage[(idx + 1) * (size_t)channels + (size_t)c];
			out[(size_t)i * (size_t)channels + (size_t)c] = (int16_t)(s0 + (s1 - s0) * frac);
		}
		ao->stage_pos += step;
		produced++;
	}
	if(channels == 2 && android_chiaki_swap_stereo())
	{
		for(int32_t i = 0; i < produced; i++)
		{
			int16_t left = out[(size_t)i * 2];
			out[(size_t)i * 2] = out[(size_t)i * 2 + 1];
			out[(size_t)i * 2 + 1] = left;
		}
	}
	if(produced < num_frames)
	{
        ao->missing_pcm_frames.fetch_add((uint64_t)(num_frames - produced), std::memory_order_relaxed);
        if(refill_wait) {
            if(away) {
                ao->away_refill_callbacks.fetch_add(1, std::memory_order_relaxed);
                ao->away_refill_frames.fetch_add((uint64_t)(num_frames - produced), std::memory_order_relaxed);
            } else {
                ao->local_refill_callbacks.fetch_add(1, std::memory_order_relaxed);
                ao->local_refill_frames.fetch_add((uint64_t)(num_frames - produced), std::memory_order_relaxed);
            }
        } else {
            ao->underflows.fetch_add(1, std::memory_order_relaxed);
            if(low && away) {
                ao->away_refilling = true;
                ao->away_refill_since_us = now_us;
            } else if(low) {
                ao->local_refilling = true;
                ao->local_refill_since_us = now_us;
            }
        }
		if(low && !refill_wait)
		{
			// Back off immediately on starvation; at most one target increase per second.
			if(!away && now_us - ao->last_target_increase_us >= 1000000 &&
				audio_latency_should_raise_target_after_underflow(since_resume_us))
			{
				ao->target_ms = audio_latency_target_after_path_underflow(ao->target_ms, away, now_us - ao->last_underflow_us);
				ao->last_target_increase_us = now_us;
				ao->target_tenths_ms.store((uint32_t)(ao->target_ms * 10), std::memory_order_relaxed);
			}
			ao->last_underflow_us = now_us;
			ao->catching_up = false;
			ao->high_since_us = 0;
		}
		memset(out + (size_t)produced * (size_t)channels, 0, (size_t)(num_frames - produced) * (size_t)channels * sizeof(int16_t));
	}
	stage_compact(ao, channels);
	// NIXANI v37: auto-pause mutes the stream audio; the buffer keeps draining so nothing piles up and there is no burst on unmute
	if(nixani_audio_muted.load(std::memory_order_relaxed))
		memset(out, 0, (size_t)num_frames * (size_t)channels * sizeof(int16_t));
	else
	{
		int volume = nixani_audio_volume_percent.load(std::memory_order_relaxed);
		if(volume < 100)
		{
			size_t samples = (size_t)num_frames * (size_t)channels;
			for(size_t i = 0; i < samples; i++)
				out[i] = (int16_t)((int32_t)out[i] * volume / 100);
		}
	}
	// bytes really played (used by the "audio buffered" log in the producer)
	{
		uint64_t left_bytes = ao->stage_len * sizeof(int16_t);
        ao->stage_snapshot_bytes.store((uint32_t)left_bytes, std::memory_order_relaxed);
        ao->ring_snapshot_bytes.store((uint32_t)ao->buf.Available((size_t)channels * sizeof(int16_t)), std::memory_order_relaxed);
		ao->popped_bytes.store(ao->stage_received_bytes > left_bytes ? ao->stage_received_bytes - left_bytes : 0, std::memory_order_relaxed);
	}

	return oboe::DataCallbackResult::Continue;
}

void AudioOutputCallback::onErrorBeforeClose(oboe::AudioStream *stream, oboe::Result error)
{
	CHIAKI_LOGE(audio_output->log, "Oboe reported error before close: %s", oboe::convertToText(error));
}

void AudioOutputCallback::onErrorAfterClose(oboe::AudioStream *stream, oboe::Result error)
{
	CHIAKI_LOGE(audio_output->log, "Oboe reported error after close: %s", oboe::convertToText(error));
	// NIXANI v38: the stream is closed by Oboe (a phone call / route change disconnects it): reopen it, otherwise the audio stays silent
	audio_output->reopen_needed.store(true);
	audio_output_request_reopen(audio_output, "Oboe closed the stream after an error");
}
