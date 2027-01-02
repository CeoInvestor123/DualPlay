#!/bin/bash
# Host regression test for video-decoder.c surface detach/attach (pause crash). No device needed; needs gcc with AddressSanitizer.
# Usage: run.sh [video-decoder source dir]   (the chiaki lib is taken from the repo, or from the main checkout when run in a worktree)
set -e
HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$1"; [ -n "$SRC" ] || SRC="$HERE/../../main/cpp"
LIB="$HERE/../../../../../lib"
[ -d "$LIB/include" ] || LIB=/workspace/nixani-dualplay/DualPlay/lib
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
gcc -D__ANDROID_API__=31 -g -O1 -fsanitize=address,undefined -fno-omit-frame-pointer -Wall -Wno-unused-function \
  -I"$HERE/stubs" -I"$SRC" -I"$LIB/include" \
  "$HERE/video_decoder_race_test.c" "$SRC/video-decoder.c" "$LIB/src/thread.c" "$LIB/src/time.c" "$LIB/src/log.c" \
  -o "$OUT/race_test" -lpthread
"$OUT/race_test"

gcc -D__ANDROID_API__=31 -g -O1 -fsanitize=address,undefined -fno-omit-frame-pointer -Wall -Wno-unused-function \
  -I"$HERE/stubs" -I"$SRC" -I"$LIB/include" \
  "$HERE/video_decoder_codec_config_test.c" "$SRC/video-decoder.c" "$LIB/src/thread.c" "$LIB/src/time.c" "$LIB/src/log.c" \
  -o "$OUT/codec_config_test" -lpthread
"$OUT/codec_config_test"

gcc -g -O1 -fsanitize=address,undefined -fno-omit-frame-pointer -Wall \
  -I"$LIB/include" "$HERE/packet_stats_test.c" "$LIB/src/packetstats.c" \
  "$LIB/src/thread.c" "$LIB/src/time.c" "$LIB/src/log.c" -o "$OUT/packet_stats_test" -lpthread
"$OUT/packet_stats_test"

gcc -g -O1 -fsanitize=address,undefined -fno-omit-frame-pointer -Wall \
  -I"$LIB/include" "$HERE/frame_processor_test.c" "$LIB/src/frameprocessor.c" "$LIB/src/packetstats.c" \
  "$LIB/src/thread.c" "$LIB/src/time.c" "$LIB/src/log.c" -o "$OUT/frame_processor_test" -lpthread
"$OUT/frame_processor_test"

gcc -std=c11 -Wall -Wextra -Werror -I"$LIB/include" "$HERE/control_rtt_test.c" -o "$OUT/control_rtt_test"
"$OUT/control_rtt_test"

gcc -std=c11 -Wall -Wextra -Werror -I"$LIB/include" "$HERE/gkcrypt_window_test.c" -o "$OUT/gkcrypt_window_test"
"$OUT/gkcrypt_window_test"

gcc -g -O1 -fsanitize=address,undefined -fno-omit-frame-pointer -Wall -Wextra -Werror -I"$LIB/include" \
  "$HERE/gkcrypt_window_test.c" -o "$OUT/gkcrypt_window_asan"
"$OUT/gkcrypt_window_asan"

gcc -g -O1 -fsanitize=address,undefined -fno-omit-frame-pointer -Wall -Wextra -Werror -I"$LIB/include" \
  "$HERE/away_loss_policy_test.c" "$LIB/src/beta49_recovery.c" -o "$OUT/away_loss_asan"
"$OUT/away_loss_asan"

gcc -DNDEBUG -g -O1 -fsanitize=address,undefined -fno-omit-frame-pointer -Wall -I"$LIB/include" \
  "$HERE/hevc_reference_bounds_test.c" "$LIB/src/bitstream.c" "$LIB/src/log.c" -o "$OUT/hevc_reference_bounds_test"
"$OUT/hevc_reference_bounds_test"

ARMV7_CC="${ARMV7_CC:-/home/ubuntu/Android/Sdk/ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64/bin/armv7a-linux-androideabi24-clang}"
if [ -x "$ARMV7_CC" ]; then
  "$ARMV7_CC" -std=c11 -Wall -Wextra -Werror -I"$LIB/include" "$HERE/gkcrypt_window_test.c" -o "$OUT/gkcrypt_window_armv7"
  "$ARMV7_CC" -std=c11 -Wall -Wextra -Werror -I"$LIB/include" "$HERE/away_loss_policy_test.c" "$LIB/src/beta49_recovery.c" -o "$OUT/away_loss_armv7"
  "$ARMV7_CC" -DNDEBUG -g -O1 -Wall -I"$LIB/include" "$HERE/hevc_reference_bounds_test.c" "$LIB/src/bitstream.c" "$LIB/src/log.c" -o "$OUT/hevc_reference_armv7"
fi

gcc -std=c11 -Wall -Wextra -Werror -I"$SRC" "$HERE/audio_input_queue_test.c" -o "$OUT/audio_input_queue_test"
"$OUT/audio_input_queue_test"

gcc -std=gnu11 -g -O1 -Wall -Wextra -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I"$HERE/stubs" -I"$SRC" -I"$LIB/include" \
  "$HERE/audio_decoder_worker_test.c" "$SRC/audio-decoder.c" "$LIB/src/thread.c" "$LIB/src/time.c" "$LIB/src/log.c" \
  -o "$OUT/audio_decoder_worker_test" -pthread
"$OUT/audio_decoder_worker_test"

