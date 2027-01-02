# First Sin v59 Beta 49.9 — performance recovery

Base: verified Beta 49.8 (1bb0999b984d497dda09cd506237e45dc1d734b8).
All existing features, application ID, PIN authentication, signing workflow, Takion v20 and older protocol fallback are retained. Version code 648. No merging.

## Changes
- On low-latency cold start, check for available decoded output before draining a bounded input FIFO. Continue immediately after real input progress instead of always sleeping, and retain the existing 8/3-unit bounds and reference ordering. No new encoded-frame dropping.
- Apply the adaptive size/rate hints to platform low-latency decoder attempt 1 (including Amlogic), not just named attempt 0. Compatibility attempts 2/3 omit them.
- Keep the existing audio recovery, fast direct V20 audio reorder budget, low latency frame pacing modes, away jitter policy and IDR recovery.
- Time local Takion receive-handler dispatches >=4 ms, rate limited; these diagnostics are not wire RTT and do not change ACK measurements or packet ordering.
- Controller dispatch telemetry uses a bounded primitive ring and rolling sum rather than allocating pairs and scanning the entire window under an input-path lock. Controller mapping, physical/HID report routing, processing ceilings and button delivery are unchanged.
- Session report uses cumulative measured surface release gaps to estimate 1% and 0.1% low cadence; no cross-detach gaps, minimum 100 and 1000 intervals respectively. Bucket-boundary estimates are explicitly marked, not physical presentation. Old logs retain explicitly labeled CSV FPS estimates. First-frame CSV timestamp remains an estimate, not measured input-to-photon latency.

## Evidence and validation
Beta 49.8 recorded 0% sampled loss, ~3.8 ms median live ACK RTT but a 132.5 ms spike, a startup reject at ~297 ms and a 1.95 s release gap. The 49.8/49.7 runs used different Wi-Fi channels and RSSI; PXPlay's startup probe is not directly comparable to our live ACK reports. Identical latency or elimination of stutters cannot be asserted without device testing.

Test on Pocket TV Pro and S22 Ultra: same console, Wi-Fi band/channel and location; 1080p60 HEVC; same 20 Mbps manual bitrate before Auto testing; repeat stationary, fast motion, PiP/home return, controller reconnect and away sessions. Compare fresh ACK median/p95/max, RX handler timing, measured bitrate, recovery skips, first picture, session release cadence and audio queue. Test QR and standard log export, Universal Sync, navigation/mapping and PIN unchanged.
