# Implementation plan

1. Validate current projector state and collect redacted diagnostics.
2. Review provider, resolver and media preparation code against the confirmed `HTTP 200 / 0 byte` evidence.
3. Add or adjust safe stage instrumentation and regression tests.
4. Implement the smallest verified fix, with no risk-control bypass.
5. Run focused tests, full core/feature unit tests, all Debug Lint and API 34 connected tests.
6. Build a release APK with the existing keystore and verify certificate/version.
7. Install with `adb install -r` on `10.0.0.121:5555`, reproduce one episode, and record result.
8. Update research/spec, commit and push, then archive the task.

## Validation commands

```bash
./gradlew :core:testDebugUnitTest :feature:testDebugUnitTest --no-daemon
./gradlew :app:lintDebug :core:lintDebug :feature:lintDebug --no-daemon
./gradlew :app:connectedDebugAndroidTest :feature:connectedDebugAndroidTest --no-daemon
./gradlew :app:assembleRelease --no-daemon
git diff --check
```
