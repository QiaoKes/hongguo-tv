# Execution and integration plan

Status: UI parity review and corrective implementation reopened after the first clean build. The frozen f9e6a97 candidate is not final: user review exposed added pagination controls and layout/behavior differences. All-tab review fixes require new integration, device evidence and a new source-bound clean build. Exact previous test/device evidence is in docs/native-validation.md; it does not validate the current uncommitted UI fixes. Physical C3 and authenticated writes remain explicitly unverified.

Final wrap-up instruction (2026-12-07): user explicitly requested “快速验证，收尾，提交代码，不要反复测试”. Freeze the corrected implementation; build13 has 457 passing JVM tests and three release lint gates, then only the 16 affected Android cases were rerun and passed. Real release History shows numeric dates and four real covers after deleting the two agent-created upgrade fixtures. Do not expand the acceptance matrix into another repeated test campaign. Commit on v2, assemble from a fresh source checkout with verified pinned native inputs and rebuilt JNI, verify/install the APK and deliver the exact commit/source/hash bundle. Preserve all unverified account/hardware/full-combination boundaries in the report.

## Task map

The parent task owns cross-child requirements, contract freeze, app/navigation/build integration, bug fixes and final acceptance. Child tasks are independently reviewable deliveries; they do not reduce the full parity target. All remain on existing branch `v2`.

| Child task | Owned implementation | Entry dependency | Required evidence |
|---|---|---|---|
| `12-06-protocol-rules` | core network/rules packages and tests | root contracts | signing/field/cursor vectors; sandbox and update/rollback tests |
| `12-06-data-migration` | core data repositories/stores/input service and tests | contracts; network adapter handoff | full persistence and interruption/owner/sync fixture matrix |
| `12-06-media-engine` | core media bytes/cache/Range/CENC and tests | contracts; transport/resolver | old/new decrypted byte and HTTP/cancellation equivalence |
| `12-06-mpv-engine` | core playback + native/mpv and tests | contracts; media lease | policy/state/native ABI/patch checks; device matrix later |
| `12-06-tv-design-home` | designsystem + home and tests/resources | contracts; shared stage API | token/focus/feed states and screenshot/remote scenarios |
| `12-06-discover-detail` | discover/detail and tests/resources | contracts/designsystem/repository handoff | every search/filter/rank/new/detail/season/actor scenario |
| `12-06-player-feature` | player and tests/resources | contracts/designsystem/media/playback/data | player/session/overlay/prefetch/engagement/remote scenarios |
| `12-06-library-account-settings` | library/account/settings and tests/resources | contracts/designsystem/data/rules | all account/library/settings/update/migration UI scenarios |

All dispatch prompts begin with the active task path, reference the final parent plan, specify exclusive files and interfaces, and state that workers are not alone and must not revert others. Use Trellis implement/check agents and native collaboration tools. Root can split a lane further only with disjoint subdirectories and a documented owner handoff; it does not allow simultaneous edits to shared models, root Gradle, app/navigation or locale catalog.

### User all-tab review correction lanes (2026-12-07)

| Owner | Exclusive files / contract |
| --- | --- |
| root | AppRoot activation/overlay/Back integration; shared Drama.playable nullable availability and catalog/library mapping; DiscoveryViewModel direct rank filter API; documentation, centralized Gradle/device acceptance and delivery |
| discover_detail | SearchRoute, CatalogPaging, DetailRoute, prefixed resources/tests; DiscoveryRoute handed off at a frozen checkpoint |
| ui_catalog_workspace | DiscoveryRoute and dedicated workspace tests; one vertical scroll owner for headings/filters/results, inline rank filters; consumes unchanged CatalogPaging and direct selectRankFilter contracts |
| ui_home_sidebar_review | HomeScreen, AppSidebar, Theme nearest-edge provider and dedicated focus tests; frozen before integration |
| ui_library_account_settings_review | Library/account/settings routes and dedicated tests; frozen before integration |
| ui_player_comments_review | SharedPlayerStage, PlayerPanels, PlayerDiscussion and UI tests; VM handed off at a frozen checkpoint; shared discussion width and source-bound countdown callbacks |
| player_end_countdown | PlayerViewModel and dedicated end recommendation tests, one specifically authorized existing EOF assertion; consumes nullable playable and current detail.related |
| player_diagnostic_guidance | Safe structured error fields and their network/provider/media/data mapping; new diagnostic guidance helper/tests. Does not edit PlayerViewModel or panel UI. Unknown transport evidence stays null. |

### Unified control content alignment (user correction, 2026-12-07)

