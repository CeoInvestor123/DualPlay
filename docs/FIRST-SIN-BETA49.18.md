# First Sin v59 Beta 49.18 — Local audio latency candidate

**Version:** 59-Beta49.18 (657). Base: Beta 49.17, commit e72da1b97bbaa5895c09872df64f5c550a153c41. Use existing draft PR #27; do not merge.

## Hardware evidence

Pocket TV Pro, Bluetooth DualSense Edge, direct Local, 1080p60 HEVC, fixed requested 15 Mbps; session 2026-12-31 05:27 ET, approximately 215 seconds, build 656. Native summary: 2.64 ms unique ACK median, 14.563 Mbps console target, 9.445 Mbps delivered average, 0 network/assembly lost video frames, 54 release stutter gaps. 521 slow receive dispatches across 44 logged windows (~12 per window, median 9.5; target <=3). 4,763 audio underrun callbacks by last periodic report, 491 catch-up events including 484 emergency trims, 2,773 reorder skips (not wire loss), app PCM producer-window peak 188.3 ms, target reached 80 ms within ~30 s. Native frame-weighted decode average 3.89 ms; the one-frame 179.6 ms startup window was repeatedly sampled in the report. No wire losses were reported in the sampled congestion feedback windows; that does not establish the network is lossless under every condition.

## Changes

- Local low-latency adaptive target stays within 20–35 ms, including repeated starvation and changed RTT seeds. Isolated underruns add 2 ms, frequent ones 4 ms rather than 10 ms. Preserve Away's prior seed, catch-up, trim and underflow-target policy; initialize path classification before playback begins.
- Local emergency trim watermark ~45–55 ms normally; temporary 15 ms recovery headroom after recent starvation. Crossfaded trims retain target plus small burst allowance. This is a softly bounded PCM backlog, not a hard 35 ms instantaneous queue or end-to-end latency guarantee.
- Publish complete PCM frames immediately in an allocation-free, single-producer/single-consumer byte ring with the same physical capacity. Previously only complete 1024-byte chunks were visible, so a 1920-byte PCM block could leave 896 bytes withheld until more input arrived. Preserve FIFO ordering and full-frame alignment; no output-backend switch.
- Log maximum decoded PCM delivery gap and total missing PCM output frames alongside existing precise underrun and trim counters. Poll Oboe's monotonic presentation timestamp at most once per 5 seconds on the stats thread, never on the RX or real-time audio callback thread. Invalid/unsupported timestamp is unavailable. Estimated device presentation latency excludes the app queue and any external display/audio delay; it is not A/V skew.
- Session report distinguishes app queue from Oboe output estimate; use frame-weighted native decode-window averages and worst steady-window p95 (windows with >=60 frames, not a true session p95). Legacy CSV fallback retained.
- No change to Takion v20 transport, bitrate logic, video decoder/recovery, PIN auth, controller routing, XR or signing key. 49.17 rate-limited AV drop logs remain.

## Validation

Focused native policy and concurrent PCM ring tests pass locally, including AddressSanitizer/UndefinedBehaviorSanitizer (leak checking disabled in this host). A mocked-Oboe callback integration test passed using the real audio-output.cpp source; this is not an Android hardware test. CI runs the full existing native regressions, JVM tests and signed APK verification. Kotlin/report tests are added for CI; no local Android SDK/Gradle build. 
   
Required hardware test: install verified 657 over 656, fixed 15 Mbps, 1080p60 HEVC, FSR off, same scene/game, Pocket TV Pro + same monitor and DualSense Edge, 10 minutes uninterrupted; export log and CSV. Compare against PXPlay on the same rig, including repeated gunfire and reload sounds. No perceptible audio-video lag or audible dropout is required; lower buffer figures alone do not pass. Local median RTT <=3 ms (1–2 stretch); RX dispatches >=4 ms <=3/5s goal; mean native decode <=4 ms; steady 60 FPS; zero freezes. Review audio queue median/p95, output timestamp availability, missing PCM frames and reorder skips. If audio delivery gaps still dominate, investigate Takion audio sequence/reorder and decoder concealment separately rather than increasing local target to 80 ms. Test Away separately without changing its adaptive policy.

Do not publish as hardware-validated, claim actual A/V skew from the queue or merge the pull request without approval.
