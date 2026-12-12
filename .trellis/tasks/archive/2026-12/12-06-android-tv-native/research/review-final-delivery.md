# Final native migration review — 2026-12-07

Reviewer: `check_native_full_delivery` (`trellis-check`). This report records the review checkpoint before the root session's final source commit, clean-checkout build and signed artifact handoff. It is not a declaration of complete device acceptance. The root remains the only Gradle/device executor. No release publication or main-branch merge was performed by this review.

## Scope and method

- Loaded task PRD/design/implementation/check context and Android quality, navigation/focus, data/upgrade and playback/media specifications. `get_context.py --mode packages` reports one repository with the Android layer; no CodeGraph index exists.
- Reviewed the three-module dependency direction and domain boundaries, root navigation/composition and feature entry paths, scoped account/network/library/rule/media operations, retained MPV/JNI input and source-kit verification, build/CI paths, removal consumers and documentation/provenance boundaries.
- Two read-only explorer lanes checked navigation/reachable functionality and data/network/rules/media ownership. They did not edit files or execute Gradle/devices. All fixes below were coordinated with the root; player layout remains separately owned.
- Static review found no reverse Gradle dependencies, Android references in domain models, or feature imports of data/network/rules/media implementations. Credential/content-key/upstream signed-URL ownership remains below feature contracts. Retained Chromium use is confined to the allowlisted, network-blocked upgrade reader; rule JS and external phone companion pages are intentional retained capabilities.
- Remaining references to deleted Android/Go/desktop/webOS paths are baseline provenance, removal records, or rejection tests. Current retained build/source-kit workflows do not read those old product trees. The 1,079-file removal count comes from the root's exact external pruning manifest, not a count of Kotlin replacements.

## Findings (fixed)

### Explicit SDK was ignored by the full MPV builder

- Files: `scripts/build_native_android.py`, `scripts/build_patched_mpv.py`, `tests/test_native_delivery.py`.
- Issue: `--source-build --sdk …` called the MPV builder before the Gradle environment was set; the builder directly read process `ANDROID_HOME`. An explicit SDK could be ignored or a missing environment variable could fail the build.
- Fix: pass the SDK into the full builder and use it for its SDK link and child environment. Two regression tests exercise a conflicting environment and the absence of `ANDROID_HOME` without running a native build or downloading inputs.
- Consequence: `build_patched_mpv.py` participates in the source-build cache key. Regenerate final source/build artifacts from the frozen files; this fix does not validate an actual Linux MPV rebuild.

### Library lint reports were absent from automated build gates

- Files: `scripts/build_native_android.py`, `.github/workflows/ci.yml`.
- Issue: commands requested only app lint. Its report covered app/root findings; dependency analysis tasks alone did not establish the separate core/feature report gates.
- Fix: explicitly request core, feature and app lint for the selected build variant. Root run 35 subsequently executed all three debug lint tasks successfully.

### Home details used the restricted player drawer

- Files: `app/src/main/kotlin/rocks/aston/hongguotv/AppRoot.kt`, `AppPresentationPolicy.kt`, `app/src/test/kotlin/rocks/aston/hongguotv/AppPresentationPolicyTest.kt`.
- Issue: the original predicate included both Home and Player. Home details therefore hid actors/reviews/related content behind the restricted drawer, unlike baseline `dbe3517`'s player-only drawer.
- Fix: restrict the drawer to `Destination.Player`; Home uses the full dialog. The policy test covers Home, Search, Player and actor overlays. No feature implementation boundary changed.

### Notification popup batches lost items and interrupted playback

- Files: the same app presentation files and `.trellis/spec/android/navigation-and-focus.md`.
- Issue: the first inbox could replay old reminders; only the first unseen item was displayed while the entire batch was marked seen. Playback and modal presentation did not defer notifications.
- Fix: per-account popup state suppresses the first successful inbox, deduplicates and queues every subsequent arrival, and defers display during playback, background, overlays, exit, migration and actual feature dialogs. Close/timeout removes one item. Durable seen writes do not restore a concurrently dismissed item. Incomplete/stale inbox results do not initialize seen state. Five app policy tests cover drawer choice, initial suppression, multi-item order/deduplication, deferral and replacement-owner state; root run 35 includes them.

### Two protocol regressions identified and fixed by the data owner

- Files: `core/.../data/catalog/NativeEngagementRepository.kt`, `CatalogJson.kt` and matching data tests.
- Issues: discussion like/delete could claim `SERVER_CONFIRMED` for HTTP 200 with missing top-level confirmation code; catalog ID validation accepted Unicode digits while rejecting 31/32-character ASCII IDs.
- Evidence: baseline `passport_client.go` requires an explicit zero code before comment mutations succeed; baseline catalog IDs use ASCII digits of length 1–32. Read parsing has a separate, intentionally permissive envelope contract.
- Resolution: reported with source anchors; the root/data owner repaired both narrow paths and their regressions. Root run 35 reports 269 core JVM tests passing. The reviewer did not change the shared read envelope or data-module interfaces.

### Source ZIPs required unavailable Git metadata

- Files: `scripts/build_native_android.py`, `tests/test_native_delivery.py`, `app/build.gradle.kts`.
- Issue: the Python build unconditionally ran Git status/HEAD; direct Gradle also required Git unless an environment override existed. A delivered source ZIP without `.git` could not use the documented build entry.
- Fix: `source_identity()` recognizes only the source root's own `.git` directory or worktree file. A Git build records actual HEAD and boolean dirty state, rejecting a different `SOURCE_REVISION`. An archive accepts a complete lowercase 40-hex `COMMIT.txt` or environment revision, rejects malformed/conflicting declarations, and emits `source_kind=archive`, `source_tree_dirty=null`. It never borrows an ancestor repository or treats a declared archive revision as proof of cleanliness. A damaged Git checkout fails instead of silently falling back to archive mode. Direct Gradle can read archive `COMMIT.txt` and enforces matching revision declarations.
- Tests: five additional Python cases pass for clean/dirty Git, worktree metadata, mismatch/failure, archive declarations, malformed/conflicting input, and ancestor-repository isolation. The delivered ZIP must include the frozen source commit's `COMMIT.txt`. Actual Gradle validation of this last edit remains with the root.