g++ -std=c++11 -Wall -Wextra -Werror -I"$SRC" "$HERE/audio_latency_test.cpp" -o "$OUT/audio_latency_test"

g++ -std=c++11 -g -O1 -fsanitize=address,undefined -fno-omit-frame-pointer -Wall -Wextra -Werror -I"$SRC" \
  "$HERE/audio_pcm_ring_test.cpp" -o "$OUT/audio_pcm_ring_test" -pthread
"$OUT/audio_pcm_ring_test"
"$OUT/audio_latency_test"

gcc -std=c11 -Wall -Wextra -Werror -I"$SRC" "$HERE/video_pacing_test.c" -o "$OUT/video_pacing_test"
"$OUT/video_pacing_test"

gcc -std=c11 -Wall -Wextra -Werror -I"$LIB/include" "$HERE/recovery_policy_test.c" "$LIB/src/beta49_recovery.c" -o "$OUT/recovery_policy_test"
"$OUT/recovery_policy_test"

gcc -std=c11 -Wall -Wextra -Werror -I"$LIB/include" "$HERE/away_loss_policy_test.c" "$LIB/src/beta49_recovery.c" -o "$OUT/away_loss_policy_test"
"$OUT/away_loss_policy_test"

gcc -g -O1 -fsanitize=address,undefined -fno-omit-frame-pointer -Wall \
  -I"$LIB/include" "$HERE/hevc_irap_recovery_test.c" "$LIB/src/bitstream.c" "$LIB/src/log.c" \
  -o "$OUT/hevc_irap_recovery_test"
"$OUT/hevc_irap_recovery_test"

gcc -std=c11 -Wall -Wextra -Werror -I"$LIB/include" "$HERE/takion_ack_test.c" -o "$OUT/takion_ack_test"
"$OUT/takion_ack_test"

gcc -std=c11 -Wall -Wextra -Werror -I"$LIB/include" "$HERE/takion_av_drop_log_test.c" -o "$OUT/takion_av_drop_log_test"
"$OUT/takion_av_drop_log_test"

gcc -std=c11 -Wall -Wextra -Werror -I"$LIB/include" "$HERE/ctrl_pin_counter_test.c" "$LIB/src/ctrl_pin_counter.c" -o "$OUT/ctrl_pin_counter_test"
"$OUT/ctrl_pin_counter_test"

gcc -g -O1 -Wall -Wextra -Wno-unused-parameter -I"$LIB/include" "$HERE/takion_send_expiry_test.c" \
  "$LIB/src/thread.c" "$LIB/src/time.c" "$LIB/src/log.c" -o "$OUT/takion_send_expiry_test" -lpthread
"$OUT/takion_send_expiry_test"

# Exercising actual AV parsing and both crypto paths, not only version constants.
gcc -std=gnu11 -g -O1 -ffunction-sections -fdata-sections -fsanitize=address,undefined \
  -fno-omit-frame-pointer -Wno-deprecated-declarations -I"$LIB/include" \
  "$HERE/takion_v20_test.c" "$LIB/src/takion.c" "$LIB/src/ecdh.c" "$LIB/src/gkcrypt.c" \
  "$LIB/src/thread.c" "$LIB/src/time.c" "$LIB/src/log.c" "$LIB/src/beta49_recovery.c" \
  -Wl,--gc-sections -lcrypto -lpthread -o "$OUT/takion_v20_test"
"$OUT/takion_v20_test"


# Actual audio receiver: redundant frames must reach the jitter buffer before newer sources.
gcc -g -O1 -Wall -Wextra -I"$LIB/include" "$HERE/audio_fec_order_test.c" "$LIB/src/audioreceiver.c" \
  "$LIB/src/packetstats.c" "$LIB/src/thread.c" "$LIB/src/time.c" "$LIB/src/log.c" \
  -o "$OUT/audio_fec_order_test" -lpthread
"$OUT/audio_fec_order_test"

# Verify reason counters without changing AV reorder policy or wire-loss feedback.
gcc -std=gnu11 -Wall -Wextra -I"$LIB/include" "$HERE/reorder_discard_reasons_test.c" "$LIB/src/reorderqueue.c" -o "$OUT/reorder_discard_reasons_test"
"$OUT/reorder_discard_reasons_test"

# Local V20 frame-index ordering: verify actual receiver, not a stub decoder.
gcc -g -O1 -Wall -Wextra -I"$LIB/include" "$HERE/local_audio_frame_order_test.c" "$LIB/src/audioreceiver.c" \
  "$LIB/src/packetstats.c" "$LIB/src/thread.c" "$LIB/src/time.c" "$LIB/src/log.c" \
  -o "$OUT/local_audio_frame_order_test" -lpthread
"$OUT/local_audio_frame_order_test"

# Actual post-authentication V20 AV dispatcher: mixed audio/haptic indices.
gcc -std=gnu11 -g -O1 -ffunction-sections -fdata-sections -Wno-deprecated-declarations -I"$LIB/include" \
  "$HERE/takion_local_audio_dispatch_test.c" "$LIB/src/reorderqueue.c" "$LIB/src/gkcrypt.c" \
  "$LIB/src/beta49_recovery.c" "$LIB/src/thread.c" "$LIB/src/time.c" "$LIB/src/log.c" \
  -Wl,--gc-sections -lcrypto -lpthread -o "$OUT/takion_local_audio_dispatch_test"
"$OUT/takion_local_audio_dispatch_test"
