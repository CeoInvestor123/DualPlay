# First Sin v59 Beta 49.22 Rev 11 (673)

Candidate on PR #27 only; do not merge.

## Scope
- TV/D-pad confirmation for all Session Logs export, send, selection and row actions; Universal Sync pairing, settings sync, opt-in and diagnostics controls; Settings rail, plus Home music, Session Logs, Live controls and Diagnostics header navigation.
- Universal Sync sends all retained **local** session logs and generated per-session CSVs, plus available controller, PSN and crash diagnostics in one encrypted redacted bundle. Supplemental-only reports can be sent without a gameplay session.
- Persistent preparing/sending/verified delivery status; success requires the peer's authenticated receipt after atomic storage. Paired local network and open, opt-in receiving screen still required. Rev 10+ wire compatibility preserved.
- Imported reports have independent bounded storage (16, duplicate imports deduplicated, refuse rather than evict at capacity). New local sessions and crash logging cannot displace or modify imported reports; peer reports are never echoed. Export the entire received bundle directly in Session Logs. Select all logs for a complete local export; clipboard remains explicitly excerpt-limited.
- Preserve the original 4 MB complete plaintext bound, bounded wire and redaction rules. Oversized reports are rejected, never silently truncated; select all and use QR or Save to Downloads.
- ANR prevention: session directory scan, crash read/clear/export, individual log/CSV export, clipboard preparation, local QR preparation, Universal Sync network/discovery start and cleanup off main thread; bounded sync socket deadline and concurrent clients; serialized listener handoff on rapid screen changes. Added a paired loopback transfer regression test that requires receiver opt-in and confirms full bundle storage and authenticated acknowledgement. No streaming/decoder/controller transport changes. The recorded Rev 10 ANR did not come with the Android stack trace, so its exact cause cannot be proven or claimed resolved until hardware retest.

## Device verification
1. Install the same signed Rev 11 APK on both Pocket TV and phone as an in-place update.
2. Open Settings > Universal Sync on each, pair on trusted Wi-Fi. On phone keep Universal Sync open and turn Receive session logs on (default off).
3. On TV open Session Logs, D-pad to Send all diagnostics to paired device, press confirm. Wait for verified delivery. Phone should report complete diagnostics received.
4. On phone open Session Logs, find Received diagnostics bundle and Share complete received bundle, or select it and Save to Downloads. Verify named sections for every retained session, each available performance CSV, PSN, crash and controller diagnostics. Do not send the separate PSN-only file.
5. Repeat with same data; ensure reception is atomic, no duplicate and local history preserved. Turn receiving off and confirm transfer refuses honestly. Check navigation including return to Settings and quick-menu PS/Color mode/Bitrate and latency/Disconnect confirmation. Verify classic MINI status and category style remain.
6. Reproduce the prior ANR path (open/close logs and sync repeatedly, switch UI pages, transfer/export while navigating). If it recurs export the Last crash details or entire bundle. Actual device stability is distinct from green CI.