## Findings (not fixed) and verification boundaries

1. **Current player `万` glyph clipping:** the root and player owner are running the requested vertical-layout regression and negative-control device check. This reviewer did not touch `feature/player` or mark that issue resolved. Prior count-width checks cannot establish the newly reported vertical rendering result.
2. **Final clean-checkout delivery:** the reviewed working tree is dirty. Final source commit, external clean checkout, build/report with `source_kind=git` and `source_tree_dirty=false`, matching source ZIP/COMMIT, signed final APK/source-kit hashes and install check still require the root's final execution. An archive's `null` dirty state is not an alternative proof of a clean checkout. The latest provenance Gradle edit is not covered by run 35, which preceded it.
3. **Physical C3 Pro:** final-APK direct Surface/MEMC behavior, protected hardware policy, primary decoder reuse, image quality and audio sync require that hardware. Emulator/native fixtures do not close this gate.
4. **Real authenticated account operations:** successful public reads, deterministic signed vectors and local upgrade tests do not establish live SMS/MFA/QR login, real cloud writes, publishing or account-switch behavior with production credentials. Numeric-account Chromium popup-seen migration also lacks a real-account live observation. Do not send SMS or publish test content merely to turn this row green.
5. **Full Linux MPV source rebuild:** source pins, allowlists, patch application/relink tools and JNI preparation have evidence; a fresh complete Linux library rebuild remains unexecuted. The explicit-SDK regression is mocked at the external command boundary.
6. **Full visual/device parity:** navigation reachability and selected instrumented cases pass at their recorded checkpoints. They do not prove every PRD feature and all 1280×720/1920×1080 remote-key/pixel scenarios on the final artifact. The migration ledger must retain scenario-specific pending rows.

No additional unresolved static module-boundary defect or placeholder-success path was confirmed by this review beyond the findings assigned and fixed above. This statement does not replace the explicit pending gates.

## Verification

### Executed by this reviewer (no Gradle or devices)

| Check | Result |
| --- | --- |
| `python3 -m unittest discover -s tests -p test_native_delivery.py -v` | PASS, 18 tests after provenance change |
| `python3 scripts/test_mpv_source_tools.py` | PASS, 8 tests at preceding review checkpoint |
| `python3 scripts/test_run_tv_emulator.py` | PASS, 8 tests at preceding review checkpoint |
| `node --test scripts/tests/playback_rules_publish.test.mjs` | PASS, 8 tests at preceding review checkpoint |
| `python3 scripts/build_chinese_content.py --check` | PASS |
| Rules generated assets/Buffer/provenance check | PASS using the pinned package lock installed in an external temporary tooling directory; no `node_modules` retained in the repository |
| Python syntax, native source boundary, `git diff --check` | PASS after provenance change |
| Current source identity helper | Actual working source reports `git`, dirty `true` |

The initial Buffer check lacked optional local `browserify`; an isolated locked `npm ci` followed by `--tooling-dir … --buffer --check` passed. This was a missing development-tool installation, not a changed rules artifact.

### Root's centralized evidence (attributed, not rerun here)

| Evidence | Recorded result and limit |
| --- | --- |
| External `native-validation-thirty-fifth.log` and matching summary JSON | BUILD SUCCESSFUL; core JVM 269, feature 83, app 23; zero failures/errors/skips; explicit core/feature/app debug lint and debug assembly. This precedes the final ZIP-provenance edits. |
| External `native-android-regressions-thirtieth.log` | Core Android 8 and feature Android 16 reported passing; includes API34 rule trust, portable settings, focus and danmaku regressions. |
| External `native-pruned-ui-thirty-second.log` | Feature Android 17 reported passing after pruning, including complete hot-board presentation. |
| External `native-live-final-thirty-third.json` | 15 domain reads PASS. Actor works uses an explicit candidate with actual identity/nonempty-result checks because the live default rank response lacks an actor selector; that selector is NOT_APPLICABLE, not a synthetic success. Opaque catalog hints are accepted by existing mapping contracts; actual episode IDs retain strict validation. |
| Root's same-package/signature upgrade evidence | Baseline code154→155 retained UID/first-install identity. Final migration marker is complete with no pending warnings; inactive account originals and original signed-profile bytes remain unchanged, and all five Chromium origins remain archived. Normal Home playback durably resolved scalar preference ambiguity. This does not assert real authenticated remote writes. |
| Root TV-home and lifecycle work | Earlier TV-home instrumented cases passed; final artifact/lifecycle/UI validation remains tracked by the root. |

Lint: PASS at run 35, rerun required for latest Gradle edit. TypeCheck/compilation: PASS at run 35, latest Gradle edit pending. Tests: reviewer's Python 18 PASS; root's run35 JVM 375 total PASS. Device verification remains scenario-specific as described above.

## Freeze handoff

This resumed lane edits only `scripts/build_native_android.py`, `tests/test_native_delivery.py`, `app/build.gradle.kts` and this report. Earlier coordinated SDK/lint/app presentation fixes are listed for continuity. No Gradle/device operation, player change, cleanup of external evidence, publication or repository commit was performed by this reviewer. Product files are frozen for root integration; any new code requires its own subsequent validation.
