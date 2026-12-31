# First Sin v59 Beta 49.16 — performance candidate

Base: ed53712176e5f587a3a4e29bfe6b4fa84b196563 (49.15, versionCode 654). Session merge 5047cca18c778e9c has this feature parent. Keep draft PR #27 unmerged. Package, signing gate, PIN, controller, PSN and XR flows unchanged.

## Source findings and changes
- The 49.10-to-49.15 comparison shows no decoder initialization changes in video-decoder.c; the worker/pacing policy changed. Restore release of ready output before additional input submission; retain bounded FIFO and recovery, no reference-frame discard. This is a candidate, not a proven root cause.
- Parse in-band codec parameter sets once outside the RX queue lock, preserving existing Annex-B extraction and cache/replay behavior. Exact ingress rejects still counted; log only first and each 64th. Network RTT is not RX-handler wall time and no RTT correction is applied.
- Use exact unity-rate PCM bulk copy when the read position is integral; adaptive interpolation, starvation protection, emergency crossfade and audio targets remain unchanged. Avoid lowering headroom blindly while underflows are reported.
- FSR timing UI publishes at most four times per second and never queues more than one timing task; per-frame GPU/overrun sampling and existing direct surface fallback unchanged. Direct FSR-off route recommended for Pocket TV baseline. No native 4K claim.
- Existing freeze/keyframe/decoder recovery paths retained; new source changes target queue contention and output release. No authentication, input scheduling, transport or XR changes.

## Evidence limits
The available saved log named first_sin_session_log-5.txt identifies as 49.9, not 49.14; the other saved session log predates 49.15. The synced CSV duplicates match but have no build identifier in their columns. From 112 foreground rows >=10 s, arithmetic means of sampled windows are decode 5.166 ms, surface release 57.569 fps, audio queue 51.992 ms, ACK RTT 11.321 ms. Max observed window ACK RTT 192.289 ms, max audio queue 118.3 ms, final cumulative stutter gaps 33. This is not a frame-weighted mean or confirmed 49.15 session. The 49.10 reference (3.9 ms decode, 22 ms audio) and prior 49.15 four freezes in about two minutes are user-reported.

## Verification
Native and JVM regressions then signed CI with package, certificate, version code 655, alignment, ABI and SHA-256 checks. Hardware protocol: Pocket TV Pro direct, 1080p60 HEVC, same console/network/settings, ten minutes gameplay; then FSR separately, XR, S22 local/away, PS4 and PS5, controller input/PiP. Compare fresh matching log and CSV excluding startup/background from steady-state. Targets <=4 ms mean decode, 20–35 ms queue, stable 60 fps, 1–2 ms ideal local RTT, zero freezes, reduced RX wall time, responsive controller. Results pending device test. No fabricated hardware polling.

