// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#ifndef CHIAKI_JNI_AUDIO_OUTPUT_H
#define CHIAKI_JNI_AUDIO_OUTPUT_H

#include <chiaki/log.h>
#include <stdint.h>
#include <stddef.h>
#include <stdbool.h>

#ifdef __cplusplus
extern "C" {
#endif

void *android_chiaki_audio_output_new(ChiakiLog *log);
void android_chiaki_audio_output_free(void *audio_output);
void android_chiaki_audio_output_settings(uint32_t channels, uint32_t rate, void *audio_output);
void android_chiaki_audio_output_set_path_rtt_ms(void *audio_output, uint32_t rtt_ms);
void android_chiaki_audio_output_set_away(void *audio_output, bool away);
void android_chiaki_audio_output_frame(int16_t *buf, size_t samples_count, void *audio_output);
/** NIXANI v36: audio waiting to be played, in tenths of a millisecond (0 if unknown). */
uint32_t android_chiaki_audio_output_buffered_tenths_ms(void *audio_output);
/** Read-only Away PCM excess-gap measurement (not network transit jitter). */
uint32_t android_chiaki_audio_output_away_jitter(void *audio_output, uint32_t *samples);
/** Best-effort output presentation estimate; logs periodically on stats thread. */
void android_chiaki_audio_output_poll_latency(void *audio_output);

/** NIXANI v38: reopens the audio output if the stream is dead (after a call / route change). */
void android_chiaki_audio_output_check(void *audio_output, const char *why);

/** After Home/resume, allow the drifted queue to catch up toward the live target. */
void android_chiaki_audio_output_on_resume(void *audio_output, const char *why);

/** NIXANI v37: mute / unmute the stream audio (auto-pause). */
void android_chiaki_set_audio_muted(bool muted);

/** DUALPLAY: gameplay stream volume, 0-100. Independent of auto-pause mute. */
void android_chiaki_set_audio_volume(int percent);

#ifdef __cplusplus
}
#endif

#endif //CHIAKI_JNI_AUDIO_OUTPUT_H
