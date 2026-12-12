# Implementation proposal: one default4K60 switch

Approved for implementation on 2026-12-07: user confirmed the simplified one-switch scope.

## Sequence and parallel ownership

1. Root freezes PRD/design and Android-free `highResolutionUi=true` / narrow change signatures; implementation approved and task activated.
2. Root establishes actual UI-buffer observation separately from physical mode. Use the existing acceleratedAPI34 emulator; do not restart/terminate its running session. No real projector capabilities are assumed.
3. After root's model contract, parallelize persistence worker (only settings repository + scoped tests) and Settings worker (only SettingsRoute/scoped tests/assigned locale catalogs). Root delegates the pure selector/window adapter and logical viewport tests to distinct workers, and owns launch/retained-state integration and Dialog/Popup owner fixes. No overlapping files or native changes; workers accommodate others and never revert their edits.
4. A read-only review checks missing=true upgrade, one-switch scope, next-full-start snapshot, recreation/retained player safety, actual4K measurement and fallback. Root fixes verified integration bugs.
5. Run one bounded integrated verification, update current docs and produce APK/source. Repeat only after failures or material edits. Preserve v2; no push. Follow the existing one-shot concrete commit-plan authorization when a commit is ready.

## Bounded validation

- Pure selector: OFF no request; enumerated4K60/59.94 preference; malformed/stale/no4K60 capabilities; deterministic real-rate selection; no1080p downshift/no120Hz.
- One focused settings storage test: absent key=true, false/true survive restart, unrelated settings/unknown fields preserved and durable emission remains.
- One UI/device pass: defaultON, one new toggle, stable focus/Back, one-time next-start feedback, no immediate mode/decoder change, complete app restart applies new intent. Configuration recreation must not activate a newly saved value or duplicate external play.
- One shared grid/player/dialog geometry sample at the same logical viewport, complete text/万 glyph and focus ring; ordinary playback/audio/single Surface remains.
- Use pinned JDK/Wrapper, affected JVM tests + lint once on integrated code. Existing package quality-gate commands remain authoritative: `./gradlew :core:testDebugUnitTest :feature:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug :core:lintDebug :feature:lintDebug :app:assembleRelease`. Restore existing external signing/build inputs through documented paths; never print credentials. Target affected Android test classes; no repeated full migration testing.
- Record supported/current physical mode, actual UI layer/buffer, window bounds, density/font scale/logical geometry and MPV Surface separately. A compositor-scaled4K screenshot is insufficient.
- Physical projector native4K60/C3/MEMC remains pending until connected. Emulator is fallback/lifecycle/UI evidence only. Do not rerun native builds/patch suites for untouched native files.

## Risks / rollback

AppPreferences positional decode and missing-key default require care. Startup preference readiness must preserve start→consumeLaunchIntent→play. An Activity recreation with retained player is not a complete restart. Do not key Surface/player by preference or restart native media for measurement. A vendor1080p buffer despite4K output is unsupported, not success. OFF plus complete restart removes the app preference and follows system without forcing1080p. No system/root changes or runtime retry loop.

## Execution status

PRD/design/execution/research and manifests were reviewed before activation. The two-switch research is evidence, not the active feature scope. User approved the one defaultON4K60 switch with next-restart activation on 2026-12-07. Implementation is complete; integrated checks and bounded emulator acceptance are being recorded in validation.md. Dialog/Popup owners require explicit local restoration; the main viewport alone is insufficient. No native or system display/density changes were made.

## Projector fault / original animation continuation

Root owns diagnosis, startup lifecycle/error state, release identity, integration and install-over. One worker owns an external read-only same-signer diagnostic Instrumentation probe; another owns original splash research/restoration and splash-only resources/Kotlin, coordinating app call sites with root. Rule-layer edits, if confirmed necessary, have separate ownership. No account reset, root/system-display changes, playback/JNI change, or invented animation. Collect actual startup state before choosing the fix; distinguish local timeouts from caller cancellation and preserve strict rule validation. Run focused regression checks and one bounded real-device install/start/UI acceptance; repeat only after a concrete failure.
