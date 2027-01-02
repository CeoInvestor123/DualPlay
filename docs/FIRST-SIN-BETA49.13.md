# First Sin v59 Beta 49.13 candidate

Based on the verified Beta 49.12 draft PR head. No merge. Original app ID, signing verifier, PIN path, Takion v20 fallback, settings, registrations and all existing stream capabilities are retained.

- Standard local Auto remains bounded at 20 Mbps; previous 49.12 probe eligibility is invalidated while keeping useful history. Higher-rate probing requires fresh, loaded ACK samples and a raw native session peak below the conservative 12 ms guard. This is an eligibility gate, not a midstream bitrate command.
- ACK counter deduplication, timestamp fallback for legacy statistics, unavailable samples, separate sampled RTT and native peak/startup metrics. The summary median is the latest 120 unique sampled observations, not the median of every native ACK. CSV remains compatible and may contain repeated latest observations.
- TV console choices above cards, explicit horizontal focus, equal controller action widths, black Edge grade, compact overlay and mapping focus on physical release; phone layout retained. Explicit stream End uses the existing idempotent asynchronous native shutdown path.
- Regression tests cover missing/duplicate RTT, raw spikes, reset and report distinction. Signed CI is required for release.

Hardware testing remains mandatory. This candidate does not establish 1–2 ms RTT, prove native RX scheduling improvements, resolve all root causes of decoder/audio freezes, or establish WAN performance parity. Test hardware navigation and controller event routing, XR, and repeated teardown/connection cycles. No proprietary PXPlay code or interface copied.