| Owner | Exclusive files / integration contract |
| --- | --- |
| center_shared_account | Components.kt, AccountAction.kt, AccountRoute.kt and ControlContentAlignmentTest; shared buttons, login methods and numeric keys |
| center_discover_detail | SearchRoute.kt, DiscoveryRoute.kt, DetailRoute.kt and dedicated alignment tests; actions/filters/tabs/episodes, preserving intentional left-aligned data rows |
| center_library_home | LibraryChrome.kt, LibraryRoutes.kt, LibraryStatistics.kt, HomeScreen.kt and LibraryControlAlignmentTest |
| ui_player_comments_review | Player UI/panels/discussion/EOF/support controls and geometry tests; count sizing remains unchanged |
| root | Coordinate the shared sizing contract, central build/instrumentation/device geometry evidence, acceptance and integration |

The TV Material inner Surface does not propagate caller minimum constraints into its content. Keep caller width/weight/height constraints, establish intrinsic max width/min height on each affected button and center its fill-size content Box/Row. Preserve natural wrap dimensions and test actual production controls at 1.0/1.2 font scale, selected/focused/disabled states. Multiline centered status/filter text also needs TextAlign.Center. Do not center list descriptions, titles or metadata that were intentionally left aligned in the baseline. Static review cannot substitute for the geometry assertions or installed-APK screenshots.

Read-only review reports and `research/ui-tab-acceptance-matrix.md` record source evidence and pending runtime checks. Root owns final result columns; an agent's static freeze is not a device pass. Preserve original data counts/filter summaries, necessary login/error actions and source identity while removing added controls and redundant copy.

## Gate 0: planning approval and foundations

- [x] User approved creation of migration task and planning.
- [x] Research current UI, business/storage, media/MPV and build/cleanup using parallel research agents.
- [x] Persist source-backed PRD, design, execution plan and initial migration matrix.
- [x] Complete reference APK and dependency/rule-runtime research; reconcile final facts into artifacts. Verified official-channel 74732 and metadata-compatible proposed pins; executable engine/build proof remains Gate 0.
- [x] Validate all task artifacts/manifests and obtain final planning-summary approval required by trellis-brainstorm.
- [x] Only after that approval, activate the parent (root has direct integration work) and child task(s) with `task.py start`.
- [x] Root establishes current Android-native contracts/specs, conventional source roots, three-module Gradle Kotlin DSL, checked-in Wrapper/checksum/catalog and buildable application shell.
- [x] Root freezes full compileable domain repository/model/error/cursor/identity signatures, shared stage/navigation/focus contracts and resource ownership. Child agents review missing methods before implementation dispatch.
- [x] Run dependency resolution and minimal compile before feature work. Keep existing SDK baseline and exact patched native inputs; never describe an empty shell as feature delivery.
- [x] Prove dynamic-JS runtime compatibility/interrupt/resource bounds against current vectors and compile stack. Preserve optional JS repair even though normal profiles move to Kotlin.
- [x] Prove direct-upgrade import of WebView-only origin values as well as native/JSON stores. Do not silently reset country/notification/auto-recommendation settings.
- [ ] Store baseline APK/UI screenshots/reference fixtures and raw protocol materials outside repository; create sanitized in-repo parity vectors only. Baseline tests from the old implementation are comparison evidence, not native passes.

Gate-0 technical spikes may pick an implementation without a new product decision, provided all requirements remain intact. Failure blocks dependent removal and triggers a plan correction; it does not license a missing feature. Capture baseline screenshot density/viewport before treating CSS pixels as dp.

## Wave 1: independent core and visual foundations

- [x] Network/rules agent ports immutable credential/device contexts, exact request signing and endpoint DTO adapters; profile verifier/interpreter, signed JS host and update state machine.
- [x] Data agent ports existing storage schema and direct migration, complete repositories, account/sync/input service; consume frozen endpoint interfaces while network completes implementation.
- [x] Media agent ports MP4 sample parser/CENC/decrypted stream/cache/Range lease behavior against shared typed resolver.
- [x] MPV agent moves JNI/patches/pins and ports policies/typed Kotlin controller; root simultaneously updates all build/source-kit/cache consumers at one handoff checkpoint.
- [x] Designsystem/home agent ports tokens, focus/scroll primitives, feed chrome/state, locales/assets and stage slot; no duplicate player construction.
- [x] Root builds actual shared interfaces and wires container/app/manifest/update/launcher platform hooks; updates versions, packaging verification and CI in its owned files.
- [x] Root runs targeted compile/tests at each handoff, fixes integration bugs, and rejects success-shaped placeholder implementations.

## Wave 2: feature parity in parallel

- [x] Discover/detail agent implements search/browse/ranks/radar/new/calendar/detail/seasons/actors and content-type distinctions.
- [x] Player agent implements shared media stage, lifecycle/prefetch coordinator, controls/overlays/engagement/diagnostics and remote contracts.
- [x] Library/account/settings agent implements all retained authentication/library/follow/reservation/inbox/stat/settings/update flows.
- [x] Root integrates typed navigation and overlay order, launcher deep links, source/owner lifecycle, locale catalog and app startup/migration/recovery.
- [x] Every feature updates the parity matrix with native source/test/evidence anchors. Root verifies guest/auth/loading/empty/failure/retry states rather than counting screens alone.
- [x] Use dedicated cross-review/check agents on core contracts and feature interactions; assign fixes by owner and rerun relevant checks.

