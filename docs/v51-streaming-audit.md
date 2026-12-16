# DualPlay v51 cellular recovery
Base: v50-test commit 2e7844902470722fb2031e4c476a90ead0ed2290; successful signing workflow 49896872147.
Input: 2,074-line redacted session log, 2026-12-16. 1080p60 HEVC was requested at 2 Mbps; Qualcomm dedicated low-latency decoder selected, 596 kbps average payload, 12.14% average loss (31.94% peak), 379 lost frames in 38 seconds, 99 reorder timeouts, 10 emergency audio trims, 7 recovered/2 failed FEC frames, 17 IDR requests, one decoder input timeout. Console target 1941 -> 1500 kbps; not direct encoder control. 5G NSA -> NR preceded the loss burst, not proof of causation.

## Changes and limits
- Reorder: recovered gaps may expand the deadline to 40 ms; near-capacity queue gets an 8 ms pressure budget. No change to packet wire protocol; no assertion that missing packets can be recovered.
- Congestion: detect/log severe loss at native 200 ms report granularity, retain at most 600 ms of failed-report counts; do not fabricate loss or change wire cadence.
- FEC: honor zero parity, reject impossible erasure counts and invalid reconstructed padding, prevent post-flush mutation. No console-side parity adjustment.
- Keyframe: avoid repeatedly reporting the same absent frame range; bounded cooldown backoff when waiting for an intra frame. No direct keyframe guarantee.
- Decoder: nonblocking input polling with bounded retry, release codec lock so output can make progress, validate generation after detach; existing Qualcomm selection and frame pacing retained.
- Audio: earlier catch-up, high-water crossfade trim before full buffer, ring+stage telemetry accounting. Audio quality and latency need device verification.
- Handover: report first five cleanly attributed samples; exclude mixed-path measurements as before. Separate LTE/NSA/NR learning retained. A 500 kbps next-session probe after a long low-loss quiet session prevents a permanent low bitrate learning trap; path and home upload caps still apply.
- No resolution/FPS downgrade, protocol-version experiment, PIN change, application ID change, new signing key, or direct encoder adjustment. Advanced Bluetooth haptics remain unverified (log recorded zero frames; no evidence of a decoder or transport fix here). Existing frame pacing retained pending real device evidence.

Host regression tests use ASan/UBSan (leak detection excluded in host environment): decoder lifecycle with simulated input backpressure, packet statistics and reorder policy, FEC frame policy using stub parity decoder. Android compilation, certificate checks and Kotlin tests run in Actions; actual 4G/5G performance needs a same-scene device A/B test.
