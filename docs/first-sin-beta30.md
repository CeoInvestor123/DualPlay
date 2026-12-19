# First Sin v59 Beta 30 — Amlogic resume picture and Auto bitrate

Baseline: verified Beta 29 commit 8c8a194fcb7193311018cca0ff82c9d9f0d522b6.

* After Home, and also after FSR direct fallback without pressing Home, First Sin recreates `c2.amlogic.hevc.decoder`. The new codec never received the HEVC VPS/SPS/PPS parameter sets, so Amlogic accepted the recovery IDR and produced 0 frames. Both paths call `setSurface(null)` then `setSurface(new)`. Beta 30 caches the latest profile header and in-band parameter sets, then on every recreated `AMediaCodec` feeds them as `csd-0`, as `BUFFER_FLAG_CODEC_CONFIG` at start, and again immediately before the next picture (the recovery IDR).
* Auto bitrate no longer treats a clean short or low-demand 2000 kbps history as a path cap. Requested and received rates stay distinct in the log.
* Session logs sit at the top of Settings. Gameplay volume, auto screen rotation, color-coded controller battery/headset diagnostics, and clearer Recently Played loading/error states are included. Existing DualSense, FSR, Game Mode, PIN, PiP, and history features are preserved.

## Device validation

1. Install over Beta 29 on the RayNeo Pocket TV Pro. Start a 1080p60 HEVC session. Confirm the picture returns both after Home and after an FSR direct fallback (`sustained rendering overruns`). Session log should show cached codec-config replay after `Video decoder attach` and again immediately before the next picture. `decoder_fps` must leave 0.
2. On clean 5 GHz local Wi-Fi, confirm Auto is not pinned to 6000 kbps by a previous 41 s / 2000 kbps / 832 kbps peak history entry.
3. Confirm DualSense input, audio, rumble, PIN login, PiP pause/resume, and PSN sign-in still work.
