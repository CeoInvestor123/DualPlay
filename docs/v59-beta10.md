# First Sin v59 Beta 10

Base: Beta 9 (a34db48dc895d94e66fce5f2f7056c30019a6083), successful signed build 50112699962.

## Baseline (user-provided 2026-12-17 session CSV)
151 observations over 150.923 seconds, Wi-Fi throughout. Mean/median ACK RTT 6.71/4.875 ms, 95th percentile of observed values 14.53 ms, peak 57.159 ms. The ACK value is not end-to-end latency or necessarily one distinct ACK per row. Reported loss 0%; decoder/release FPS 59.75/59.74; mean decode delay 6.43 ms; 54 cumulative surface release stutter gaps and two late render drops. Mean audio queue 54.02 ms. Mean Android-to-JNI dispatch 0.536 ms (107 populated rows); 10 rows with Android input sampling but zero JNI submissions. Unchanged inputs are deduplicated, and PiP times are not marked, so this does not establish 10 seconds of lost gameplay input. Mean received payload 10.427 Mbps, peak 17.181 Mbps, console target 20.388 Mbps in all 150 populated rows; advisory 21 Mbps. No observed console target adaptation.

## Changes and limitations
- Keep the Beta 9 neutral PiP ownership and independent fullscreen recovery channels; block gamepad navigation in First Sin's own underlying activity during live PiP, not other Android apps. Touch and volume remain available. PiP gameplay is intentionally suspended because background Android input cannot be captured exclusively. The gate is cleared on exit, session termination, or activity destruction; stale activity teardown cannot clear a newer owner's gate.
- Foreground HID requests target 12 ms instead of 15 ms, with a minimum 5 ms interval after a slow read. Background remains 100 ms nominal. This is not hardware polling rate; measure actual input consistency on device.
- Avoid redundant allocation resizing in Takion's RX path, with unchanged packet lengths and ownership. Yield decoder scheduling after two ready output iterations rather than four; no new frame dropping rule. These are latency/contended scheduling optimizations, not demonstrated RTT or frame-pacing improvements.
- Allow the inflated audio buffer target to decay once 35 ms of buffered audio and three seconds of stability are present. Preserve starvation protection and existing gradual catch-up.
- Log every actual console target change. Existing native congestion feedback transmits real packet counts, not direct bitrate commands; bitrate advice is advisory and received throughput is scene-dependent. Do not infer live encoder adjustment from throughput alone.

## Device validation
On S22 Ultra: test a full gameplay session, enter PiP, try the controller on First Sin's home screen, then return fullscreen and verify both buttons and sticks. Repeat three times and close PiP to verify the home UI unlocks. Test normal home navigation, volume, touch, Edge Fn/back buttons, haptics, and Bluetooth reconnect. Compare 1080p60 HEVC Wi-Fi streams with matching scene and duration; inspect unmodified RTT, packet loss, controller samples and submissions, audio queue and underflows, release cadence, and console target/protocol logs.
