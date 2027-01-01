# First Sin v59 Beta 49.22 — revision 5
Version code 665; same app ID and signing certificate. Based on revision 4, e26366c218300d0fceec7194ad80a9b737c099bc. See [revision 4 full beta report](FIRST-SIN-BETA49.22-REV4.md) for all functional changes.

## Revision 4 CI failure and fixes
- Signed build 53102966885 failed linking arm64-v8a: undefined symbol ANativeWindow_setBuffersDataSpace in hdr_surface_hint. Native regression tests and permanent signing key validation passed. Add the NDK libnativewindow link dependency explicitly for both ABIs; API 28+ function is available at minSdk 31. HDR hints remain intact.
- JVM build 53102966886: 519 tests, 21 failures. One test retained an obsolete 3500 kbps expectation on clean 5 GHz; update it to 10000 and retain regression cases for 2.4 GHz and an explicit 3500 cap. The remaining 20 screenshot tests failed while fetching the Android SDK runtime, not while comparing UI output.
- Prefetch the exact Robolectric 4.14.1 API 34 instrumented runtime and API 35 compile/resource SDK (i7) with controlled retries, Maven Central mirror fallback, published checksum and ZIP validation. Cache the verified jars and set the supported local dependency directory/offline mode in both workflows; no tests excluded and no assertion-failure retries. Other Gradle dependencies retain ordinary resolution.
- No run-time change to bitrate, audio, controller, decoder or frame pacing logic. No developer signing change. Full CI and on-device testing still required; no APK claimed until signed build and JVM tests pass.
