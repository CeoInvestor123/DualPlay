# First Sin v59 Beta 49.19 — Local audio / RX recovery

Version code 658. Base: Beta 49.18 development commit 38c05dcf. Same app ID,
signing requirements, Takion versions, measured MTU, video decoder and pacing,
controller, XR, PIN, FSR and existing Away audio policy.

## Changes
- Local audio sink copies encoded Opus into a bounded four-frame queue and
  returns before MediaCodec input waits. A worker owns configuration and input
  submission; old/expired work is discarded, header ordering and shutdown are
  synchronized. Existing synchronous Away input is retained for this test.
- Local low-latency PCM target is fixed at 20 ms, with 35 ms normal trim
  watermark and up to 45 ms temporary resume/starvation allowance. Preserve
  49.18's prompt PCM publication; restore the 49.10 Local per-frame playback
  loop (not a wholesale undo of the audio improvements). Trim stale staged/ring
  PCM and clear old playback backlog on route reopen. Away continues its
  existing adaptive buffering. Explicit output-buffer settings remain intact.
- Separate encoded queue depth/wait/discards, PCM ring/staging occupancy,
  output presentation estimate, missing frames and existing underflow counts in
  diagnostic logs. These are component measurements, not acoustic A/V skew.
- Timestamp live control ACKs immediately after UDP dequeue, before parsing and
  send-buffer locks. Keeps exact original-transmission sampling; still includes
  any OS receive-queue delay, not hardware arrival. Do not fake RTT or change
  congestion counts. Clarify that existing wire fields are sent feedback,
  not independent physical network loss.
- Video/haptic processing architecture and bitrate policy deliberately unchanged
  so this test isolates Local audio and ACK measurement.

## Test
The host regression suite exercises bounded queue FIFO/ownership/age, blocked
MediaCodec with responsive receive callbacks, configuration order, Away path,
shutdown, PCM ring discard/wrap and concurrency, Local/Away policy, exact ACK
dequeue timestamp and previous native decoder/packet tests. CI performs Android
unit tests, APK assembly, certificate/identity/ABI verification.

Physical hardware acceptance remains pending: Pocket TV Pro, identical
gameplay next to PXPlay, HEVC 1080p60, FSR off, fixed 15 Mbps for 10 uninterrupted
minutes. Startup and live ACK RTT are separate. Target median live RTT <=3 ms,
1–2 ms stretch goal, <=3 slow RX dispatches per 5 s, 20–35 ms typical PCM
queue, low output latency, <=4 ms decode, stable 60 FPS, no freezes and no
noticeable audio delay/crackle. Compare active gameplay rather than idle
menu payload. Export log and CSV; record subjective A/V sync and freezes.
Away and XR need separate smoke tests. Do not merge PR #27 without approval.
