# First Sin v59 Beta 49.22 revision 7 — quick menu staging report
Base: revision 6, code 666, commit 2023e1d69f346dcba1cf9379d3034126155245d6.
This is source staging, not a release or signed APK. Do not distribute as revision 7.
 
## Source changes
- Extend the existing First Sin side panel, preserving mapping, audio, picture, XR and controller diagnostics. TV remote Center/Menu, controller D-pad/Cross/Circle, and existing Edge Fn+Options shortcut. Opt-in Mute button shortcut for controllers whose HID reports expose it; otherwise unchanged. The opt-in reserves Mute instead of a previous mapping, with microphone control still in the menu.
- Resume, deliberate PS button pulse, mic, performance overlay, haptics/rumble (not adaptive trigger effects), lightbar, color format, bitrate, existing three video pacing modes, sleep and disconnect. Rest mode calls the existing chiaki_session_goto_bed API. Both destructive actions require a second explicit confirmation in the same focus-managed panel.
- Color/bitrate selections are saved for a **new** connection; no claims of live codec/bitrate renegotiation. Existing caps still apply. Existing video pacing updates the native atomic pacing value, only applicable when low-latency output is active. No audio path retuning. Haptics and lightbar toggles are session-scoped, not default policy changes.
- Suppress normal controller submissions at the final JNI boundary while the panel is open, clear cached controller inputs on closing, and permit only an explicit menu PS button pulse as an exception. Existing PIN UI and protocol unchanged; the menu guard refuses all non-connected states.
- Unit test QuickMenuPolicyTest covers no takeover on non-connected/modal states and opt-in Mute masking.

## Outstanding / not verified
- Android Gradle build and JVM tests could not run locally: Gradle 8.11.1 distribution unavailable and network connection refused/unreachable. git diff --check passed. No device test. No signed build or version code increment.
- Test Pocket TV and S22 Ultra input ownership (remote, Edge, standard DualSense, Bluetooth HID, focus loss, held controls, PiP and PIN), rapid PS pulses, mic permission, sleep request, cancellation and disconnect. Check haptic off/on including classic and HD, stop motor and restore lightbar through recovery; verify no default-path regression. A hardware LED or console response is not confirmed by a successful request.
- User's broader revision 7 scope still needs verified console-adaptive bitrate modes, higher local caps/presets, four latency profiles, FEC and adaptive pacing switches; this staging patch retains existing three frame pacing choices and existing bitrate policy. Do not claim those broader features are present.
- Preserve applicationId, signing, D-pad PIN, HDR10, the 49.21 audio target and Bluetooth feedback defaults. No changes to version/signing/PIN or audio source paths here. Actual audio and latency invariants require device retest.
