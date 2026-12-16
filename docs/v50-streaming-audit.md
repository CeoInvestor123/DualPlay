# DualPlay v50 streaming audit

Baseline: v49-test, 3bfafe8b6406d75e3df57ca7449c3a6c9cc878a8. GitHub Actions run 49891782499 succeeded.
Reference: user-supplied PXPlay diagnostic log (15,871 lines). Only public behavior/configuration was used; no proprietary code was recovered or copied.

## Observed behavior and changes
- PXPlay recent sessions requested 1920x1080, 60 fps, HEVC HDR, Auto bitrate, 2-frame video buffer and Qualcomm dedicated low-latency decoder. DualPlay preserves selected profiles (compare both at 1080p60 with the same supported codec and HDR setting).
- Dedicated decoder preference with configure/start/default fallback and optional standard post-start low-latency request. Android may silently ignore runtime parameters. Verify selected codec and latency on device. Low-latency disabled uses platform default.
- Minimum-latency frame pacing: only drain queued pictures older than 33.334 ms when a newer output is ready. Direct SurfaceView output retained (including HDR); this is not a fixed two-frame buffer.
- Adaptive video reorder deadline: 16–32 ms, expands after observed delayed packet recovery, decays after fast recoveries. Buffer capacity up to 128 packets; deadline bounds each missing-head wait, not total pipeline latency.
- Congestion: existing real packet-count feedback every 200 ms remains; discard failed feedback backlog after five intervals, log measured and transmitted counts separately. Auto reports genuine loss; manual loss policy unchanged.
- 5G NSA/NR and LTE histories already separate. Identified strong 5G cold launch may request 12 Mbps instead of 8 Mbps, bounded by current link hint, home upload cap, profile ceiling, and existing learned history. No resolution/FPS downgrade added. Cellular learning ignores handover-spanning intervals.
- Failed FEC excluded from usable video frame/byte counts; existing IDR and FEC recovery remain.
- Console target telemetry only changes on a present positive target; launch request, console-reported target, delivered payload, and advisory path estimate remain separate.
- MTU and RTT are measured by existing Senkusha startup probe and now logged together. No live reprobe on a connected socket implemented; do not interpret startup RTT as live RTT.

## Deliberately not implemented
- PXPlay's requestV20 is not proof of a compatible Takion wire revision. Existing Takion parsers accept 7, 9 and 12; PS5 stream uses 12 and PS4 uses 9. Do not change these to 20.
- Protobuf has a DebugOption/BitratePayload, but there is no verified outgoing encoder control path, compatible command negotiation or on-device proof. Do not send speculative debug commands. Native congestion reports influence console decisions; target changes do not prove client-driven encoder adjustment.
- GPU sharpening/upscaling would require a distinct GPU surface pipeline, color/HDR conversion and device benchmarks. Retain hardware compositor scaling and direct HDR output, not a claimed GL implementation.
- Existing independent Oboe audio staging/underflow handling and catch-up retained; no speculative audio buffer reductions.

## Verification
Native race and packet statistics/deadline tests run locally with ASan/UBSan (LeakSanitizer unavailable under the host's tracing); 300 surface cycles, zero explicit leaked codecs/windows and zero race failures. CI also runs native and selected Kotlin tests, verifies original configured certificate, applicationId, versionCode, versionName, label and APK alignment.
Real-console 4G/5G bandwidth, frame pacing, 1080p60 stability, HDR, and the decoder vendor runtime behavior remain device-test requirements. No PIN authentication changes.
