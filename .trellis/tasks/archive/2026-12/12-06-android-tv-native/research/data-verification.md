# Data verification: Chromium upgrade reader

Recorded on 2026-12-07 (Asia/Shanghai). This records a focused Android instrumentation result, not full install-over or device acceptance. Root ran Gradle; the data worker inspected the resulting XML, logcat, manifest and external build log. The importer and its instrumentation test are frozen after this pass.

## Passed Android evidence

| Item | Observed result |
| --- | --- |
| Target | `:core:connectedDebugAndroidTest`, restricted to `ChromiumPreferenceImporterTest` |
| Device | `Hongguo_TV_API34(AVD) - 14`, Android 14 / API 34 TV emulator |
| WebView | `com.google.android.webview` 113.0.5672.136, code 567263634, from this run's logcat |
| Local time | 2026-12-07 00:44:21–00:44:22; XML timestamp `2026-12-06T16:44:22` UTC |
| Result | 1 test, 0 failures, 0 errors, 0 skipped; `BUILD SUCCESSFUL in 24s` |
| Test | `sameOriginReaderExportsOnlyAllowlistedPreferencesWithoutApplicationBundle` |
| External evidence | `/Users/saki/Downloads/hongguo-tv-reference/native-migration-ninth.log` |
| Generated evidence | `core/build/outputs/androidTest-results/connected/debug/TEST-Hongguo_TV_API34(AVD) - 14-_core-.xml` and the matching test logcat beneath that directory |

The test writes fixture values through a separate WebView at `http://127.0.0.1:49193`, checks that the seed script returned `true`, destroys that WebView, and then invokes the production reader. It asserts exactly three exported entries, exact country/series/popup-seen values, and exclusion of the `account-secret` fixture. Its isolated LocalStorage origin is cleared in `finally`.

The packaged instrumentation manifest has no `android.permission.INTERNET`. The passing result therefore exercises the in-memory same-origin reader without relying on a running HTTP service or network access. It does not test the production app's other HTTP clients.

Reproduction command for the root integration lane:

```sh
./gradlew --no-daemon :core:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=rocks.aston.hongguotv.core.data.migration.ChromiumPreferenceImporterTest
```

The passing working tree was on `v2`; no release commit was assigned by the data worker. Frozen source SHA-256 values:

| File | SHA-256 |
| --- | --- |
| `core/src/main/kotlin/rocks/aston/hongguotv/core/data/migration/ChromiumPreferenceImporter.kt` | `6c41ec4f076e2f6c8cc4ab62fd474a3696ffaa49a69e67e6209694215dec9cb3` |
| `core/src/androidTest/kotlin/rocks/aston/hongguotv/core/data/migration/ChromiumPreferenceImporterTest.kt` | `0c9fa39dade36b651db930060d0a828f693e20b2e5d8e93ce66a085849c1a9e5` |

## Confirmed failure mechanism and correction

Before the fix, the seed page already succeeded, but the production reader returned `null`. Safe device diagnostics then established `STORAGE_SECURITY`, `originMatches=false`, and finally `document=ERROR`: the reader was evaluating in an opaque browser error document instead of the requested origin. This was a document-loading failure, not absent user preferences or a reason to reset them. Neither the document URL nor stored preference contents were logged.

The reader had forced `LOAD_NO_CACHE` while blocking network loads and rejecting every intercepted request, including virtual main-document requests. A proposed exact-URL synthetic HTML response did not fix it: device diagnostics showed `localMainResponse=false`, so that fallback was never used. That ineffective path was removed.

The passing implementation restores WebView's in-memory `loadDataWithBaseURL` path with `baseURL=origin + "/"`, `historyURL=null`, and the default cache mode. For the controlled main document only, the request interceptor lets WebView handle its virtual base URL or `data:` request and retain the supplied base-origin metadata. All other intercepted requests receive 403. No `loadUrl` call, local HTTP server or application bundle is involved.

The final loading-policy change passed on the actual Android provider above. The cache-mode and virtual-document interception changes were applied together; this evidence does **not** independently attribute the provider's error document to either setting alone. The confirmed root mechanism is the lost same-origin document and resulting storage `SecurityError`.

## Preserved boundaries

- `blockNetworkLoads=true`; file and content access are disabled; external navigation and additional windows are rejected. Passing through an internal virtual main request does not enable network fallback.
- Only allowlisted loopback HTTP origins with a valid port are accepted. The reader must observe an exact matching `location.origin` before it can export values.
- Only `hongguo.account.phoneCountryCode`, `hongguo.lastAutoRecommendationSeries`, and `hongguo-notification-seen:<numeric UID>` may be exported. Per-value length limits remain in place; no account cookie/token or arbitrary LocalStorage key is exported.
- Diagnostics contain enums, booleans and a callback count. They contain no origin text, preference values or credential material.
- Reader failure leaves the migration incomplete and the source storage intact. Successful reads do not clear legacy LocalStorage; no silent reset is used.

Host-only JavaScript probes also passed for syntax, the three-entry allowlist, an opaque-document `SecurityError`, and mismatched-origin export rejection. Those probes are supplementary and are not substituted for the Android result.

## Still pending

- Same-package, same-signature installation over the supported old APK with real preserved app data.
- Production origin discovery through WebStorage and Chromium LocalStorage metadata, especially multiple historical random-port origins.
- Scalar conflicts, popup-seen union, partial-origin failure, interruption and repeated full migration under the production app identity.
- Production account/library/outbox/settings verification after upgrade and Android TV hardware acceptance. The emulator reader test does not establish C3 Pro playback or complete migration parity.

Root owns these wider acceptance scenarios and the delivery build identity. Keep M22 pending until their results are recorded.
