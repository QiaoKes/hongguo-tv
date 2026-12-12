# Android native contracts

Read this file before writing native Kotlin. Find the `android-tv-native` migration task under `.trellis/tasks/`, including dated subdirectories of `archive/`, for its requirements and source-backed inventories.

## Read by responsibility

| Change | Required contract |
| --- | --- |
| Activity/navigation/overlays, detail return focus, player counters | [Navigation and focus](navigation-and-focus.md) |
| Catalog/comment pagination, lazy-list boundary focus, default scroll policy | [Paging and scroll](paging-and-scroll.md) |
| Models, endpoint mapping, account ownership, disk schema, direct upgrade | [Data and upgrade](data-and-upgrade.md) |
| Startup display preference, 4K60 mode, UI buffer and logical sizing | [Display and UI resolution](display-and-ui-resolution.md) |
| MPV/Surface/native patches, prefetch and media leases | [Playback and media](playback-and-media.md) |
| EOF continuation/prompts/related autoplay, current-source diagnostic guidance | [Player completion and diagnostics](player-completion-and-diagnostics.md) |

- Root Gradle modules are app, core and feature. App composes feature/core; feature depends on core; core never imports app/feature. Responsibility packages are under conventional `src/main/kotlin/rocks/aston/hongguotv/{core,feature}` roots.
- Root owns shared model signatures, navigation, Gradle versions, manifest, CI/scripts and deletion gates. Each worker owns only its assigned package and prefixed resource/test files; never revert another worker's edits.
- Domain models/contracts are Android-free; IDs remain String and duration/position names use Long milliseconds. Wire adapters explicitly preserve absent/zero/false, exact signed bytes, endpoint-specific identities/cursors and legacy storage units.
- Account/query/playback/source/Surface epochs are distinct. Capture owner before work; stale completions cannot mutate a replacement owner or media session. Propagate cancellation and close only the caller's lease.
- Data owns account/library/preferences/stat/input stores; rules alone owns verified artifact/control/quarantine storage. Progress/favorites commit locally then queue sync; likes/reservations/publications retain upstream-confirmed semantics.
- Use constructor injection, StateFlow for observable state, suspend methods for reads/writes, typed events for one-shot effects. No raw JSON maps, CDN keys, JNI handles or credential values in UI/diagnostics.
- MPV keeps JNI ABI, one active decoder, Surface epochs, C3 policy, decoder reuse and demux-only prefetch. Media Range/CENC must pass byte/validator/cancellation vectors before the Go oracle is removed.
- Required JS is limited to signed dynamic resolver rules and external phone companion pages; no production browser business UI. Engine watchdog is a real CPU interrupt, not merely coroutine timeout.
- Tests verify retained behavior, malformed/partial input, interruption and races. Fixtures are sanitized. Test-only fakes never become production implementations. Mark missing device/live evidence pending; a compile is not parity acceptance.
- Do not delete old implementations or platform generators before extracting required Android sources/assets/provenance and replacing their test/build consumers.

## Quality Check

- Enumerate `app`, `core`, `feature`, `native/mpv`, retained scripts/workflows and rule-source changes for a final full-scope review. Read all affected contracts above, not only the last edited package. Module boundaries remain `app → feature/core`, `feature → core`; feature siblings communicate through model/repository/navigation contracts. `core/model` stays Android-free.
- Build with the pinned Wrapper/catalog and configured JDK/SDK; minSdk remains 34. The APK requires android.software.leanback, includes LEANBACK_LAUNCHER and keeps android.hardware.touchscreen optional; scripts/verify_apks.py checks the packaged feature declarations. Run affected meaningful JVM tests and Android lint; before delivery, run `:core:testDebugUnitTest :feature:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug :core:lintDebug :feature:lintDebug` on the integrated tree. Do not use lint baselines to hide new errors.
- Run affected `connectedDebugAndroidTest` suites on the hardware-accelerated TV environment. Real APIs require explicitly enabled live-read tests; mark empty actor dependencies, authentication, writes and physical-device gaps separately. A skipped/default-disabled test is not live evidence.
- Playback/native changes require actual native patch tests, pin/source-kit/JNI verification and final APK ABI checks; account/storage changes require same-package/same-certificate install-over. Debug side-by-side installation proves neither production upgrade nor signing compatibility.
- Compare changed UI at the same viewport/density with visible D-pad focus, Back/long-press paths and complete text units. Preserve content/action semantics when removing redundant copy. Do not substitute source inspection for screenshots or device behavior.
- Check every affected tab's tail without adding a More control: automatic continuation, same-column D-pad handoff, empty/duplicate-page cutoff and retry after failure. Verify natural-height detail dialogs, the <=800 viewport drawer, nearest-edge scrolling, and source-fenced EOF/diagnostic behavior with the linked contract tests; record actual runs separately from the required-test lists.
- After extraction and reference audit, remove obsolete product/build consumers together. Rebuild the final source from a clean checkout, verify certificate/version/three ABIs/source provenance and record commands, artifacts, hashes and pending scope in [native validation](../../../docs/native-validation.md). Never report C3/MEMC, real account/SMS/MFA or a full Linux MPV rebuild from emulator/fixture evidence.
