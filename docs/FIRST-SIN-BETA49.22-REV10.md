# First Sin v59 Beta 49.22 Rev 10 — versionCode 672

Candidate on PR #27 only (unmerged), based on verified Rev 9 head 187559c20d24ac788508b4636fd42f6cfaf0fab6.

## Changes
- Restore the exact Rev 8 single-row MINI renderer as the default, including upgrades from Rev 9. Only the style preference is reset once; the user's chosen position, Off/Mini/Full mode, and all other preferences remain. Categorized remains selectable in Settings and in More options, with live application.
- Add direct PS button, Color mode, Bitrate and latency, and Disconnect quick actions. The previous More options routes remain. Disconnect and sleep retain confirmation.
- Clarify Android window sample rate versus active-motion event rate. Hardware HID polling remains explicitly unavailable; no fabricated rates or changes to input processing.
- Universal Sync explicitly sends all retained local session logs, their separate numeric performance CSV sections, controller diagnostics, and available PSN/crash diagnostics in one named redacted bundle. Incoming bundles are not treated as a single session timeline or sent back to the peer.
- Preserve the existing encrypted transport, 4 MB limit, authenticated receipt, paired host check, opt-in receiving, and preference sync behavior. New bundle sends require Rev 10 or later on both devices; Rev 10 still accepts legacy single-session transfers. On oversize, use selected local logs with QR or Save to Downloads; no silent truncation or partial-success acknowledgement.
- Keep Rev 9 home header, logs buttons, native decoder pacing, Takion, input, audio, thermal, XR and signing gates. No changes to app ID, version name, registration, PSN auth, signing key or streaming core.

## Jan 1 hardware evidence from user (Rev 9, build 671; no device identifiers)
- 22-second session: reported unique ACK median 2.43 ms, median decoded FPS 59.64, median loss 0%, median audio queue 20.0 ms, 20 underflow callbacks and 4 catch-ups.
- 268-second gameplay session: reported unique ACK median 3.31 ms, p90 7.8 ms, session maximum 151.06 ms; median decoded FPS 59.79, median loss 0%, peak interval loss 1.24%, median decode 5.35 ms, median audio queue 18.6 ms. 189 recovery skips, 3 input rejects, 2 network/assembly lost frames, 1,103 underflow callbacks, 227 catch-ups. Early decode outlier and ACK timestamp wrap-like values require separate investigation. These are diagnostics, not proof of audible sync or no freezes.
- PSN log: latest token refresh and IPv4 STUN succeeded, IPv6 STUN did not; duplicate refresh and historical PS4 list HTTP 400 requests merit isolated investigation. No protocol/authentication changes in this UI/sync revision.

## Release checklist
- Both PR CI workflows must succeed on the candidate commit; no skipped/disabled tests or weakened signing gate.
- Verify artifact build identity (672), both ABIs, signing certificate, alignment and SHA-256 using the existing signed workflow.
- Device validation remains necessary: Pocket TV and phone, XR low-glare, MINI top/bottom, both quick-menu layouts, PS button, Color, Bitrate and latency, Disconnect cancel/confirm, controller diagnostics, paired diagnostics transfer, export on receiving device, and Local/Away sessions.
- Keep PR #27 draft and unmerged.
