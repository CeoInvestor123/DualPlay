# First Sin v59 Beta 12
Base: Beta 11 (1dbae437327c9c63f598b06f660276ddedd8f447).
- Session Logs first in Settings; share latest redacted log with performance CSV from the logs page.
- Reset learned bandwidth clears only the separate bitrate/history preferences and last auto request, not console registrations, user settings or PSN credentials.
- Away histories and learned rates scoped per hashed console DUID and path/radio family; no fallback to legacy cross-console estimates. Cold start and user-set upload/radio ceilings retained. Shorter low-rate recovery probe after 30 seconds of verified clean payload, only for requests at or below 4 Mbps. Native congestion feedback still represents measured packet counts; live advisory remains bounded by launch request and is NOT an encoder command.
- Bound repeated missing-keyframe request cooldown to 1.25 s instead of 2 s; initial retry timing unchanged. Intended to reduce prolonged recovery freezes; actual console/network behavior requires testing.
- PIN mapping matches requested digits, white keycaps within First Sin styling; force masked text selection to end and LTR. Existing four-digit auth callback unchanged; no PIN logging. Physical controller trigger/hat-axis delivery still needs testing.
- Cat-Den baseline: 74.5s, mean RTT 30.2ms, mean received 532 kbps, console target mean 2019 kbps, loss 4.7%, mean release FPS 35.7, max gap 1722.85 ms. Do not claim latency or encoder improvements until new device measurements. Retain audio buffer policy to avoid exacerbating starvation under current loss.
- Preserve original signing workflow, application ID, Android TV and all Beta 11 features. Verify with existing CI and device tests.
