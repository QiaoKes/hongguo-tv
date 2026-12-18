# Implementation Plan

1. Freeze the current baseline. Record `4716e56` behavior, run focused provider/player tests and preserve a clean rollback point.
2. Add MyDouyin signer primitives and deterministic profile inputs in `MobileV5Signatures.kt`, with exact tests before wiring the provider.
3. Refactor provider identity holders and request route construction in `NativePlaybackProviders.kt`. Keep tab and V5 identities distinct, add ordinary alternate-host and MyDouyin fallback with bounded attempts and Retry-After gates.
4. Restore resolver ordering and provider memory semantics in `NativePlaybackResolver.kt`. Update tests for tab-first order, V5 fallback and bounded identity reuse.
5. Reconcile the built-in/dynamic playback profile only if the Kotlin profile parser and signed asset contract can express the new fields safely. Add provenance and compatibility tests for any asset change.
6. Preserve and extend `PlayerViewModelTest` for automatic failure stop and healthy EOF continuation. Do not change the user-visible failure safety contract.
7. Run focused tests for signatures, provider model, provider sequence and player behavior. Then run full core/feature unit tests and all three Debug Lint tasks.
8. Run connected Android tests on the API 34 TV emulator. Build a production Release APK with the existing keystore and verify certificate, version, ABI and hash.
9. Install the Release APK with `adb install -r` on the connected Hisense VIDAA/MT9655 projector. Confirm package identity, certificate, data preservation, launch and one risk-control/empty-model failure stop. Do not claim upstream recovery success if the server still returns empty models.
10. Review diff and source attribution, update the Android playback spec and task research, commit the implementation, push `main`, and archive the Trellis task after final verification.

## Parallel ownership

- Agent A owns `core/src/main/kotlin/rocks/aston/hongguotv/core/network/MobileV5Signatures.kt` and its network signature tests.
- Agent B owns provider identity, request construction and fallback logic in `NativePlaybackProviders.kt` plus provider model tests.
- Agent C owns resolver order/memory changes in `NativePlaybackResolver.kt` plus sequence tests.
- Agent D owns profile asset/parser compatibility review and provenance/test updates. It must not edit provider runtime files.
- The root agent integrates, resolves overlapping assumptions, runs full validation, controls the APK installation and handles commit/push.

## Validation commands

```bash
./gradlew :core:testDebugUnitTest :feature:testDebugUnitTest --no-daemon
./gradlew :app:lintDebug :core:lintDebug :feature:lintDebug --no-daemon
./gradlew :app:connectedDebugAndroidTest :feature:connectedDebugAndroidTest --no-daemon
./gradlew :app:assembleRelease --no-daemon
git diff --check
```
