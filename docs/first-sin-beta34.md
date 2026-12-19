# First Sin v59 Beta 34 — Pocket TV focus, Home mockup, and fluidity

Baseline: 59-Beta33 commit 928549896f5c409d281c9f845eb6d535780baf73.

* Mapping, Lightbar, and Controller diagnostics are fully D-pad reachable on Android TV, with initial focus, cyan highlights, Left/Right adjustment, and Back returning to Stream options.
* STATUS / MINI stay clear of the open Stream options pane. Size and corner controls are visible in Stream options. MINI labels no longer clip, and battery / network keep the last live reading.
* Home on Android TV mutes game audio while the session stays alive. DualSense / Edge state is retained across Home → resume.
* Home follows the First Sin mockup: compact header, network + Local first, numbered console legend, Recently Played grid with per-game console picker, and Home / Controller / Performance / Settings tabs.
* Expired PSN history shows a focusable Re-sign in action; Refresh opens sign-in when no refresh token is available.
* Pocket TV fluidity: cheaper TV focus rings, slower mapping live polls on TV, cached downsampled cover art, and skipped DualSense card overdraw on television.

## Device validation

1. On the RayNeo Pocket TV Pro, open Stream options and enter MAPPING, LIGHTBAR, and Controller diagnostics with the TV remote. Confirm D-pad + OK reach every control and Back returns cleanly.
2. Toggle STATUS and MINI, open Stream options, and confirm the overlay stays readable. Change size and corner from Stream options. Confirm MINI shows full Battery / Network labels.
3. Press Home, confirm game audio mutes without stutter, then resume and confirm DualSense Edge stays connected.
4. Check Home layout, Recently Played console picker, Local first, and PSN Re-sign in.
5. Confirm 1080p60 HEVC, PIN login, PiP pause/resume, XR Glasses Mode, and local + away Remote Play still work.
