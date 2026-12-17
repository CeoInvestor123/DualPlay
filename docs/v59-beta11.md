# First Sin v59 Beta 11 — feature and appearance pass

Base: Beta 10, commit 1c490e52d17af5a806b25543acbc7aca56404566, successful signed build 50123618255.

## Changes
- Original eclipse/play launcher artwork and matching home screen mark; no third-party game artwork included.
- Optional controller shortcuts and touch digit grid for the existing masked four-digit login PIN dialog. Left/up/right/down = 1/2/3/4; square/triangle/circle/cross = 5/6/7/8; R1/L1 = 9/0. Options submits a complete PIN; Create erases a digit. Existing manual typing, explicit confirmation, leading zeros, and authentication callback preserved. No PIN logging. Verify key-event delivery on actual DualSense/Edge; controllers reporting D-pad only as hat axes may require follow-up.
- No changes to streaming, PiP ownership, native networking, authentication protocol, application ID or signing.

## Next stability pass (December 18–19)
User confirmed Beta 10 suspends gameplay controls on PiP entry and restores them on fullscreen return. Preserve that behavior. Slight sluggishness and audible delay remain. Latest log: 31 audio telemetry windows; mean of window means 63.8 ms queued before output, maximum reported 138.9 ms, target 35–65 ms; final logged cumulative 303 underflow callbacks and 17 catch-ups. Queue depth is not total audio latency. Investigate audio timing and underflows before reducing the target further.

- [ ] Repeat PiP transitions and Bluetooth reconnect; test Edge Fn/back buttons and haptics.
- [ ] Audio latency, queue starvation, A/V synchronization, and audio catch-up behavior.
- [ ] Input dispatch consistency and end-to-end responsiveness.
- [ ] RTT spikes, release gaps, frame pacing, decoder and recovery diagnostics.
- [ ] Genuine encoder target changes and adaptive bitrate, bandwidth estimation.
- [ ] Wi-Fi/5G/LTE handover and local/away connection reliability.
- [ ] Android/Google TV device layout, remote focus and controller testing.
- [ ] Verify appearance and login PIN controls on S22 Ultra, including D-pad and shoulder mapping, repeat-key suppression, submit/erase, wrong PIN retry, and keyboard fallback.

Keep 1080p60 HEVC, application identity, signing, existing settings, and existing features. Only user-authorized artwork should replace the original temporary emblem.
