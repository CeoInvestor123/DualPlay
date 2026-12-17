# First Sin v59 Beta 9 validation
Base: successful Beta 8 source commit 5baf66bb49380b2b29fdd9de8d584c6613dacc77 (workflow 50003127545).
Beta 8 source had Beta 7 APK metadata; Beta 9 uses version code 599 and the existing application ID and pinned signing certificate.

## Test on Galaxy S22 Ultra, Android 16
- Connect the DualSense Edge via Bluetooth. Use the same 1080p60 HEVC profile and gaming scene for comparisons.
- Verify buttons, both sticks, triggers, back and function buttons, touchpad, mic and controller feedback on initial connection.
- Expand and collapse PiP at least five times, including automatic PiP and manual PiP. In PiP, phone navigation must not control the console. On return, test buttons then sticks, and sticks then buttons. Repeat Bluetooth reconnect and USB, if available.
- Compare Android input timing, JNI dispatch latency, and request/read latency from HID polling logs. These are distinct measurements; none is end-to-end controller latency.
- Compare delivered bitrate, console-reported target, advisory estimate, genuine ACK RTT, surface release gaps and audio queue/underflow logs. An advisory bitrate estimate does not command the console's encoder. PiP no-surface time is separate from network congestion.
- Check local and PSN away connections and installation over the current app, without uninstalling or changing PIN authentication.
