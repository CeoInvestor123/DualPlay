# First Sin v59 Beta 49.7
Base: verified Beta 49.6, 86cbce19c2895272cf17a8bc521f978a8fd66cb9.
Version code 646; package, permanent signing workflow and PIN path unchanged.

Pocket TV Pro 49.6 log: 167 s, 0% sampled loss, RTT median 3.30 ms / max 9.96 ms, one decoder reject at queue=4 while first picture pending, 64 recovery skips, 1.04 s longest release gap. Prior session was longer and had a different workload. Do not claim device performance until measured.

- Bounded cold queue window extended from 250 to 750 ms (8 units maximum, 3 after first picture or expiry). Cold worker drain is 4 units/pass; steady 3. No receive-thread wait or queue reordering. Distinguish FIFO limit vs allocation failure; return acquired unusable codec slot. Match sample-arrival timestamp on actual submission.
- Ultra Low Latency frame spacing cap reduced from 2 to 1 ms. Balanced/competition unchanged.
- Low-latency LAN audio: additional high-water reduction (75/95 ms floor; adaptive target/headroom retained), isolated underrun adds 4 ms vs clustered 10 ms. WAN policy unchanged.
- LAN Auto opt-in: fresh ACK observations only train history, keep display of latest valid sample; moderate long-session RTT holds the launch level or nudges 5% down when median reaches 2x target and prior peak was substantial. Existing severe RTT, loss, manual and quality-priority policies retained. Advisory is not an encoder command.
- App identity in stream logs (version, code, Git revision and redaction-safe prefix). Exact checkout and head hashes in signed artifact BUILD-INFO.txt.
- Takion V20 compatibility investigation: existing native connect selects parsers only for v7, v9 and v12. The PXPlay log alone does not document V20 wire protocol. Do not force version 20, invent packets, or claim support; retain PS5 v12 and PS4 v9. Further protocol implementation requires verified protocol information and separate interoperability validation.
- Full test workflow retries a dependency HTTP 429 once via the existing approved Maven Central mirror, without bypassing test failures.
