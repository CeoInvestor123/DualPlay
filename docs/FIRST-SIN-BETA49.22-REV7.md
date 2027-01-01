# First Sin v59 Beta 49.22 — Revision 7

Source baseline: Rev 6, commit `2023e1d69f346dcba1cf9379d3034126155245d6`. Version code 667; same app ID and signing configuration.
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

## Verification

Host C video pacing regression includes all four modes and 10,000 synthetic frame intervals per mode. New JVM tests cover preference ID migration, held-input release, stale PS-release cancellation and quick-menu disconnect confirmation. Complete CI regression tests and signed APK verification are required before release.

Physical test pending: Pocket TV Pro 1080p60 HEVC, FSR off, fixed 15 Mbps, followed by Auto; 10 minutes each, compare against PXPlay and Rev 6. Test menu open/close with held controls, pin entry, Bluetooth/USB Edge, Rest Mode, phone, XR, HDR, PS4 and Away separately. No real-device performance claims are made here.
