# First Sin v59 Beta 49.22 — Revision 8 candidate

Baseline: verified CI for commit `ddc0a94ff94178a8a7144b839983525bbd6e6d70` (versionCode 669, Revision 7). Candidate versionCode 670. PR #27 remains draft and unmerged. Application ID and certificate checks are unchanged.

## Changes

- STATUS: smaller outer margins, internal padding, title gaps, line spacing and aligned two-column gutter on television. Medium occupies at most 60% of the usable TV width, large at most 66%; outer safe drawing and XR insets are preserved. Narrow displays use one scrollable column. All existing full status metrics and controller metrics are retained, as are the existing four-line small summary and mini strip.
- The default status corner is now top right; any explicitly saved corner still wins. Top mini strip sits against the safe upper edge. Touch sizing, corner changes and focus exclusion are preserved.
- Session Logs report actions now read QR download, Send Report, Save to Downloads, Copy in row-major order. Export, redaction, sharing and Universal Sync behavior are unchanged.
- Live Controls and Diagnostics have equal-width buttons while preserving controller artwork, headset and battery tiles. Diagnostics names the battery source (Bluetooth HID report in 10% steps or Android controller estimate); it does not normalize, invent or change measured values.
- Native streaming, thermal-aware Auto, manual presets, PIN entry, controller input routing, decoder, audio, Takion and FEC behavior are untouched.

## Verification

Added tests for TV/narrow-XR status geometry, corner preservation, list partitioning without losing metrics, a 960x540 dp TV layout with compact/detailed metrics, and QR/send/save/copy visual ordering on TV and phone. CI must pass native and JVM regressions, real signed APK construction and certificate/package verification before distribution.

Physical test pending: verify compact, medium, large and mini on Pocket TV and Pocket TV Pro (including VITURE glasses). Confirm Games/Media are visible, remote focus stays on normal controls, longer lines wrap and scroll, and saved corners remain. Check the session-report actions with the remote, Live Controls/Diagnostics, and compare actual battery source labels across charging/reconnect. Do not infer a hardware battery fix from the source label. Compare 1080p60 HEVC fixed 15 Mbps and 30 Mbps Auto sessions with the 668/669 baseline; separately test Away. No performance changes are claimed.
