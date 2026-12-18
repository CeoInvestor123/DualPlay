# First Sin v59 Beta 27 — PSN sign-in on Google TV and phones

Baseline: verified Beta 26 commit 6830500cffbb3ecb852c518445c7ef8ac1e9f6a7. User reported Sony sign-in works on the S22 Ultra and in PXPlay on Pocket TV Pro, but First Sin and BrowseHere fail on Pocket TV Pro. The exact server-side cause is not known.

* First Sin opens Sony's sign-in page inside the app by default on both platforms. The TV view uses the platform WebView identity and a dedicated login cookie policy and supplies reachable fresh sign-in and browser-choice controls. The phone retains its existing user-agent and cookie behavior.
* Fresh retry actually recreates the view after clearing the app WebView login session. Report main-frame transport/HTTP/TLS errors, renderer termination and selected subresource status codes without recording URLs, response contents, credentials or auth codes in the new browser diagnostics. TLS errors are cancelled.
* Preserve the optional browser flow; handle unavailable browsers; mask existing redirect field; strictly check HTTPS redirect host/path/port before extraction. No new token-transfer, login bypass or changed token scopes or endpoint.
* Same app ID, signer, PIN authentication, stream settings, Bluetooth and history behavior as Beta 26.

## Device validation

1. Install over Beta 26 on the S22 Ultra and Pocket TV Pro. On both, choose PSN sign-in and verify the Sony page appears inside First Sin, without opening a browser automatically. Use the legitimate PlayStation account and complete any Sony prompts normally.
2. On the TV, use remote directional buttons and select to reach the sign-in form, Retry, and browser-choice controls. Test a fresh sign-in session; verify both consoles appear after successful authentication.
3. Compare phone login and console discovery with Beta 26. Confirm local/PIN registration and Remote Play continue to work.
4. If Sony returns a server error, record the error category and WebView version from the session diagnostic log; never share sign-in credentials or redirect URLs. A server-side rejection may need a normal browser/system update or Sony support; this build does not bypass server decisions.
