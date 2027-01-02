# First Sin v59 Beta 49.22 — Revision 7

Source baseline: Rev 6, commit `2023e1d69f346dcba1cf9379d3034126155245d6`. Version code 669; same app ID and signing configuration.
PR #27 remains a draft. No merge or deployment is requested.

## In-stream quick menu

Google TV remote Menu/OK and the existing configurable DualSense Edge Fn + Options shortcut open the local panel. Resume, PS button, mic, performance overlay, color, haptics, lightbar, bitrate/latency, Rest Mode and disconnect are available. Rest Mode and disconnect require explicit confirmation. The advanced panel retains picture, audio, XR, controller mapping, diagnostics, gear placement and previously available tools. Video/audio stay running while the menu is displayed.

A dedicated PS pulse is the only deliberate gameplay exception. Input suppression sends neutral on both transitions, clears deferred input, and blocks menu-held raw HID/joystick controls until they are released. Authentication/PIN routing is not modified.

## Latency profiles

| Name | Stored ID | Early-frame smoothing cap |
| --- | --- | --- |
| Ultra Low | 2 | 0 ms |
| Low | 1 | 2 ms |
| Balanced | 0 | 6 ms |
| Stable | 3 | 8 ms |

The first three IDs preserve the original behavior. Existing decoder low-latency mode permits live pacing selection; with that creation-time mode disabled, selection is saved for the next session. Profiles do not change audio, codec, FSR or controller polling. Stable does not increase queue capacity.
Codec/HDR and bitrate choices that require a negotiated video profile explicitly apply to the next session; the current stream is not restarted. PS4 retains H.264. Rev 6's learned Auto Bitrate, local/away distinction, separate requested/received rate reporting, FEC, audio and video recovery paths remain intact.

## Thermal-aware intelligent Auto Bitrate

- Standard local Auto remains bounded to 20 Mbps. Quality-priority local Wi-Fi starts within 30 Mbps; only an identified strong 5/6 GHz or Ethernet path, ten minutes of cool, clean loaded evidence and fresh low RTT can earn further 5 Mbps next-launch probes (40 Mbps TV, 50 Mbps handheld). No increase based on quiet video or missing thermal data.
- Android throttling status is sampled at startup and monitored via a single listener. Warm device tiers lower the next-launch Auto budget; active FSR is bypassed at moderate status (or sustained simultaneous RTT/decode pressure) for the rest of the session, without changing saved settings. Critical status ends the client stream gracefully, leaving the console awake. No device safety guarantee is implied.
- The live advisory rate steps down under heat or sustained processing pressure. This is not a live encoder command: the protocol's existing launch bitrate and console-controlled VBR remain distinct from actual received bitrate. No artificial loss, codec replacement, frame generation or new ceiling controls.
- Logs correlate thermal severity (not Celsius), requested/received bitrate, RTT, decode and drops. Unknown status blocks high-rate probes; Away path learning is not trained on thermal/processing pressure. Manual selection remains intact unless critical protection stops the client.
- Real-device thermal testing is still required. The comparison clips suggest the link can deliver brief high bitrate bursts; they do not demonstrate sustained thermal safety.

## Manual quality presets (versionCode 669)

The verified 668 APK remains the thermal/Auto baseline. The existing bitrate picker and in-stream timing panel now include 17, 29, 58 and 92 Mbps manual requests in addition to their previous choices. More than 50 Mbps requires explicit confirmation (including custom values); confirmation may raise the saved Home manual maximum to the selected rate, never the Away maximum. No selection forces the delivered bitrate.

Experimental high-rate manual requests are reduced at launch on warm or unknown thermal status. A request still above 50 Mbps cannot start without a monitored normal thermal status; severe heat or lost thermal monitoring during such a stream ends it without sleeping the console. Normal manual requests and Auto retain the 668 policy. Controls explicitly save for the next session; separate live encoder control remains unverified and is not added.

## Verification

Host C video pacing regression includes all four modes and 10,000 synthetic frame intervals per mode. New JVM tests cover preference ID migration, held-input release, stale PS-release cancellation and quick-menu disconnect confirmation. Complete CI regression tests and signed APK verification are required before release.

Physical test pending: Pocket TV Pro 1080p60 HEVC, FSR off, fixed 15 Mbps, followed by Auto; 10 minutes each, compare against PXPlay and Rev 6. Test menu open/close with held controls, pin entry, Bluetooth/USB Edge, Rest Mode, phone, XR, HDR, PS4 and Away separately. No real-device performance claims are made here.
