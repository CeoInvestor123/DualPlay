# First Sin v59 Beta 36 — launch ANR, First Sin emblem, Recover controller, bitrate recovery

Baseline: 59-Beta35 commit cd0681c48f185a82b63d2a4db4eab9d2b6ab6096.

* Pocket TV Pro Beta 35 launch failure was a main-thread ANR cascade (`Input dispatching timed out`), not an uncaught Java exception. Previous-exit / ANR-trace import, bounded redaction, PSN token reload and Home refresh now stay off the main thread. Home TV focus is requested only after the Home tab is attached and laid out.
* Restored the original purple-aura First Sin launcher icon, density mipmaps, Android TV banner, and Home header emblem.
* Stream options **Recover controller** now runs on TV remote Center/OK, shows inline status, and keeps D-pad focus in the options pane.
* Live advisory bitrate no longer slashes 35% on a brief loss burst or pins at 1000 kbps. Clean ~25–30 ms paths recover even when ACK RTT is temporarily absent or received bitrate is low on a static scene. Static/low-motion received bitrate is not treated as path capacity.

## Device validation

1. On the RayNeo Pocket TV Pro, cold-launch First Sin and confirm Home stays up past the PSN history refresh.
2. Confirm the launcher icon, TV banner, and Home header show the First Sin purple-aura emblem.
3. In Stream options, focus **Recover controller**, press Center/OK, and confirm recovery status plus continued D-pad navigation.
4. Stream away-from-home 1080p60 HEVC and confirm requested vs received bitrate stay honest, with recovery after brief loss.
5. Confirm PIN login, PS4/PS5, local + away Remote Play, XR Glasses Mode, MINI bar, and PiP pause/resume still work.
