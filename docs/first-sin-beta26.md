# First Sin v59 Beta 26

Baseline: successful Beta 25 commit 3f181fee5ebdd18874b55e43c73e4cbeea62fb27.

* Recently Played remains visible even if the PSN endpoint returns an error or no titles. It shows the last account-specific cache while refreshing and reports failures without token/account details. Registered, ready LAN consoles' advertised running titles are stored separately with actual observation dates, not fabricated history. A local observation is explicitly labeled and may be a different console profile. Console selection continues to connect, not launch a specific title.
* Stream HID monitoring takes precedence over the optional home battery report; the latter has a 250 ms deadline. The foreground recovery route requests a 16 ms start-to-start Bluetooth cadence with an 8 ms minimum gap; healthy polling and output windows are unchanged. Real report timing remains measured; this is not a hardware polling-rate or controller-to-screen guarantee. Focus recovery wakes a sleeping poller, not an in-flight HID read.
* Inline analog sends count in measured paced dispatch cadence. Android Game Mode is reported through the public API; Samsung Game Booster activation is controlled by the device and user. No hidden Game Booster API or forced mode.
* No PIN authentication, app ID, signing, encoder control, audio or video configuration change.

## Device validation
1. Install over Beta 25. Verify 1080p60 HEVC, home and away sessions, PIN and PiP.
2. On a registered, discoverable console running a game, return to home and open Recently Played. Close/reopen the app; local observation survives. Tap Refresh, verify PSN success, empty or error is accurately reported. Verify local/away route selection.
3. With DualSense Edge over Bluetooth, test startup, fast inputs and back buttons, enter and exit PiP, repeat after Bluetooth reconnection. Compare actual Android input timing, GET_REPORT response timing and dispatch timing, not configured Hz. Verify haptics, lightbar and triggers.
4. Check the session log for platform Game Mode, and independently confirm Samsung Game Booster UI on the phone.
