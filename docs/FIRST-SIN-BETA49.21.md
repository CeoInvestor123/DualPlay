# First Sin v59 Beta49.21 — single Local audio ordering path

Candidate versionCode 660. Based on signed and verified 49.20 development commit e0eaccc508bfd5370ee7d1bb6d9e98a68cb88182. Keep draft PR #27 unmerged. Existing application/signing identity, authentication, video decoder, controller cadence, haptics, HDR/FSR/XR, packet statistics and congestion policy retained. Existing Gradle dependencies unchanged.

## Evidence from 49.20
The 103-second Local log contained 651 Takion audio capacity discards, zero video discards and 705 distinct downstream encoded queue overflows. The audio packet reorder residence averaged 99.4 ms (peak 589.1 ms), while sampled queue-to-codec submission averaged 1.34 ms and codec output averaged 2.35 ms. Reorder gaps appeared just after the first haptics packet. Shared packet-index behavior is a hypothesis, not a proven wire-protocol detail.

## Change
- For authenticated direct Takion V20 sessions with positive startup RTT <=8 ms, send ordinary audio through the existing stream-connection callback immediately to the audio receiver. Haptics remain on their existing immediate route. The MAC/decryption and packet-statistics paths do not change. Older protocols, unknown/high RTT and non-direct/Away keep the previous packet-index ordering.
- Local audio now has one bounded order owner, media frame_index. Offer redundant FEC units and source units before assessing a missing frame, keep the eight-slot frame window, and allow two later media indices for genuine reorder/FEC. Concealment calls retain the existing sink contract. Large frame discontinuities re-anchor instead of producing an unbounded concealment burst. Actual codec submission remains off RX in the 49.20 worker.
- Aggregate audio datagram/sequence diagnostics count gaps and recently observed haptics matching those slots. These observations are not wire-loss metrics and may be incomplete for reordered haptics or independent namespaces. No per-packet logs.
- Keep the 20 ms PCM target, existing Oboe output request/negotiated buffer, 16-slot/40 ms encoded worker and real Android MediaCodec unchanged. Test a smaller exclusive output buffer or native libopus only after isolating this upstream fix.

## Tests
Actual Local receiver tests cover out-of-order frames, same-packet FEC, duplicates, bounded genuine missing frames, large discontinuities, frame-number wrap, long contiguous multi-source packets and independent haptic delivery. Actual V20 post-authentication parser/dispatcher test establishes that a synthetic audio-haptic-audio index interleave dispatches all three immediately on the eligible Local path and retains prior Away queue behavior. Existing legacy FEC and Android decoder/PCM/crypto regression tests stay enabled. Signed APK still requires original cert, ABI, integrity, version, and real Media NDK import verification.

## Hardware validation
Repeat an active 10-minute Local 1080p60 HEVC session at fixed 15 Mbps, FSR off and same Pocket TV Pro/DualSense Edge. Leave haptics and adaptive triggers enabled for the primary test. Verify the frame-index ordering log, encoded drops, underflows/missing PCM, live RTT, FPS, decode and stutters; compare audible gunfire/reloads against PXPlay. The 49.20 haptics-off test is a useful A/B but disabling local rendering alone may not stop console haptic packets. Retest Away and legacy/PS4 paths. No physical performance improvement is claimed before measurement.
