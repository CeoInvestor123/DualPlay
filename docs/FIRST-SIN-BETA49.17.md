# First Sin v59 Beta 49.17 — isolated AV drop logging candidate

Base: 25212ef6350387cae8bea2b86b4266bd1e5d1178 (Beta 49.16, versionCode 655).
Candidate versionCode 656. Keep PR #27 draft and unmerged.

## Isolated experiment
- On the Takion receive thread, count each AV queue drop callback exactly in a 64-bit cumulative counter. No per-drop formatting or logging.
- Emit a summary at most once per 5 seconds during active receive processing, and a final cumulative summary after AV queue cleanup. This counter measures queue discards, including teardown; it is not physical packet loss.
- Do not change AV queue ordering, reorder deadlines, wire loss measurement, Takion v20 negotiation, control ACK RTT sampling, PCM direct copy, decoder, FSR, audio latency policy, bitrate Auto policy, PIN/auth, XR, controller or app identity/signature.
- Native regression exercises the exact 11,541-drop workload, 5-second rate limit, interval/cumulative counts, no-drop intervals, short final interval and 64-bit/reset behavior.

## Hardware plan
Pocket TV Pro, PS5, Local, 1080p60 HEVC, FSR off, DualSense Edge, fixed 15 Mbps; at least 10 minutes of matching gameplay. Export session log and CSV; compare against 49.16 and verified 49.10 logs. Keep Auto history intact and test fixed 20 Mbps separately after the first controlled run.

Targets:
- Median ACK RTT <=3 ms pass; ideal/stretch 1–2 ms. Preserve raw peak and percentile measurements.
- Slow RX handler passes >=4 ms: target <=3 per 5 seconds (from ~27 in 49.16 per user comparison).
- Median reported packet loss 0%; distinguish queue drops/reorder skips from wire loss.
- Average decode <=4 ms, stable 60 fps; no observed freezes per 10 minutes.
- Stable audio queue 20–35 ms; substantially lower underflow rate than 49.16 (7,321 in 522 seconds), with fewer emergency trims.
- Test Away separately, without changing its protocol or policy in this candidate.

Performance is unverified until physical device tests. Signed CI must verify package, version, certificate, ABIs, alignment and SHA-256 before APK delivery.
