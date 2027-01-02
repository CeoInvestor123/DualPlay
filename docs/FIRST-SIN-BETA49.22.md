# First Sin v59 Beta 49.22 — Bluetooth-first controller and RTT test build

Version: 59-Beta49.22 / code 661. In-place update over 49.21. Unchanged app ID, signing certificate, PIN and console registrations. Draft PR #27; do not merge without approval.

- Direct eligible Local feedback minimum interval selectable in Settings > Controller: 1 ms (49.21 baseline) or 4 ms. Restart session to apply. Away retains 4 ms; urgent history path unchanged.
- Request unbuffered events on current focused view as well as decor and surface, reapply on focus changes; existing recent-history/edge-preserving processing stays bounded. Log history offered versus processed and Android sample age; genuine Android timestamps measured for all active joystick sources. No hardware polling claim.
- Track Android joystick event through latest state selection, JNI and successful native state packet send. Includes app processing and sender wait; excludes physical controller scan, Wi-Fi transit, console processing and rendering. Millisecond source resolution. History packets, duplicate/synthetic states and unavailable source timestamps are not attributed.
- Request fastest unbatched controller motion sensors and log observed gyro sample cadence; existing sensor send cap stays in place.
- Bluetooth rumble deduplicates identical successfully sent pairs within 100 ms; existing 8 ms output cap, native haptic cadence, adaptive trigger path and stop transitions remain. Separate duplicate counter; no HD haptic changes.
- Control ACK RTT timestamps immediately before raw socket send (after GMAC; DSCP helper prep remains included) and immediately after userspace recv, before parsing. No kernel/NIC timestamp or estimated subtraction. Preserve blocking stop-pipe select and reorder deadlines. Log actual receive priority, one-decimal UI RTT, sampled recent min/p90 and rounded/truncated comparison only. No PXPlay rounding claim.
- Keep existing audio order, decoder, PCM buffers, video and haptics routing unchanged. Optional direct wired USB driver remains a separate 49.23 experiment.

## Test on Pocket TV Pro + VITURE display + DualSense Edge Bluetooth
Use PS5 Local, 1080p60 HEVC, manual 15 Mbps, FSR off, adaptive triggers ON, rumble ON, rumble from haptics 20%, intensity High, experimental HD haptics OFF. Same game scene as 49.21.
Run 10 minutes at 1 ms then 10 minutes at 4 ms, reconnecting between settings. Exercise sticks, button edges, touchpad and feedback. Export both session logs and performance CSV. Compare actual fresh ACK samples, event age, measured joystick event-to-state-packet send, gyro cadence, successful trigger/rumble and duplicates, audio overflow/stale/underflow counts and playback. Do not confuse network RTT with controller-to-screen latency. Compare PXPlay separately under matched options. Check PS4 and Away separately. Physical performance is not established by build or unit tests.