## Wave 3: equivalence, switch and pruning

- [x] Validate all signing/protocol/decryption/paging/state vectors and migration interruption/owner isolation before deleting their comparison oracle.
- [ ] Compare current TV baseline and Compose at 1280×720 and 1920×1080. Check real focus/key paths separately from screenshot similarity.
- [x] Make native UI the sole app entry; remove Go CoreService and executable, WebView business UI and JS bridge after all callers have typed equivalents.
- [x] Extract authoritative shared profiles/resolver/primitives/assets/attribution before deleting desktop/webOS/generators.
- [x] Remove obsolete Java/Go/JS implementations and source-coupled tests only when native scenarios pass. Preserve necessary dynamic rule scripts and external phone companion input capability behind narrow contracts.
- [x] Update APK verifier to require MPV/JNI, patched arm64 provenance, correct identity/SDK/ABI and reject Go/non-MPV/UI runtime remnants. Update version metadata parser and all workflow/path allowlists together.
- [x] Reference-scan each deletion, prune retired recommended-app bridge/providers/queries, old workflows/scripts/docs/resources and unused dependencies. No legacy/backup/old directory.
- [x] Consolidate useful current C3/media/source/build facts into maintained docs/specs; retain native source/relink/replace/license distribution.
- [ ] Move retained reference/probe artifacts and raw captures outside repo; remove obsolete APKs/build outputs/cache/temp diagnostic material after no worker uses them; update ignore rules.

## Wave 4: unified acceptance and delivery

- [ ] Run lint, relevant unit/fixture/native tests and Android UI/instrumentation scenarios; record actual command/commit/result and every skip.
- [ ] Build from a fresh source checkout with empty project outputs and no copied ignored libraries. Use pinned downloads and supported preparation scripts; demonstrate dependency/native reproducibility, not accidental local cache reuse.
- [ ] Verify installable APK signing, package, version, min/target SDK, three ABIs, native exports/patches, libraries/assets and hash. Use same certificate and monotonically valid code for upgrade; public release/tag/update channel remains unchanged.
- [ ] On Android14+ TV, install over compatible baseline without uninstall, verify data/settings/accounts, remote UI and real playback. Verify final APK on C3 Pro for protected direct output, decoder reuse and media prefetch; test generic/software path on suitable device/emulator separately.
- [ ] Exercise rapid source/account changes, Surface loss/return, background/exit, error/retry and update/save/system-installer focus return. Diagnose and fix failures in root session; rerun affected acceptance checks.
- [ ] Deliver APK + SHA256 + source/build identity, architecture/directory guide, API replacement ledger, pruning ledger and passed/failed/pending matrix. No pending device case is reported as passed.
- [ ] Run final Trellis check/spec update/journal/commit workflow when code work is actually complete. Do not archive this migration or mark the user goal complete while required implementation/acceptance remains.

## Validation command contract

Root creates stable entry scripts during implementation, then records exact commands/results in `docs/native-validation.md`. Intended native Gradle gates (names finalized with the actual project):

```sh
./gradlew --no-daemon :core:testDebugUnitTest :feature:testDebugUnitTest :app:testDebugUnitTest
./gradlew --no-daemon :app:lintDebug :core:lintDebug :feature:lintDebug
./gradlew --no-daemon :app:assembleDebug
./gradlew --no-daemon :app:connectedDebugAndroidTest
./gradlew --no-daemon :app:assembleRelease
python3 scripts/verify_apks.py <actual-APK-path-and-options>
```

The command block is a proposed gate, not a claim that tasks exist or were run. Add focused native C/C++/Python patch/provenance checks and rule/media/migration vectors to the verification script. Release signing reads existing secure environment/configuration; never print secrets. Emulator UI passes cannot substitute for C3 hardware-output acceptance. Tests of real comments/danmaku publication or sending SMS require direct user instruction; fixtures cover those writes unless authorized.

## Rollback points

1. Before root contract checkpoint: all product code is the original baseline; discard only this migration's planning changes if canceled.
2. Before native switch: retain old code temporarily and compare vectors; no incompatible store writer runs concurrently.
3. Before deletion: require matrix rows to point to native replacement and evidence; keep baseline Git commit plus external reference artifacts.
4. During install-over test: preserve existing user data, never uninstall/reset to bypass incompatibility; migration marker and intact old schema allow interruption recovery.
5. If final device fails: fix native implementation/device policy and repeat affected tests; do not silently fall back to shipping the old UI or claim a completed migration.
