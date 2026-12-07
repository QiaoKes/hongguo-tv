# Integration review: lifecycle, ownership and direct upgrade

Reviewed 2026-12-07 on `v2@dbe3517` plus the shared, uncommitted native migration. This is an independent source review. The parent assigned read-only production/test access and sole ownership of Gradle/device validation to the main session. No production or test files were changed by this reviewer.

Read the task PRD, design, execution plan, business/persistence inventory, Android boundary spec and `trellis-check` skill. Compared the concrete native callers with the retained Java/Go/JS baseline. Known root integration work (home callbacks, suggestion focus restoration, foreground notification polling and sidebar appearance) was excluded from findings.

## Findings (fixed)

None fixed by this reviewer: all findings cross ownership/lifecycle boundaries and were sent to the parent with source evidence. During this review the parent/owners started fixes for findings 1–3 and the content-focus portion of finding 7; those changes are not counted as verified here.

## Findings (not fixed)

### 1. P1 — finishing an Activity permanently closes the application singleton player

- Evidence at discovery: `HongguoApplication.kt:6` keeps one `AppContainer` for the process; `AppContainer.kt:38` then kept one `val controller`. `MainActivity.kt:72–75` calls `PlayerViewModel.closeAndFlush()` on exit, and `PlayerViewModel.kt:481–490` closes the controller both there and in `onCleared()`. `MpvPlaybackController.kt:708–716` permanently sets `closed = true` and closes its event channel; subsequent attach/load operations return on this flag (`:141`, `:178`).
- Trigger: confirm exit and launch the app again while Android retains the same process. The second Activity creates a new PlayerViewModel with a permanently closed controller, leaving real playback unusable.
- Baseline: the Java Activity creates its own bridge and destroys it in `android/app/src/main/java/rocks/aston/hongguotv/MainActivity.java:812–815`; it does not reuse that destroyed client on the next Activity instance.
- Recommendation: match the controller lifetime to one retained PlayerViewModel, and route decode preference changes to the currently live controller. Verify exit/relaunch under the same PID and configuration recreation separately.
- Parent response: changed the composition root to `createPlayerController()` and moved decoder persistence to the settings adapter. Build and same-process runtime verification remain pending.

### 2. P1 — cold-start TV-home intent can be overwritten by startup-page initialization

- Evidence at discovery: `MainActivity.kt:63–69` creates ScreenModels and launches `consumeLaunchIntent()` on the main lifecycle scope before `NativeScreens` composes. The consumed intent invokes `navigation.play()` (`:88–91`). `AppRoot.kt` subsequently executes `LaunchedEffect(Unit) { navigation.start(...) }`. Original `AppNavigation.start()` (`:28–38`) replaces the entire destination stack whenever `started` is false, and original `open()` did not mark it started.
- Trigger: launch a TV recommendation from a cold Activity. The intended series is replaced by the saved startup page; a player load may also have been scheduled against the superseded destination.
- Baseline: `core/cmd/hongguotv/ui/app.js` exports `openHomeProgram` after page startup; Java's pending-program delivery waits for page readiness rather than applying a second default route afterward.
- Recommendation: initialize the default route before consuming queued intents and make explicit navigation fence later default initialization. Cover cold intent, existing-Activity `onNewIntent`, and non-home startup preferences.
- Parent response: applied startup ordering and an explicit-navigation `started` fence, with regression tests in progress. No device result asserted here.

### 3. P1 — watch statistics never persist for users with the valid initial empty revision

- Evidence at discovery: `WatchStatisticsStore.kt:89` returns a valid initial `revision = ""`; this matches old `core/cmd/hongguotv/watch_statistics.go:105–106`, and its batch validation accepts that revision (`:158–160`). Original `PlayerViewModel.kt:121` also used empty String for “not loaded”; after the statistics flow emitted the valid empty revision (`:171–174`), `flushWatch()` still returned on `statRevision.isEmpty()` (`:440`).
- Trigger: fresh install, or direct upgrade from a user who never reset statistics. Watching produces no WatchBatch until a manual reset creates a nonempty revision.
- Recommendation: distinguish “not loaded” from a valid empty revision, and test ordinary playing/flush without any prior statistics reset. Also preserve reset-in-flight and owner-change rejection.
- Parent response: the player owner changed the state to nullable and is adding the regression. Unified test evidence remains pending.

### 4. P2 — a single synchronization deadline kills the periodic retry coroutine

- Native evidence: `NativeLibraryRepository.kt:46–48` starts a 90-second loop calling `runCatchingSync()`. The per-sync `withTimeout(180_000)` (`:147`) publishes FAILED and rethrows its `TimeoutCancellationException` (`:168–170`). `runCatchingSync()` (`:197`) rethrows every CancellationException, so this expected one-round deadline cancels `syncJob` permanently.
- Trigger: a large library or temporary connectivity issue exceeds one synchronization deadline. Later connectivity recovery does not resume periodic sync; only a new local change or explicit user action starts a different attempt.
- Baseline: `core/cmd/hongguotv/cloud.go:141–163` keeps the worker loop after `synchronize()` returns; that function owns a separate three-minute timeout (`:176`).
- Recommendation: distinguish the repository's own deadline from cancellation of its caller; expose the former as a typed retryable timeout while retaining real cancellation propagation. Test that a second periodic attempt runs after the first deadline.
- Left unchanged because this is an owner-managed coroutine/error contract, not an isolated mechanical edit.

### 5. P2 — valid empty reservation pages are rejected despite an advancing cursor

- Native evidence: `LibraryRemote.kt:148–155` rejects `has_more = true` whenever the raw `subscribe_items` array is empty, even if `next_offset` and `session_id` are valid. Both the library's complete reservation loader and notification refresh use this method.
- Trigger: the service returns an empty intermediate page with `next_offset = 20` and `session_id = "server-session"`, followed by a final page. The native implementation turns this into a refresh error instead of continuing.
- Baseline executable oracle: `core/cmd/hongguotv/lists_test.go:103–138` (`TestReservationPaginationCarriesServerSession`) explicitly uses exactly that empty first page and expects the second request to carry the server session. `lists.go:543–545` only manufactures a missing cursor for nonempty rows; an explicit advancing cursor remains valid for an empty page.
- Recommendation: validate actual cursor progression and only use the fallback cursor when the old contract permits it. Port that existing two-page fixture; do not relax stalled-cursor protection.
- Left unchanged because protocol adapter behavior and its regression belong to the data owner.

### 6. P2 — account LAN editor remains active after the app backgrounds

- Native evidence: `AccountRoute.kt:33` invokes enter/leave through a composition DisposableEffect only. Activity `onStop()` (`MainActivity.kt:100–104`) pauses the player and cancels account login, but does not call AccountViewModel.leave()/closeEditor(). Compositions remain alive at STOPPED. `AccountViewModel.kt:58–76` keeps collecting and applying phone/code submissions by matching editor ID, with no foreground guard; the one-shot editor remains valid in `NativePhoneInputRepository.kt:144–154`, `:193–215` until cancellation or TTL.
- Trigger: open a phone-number/verification-code editor, switch the TV app to background, then submit the already-open LAN form. It is still accepted and changes the hidden form.
- Baseline: `core/cmd/hongguotv/ui/app.js:3617–3626` closes the account keypad and input facilities in `pauseForBackground()`. SearchRoute already contains the appropriate ON_RESUME/ON_PAUSE pattern (`SearchRoute.kt:41–48`).
- Recommendation: bind account enter/leave/editor revocation to lifecycle as well as destination composition; ensure resume can restore a usable QR login. Test background submission rejection, foreground replacement editor and resume.
- Left unchanged because route lifecycle and input ownership are shared with the account owner.

### 7. P2 — root Back handling must retain both rail return and exit confirmation

- Evidence at initial discovery: `NativeScreens` always called `navigation.back()`; `AppNavigation.back()` requests exit from a single-entry stack. Unlike the old `app.js:3598–3601`, Back from a normal content grid therefore opened exit instead of first returning focus to the selected rail item.
- Parent's first integration revision added the rail-focus step (`AppRoot.kt:130–132` at review), but replaced the exit dialog with `LaunchedEffect(nav.exitRequested) { onExit() }` (`:129`). That exits immediately on the rail's Back press.
- Baseline: `android/app/src/main/java/rocks/aston/hongguotv/MainActivity.java:733–744` always shows “退出红果短剧？” with Cancel initially focused before finishing. This native dialog was outside the old JS locale catalogue; absent `exit.*` catalogue entries do not mean the feature was removed.
- Recommendation: keep the content→selected rail step, then show an explicit localized exit confirmation with default Cancel focus. Verify Back from content, sidebar, nested destination, full-screen player and modal independently.
- Left unchanged because root owns the navigation host. Parent was notified of the immediate-exit regression while it was being edited.

### 8. P2 — incomplete migration reports and conflicting browser preferences are invisible to users

- Native evidence: `LegacyDataMigration.kt:40–42` deliberately does not choose conflicting country/last-auto-recommendation values and emits `WEB_STORAGE_CONFLICT`; its `MigrationReport.complete` is false when warnings remain (`:56–61`). `AppContainer.initialize()` still publishes `ready = true` and stores that report (`AppContainer.kt`, initialize success path). `AppRoot.kt:48–54` renders ready screens based only on loading/failure/ready; no caller reads `startup.migration.warnings` or offers conflict resolution. Defaults from `NativeSettingsRepository.decode()` then govern the unresolved preferences.
- Trigger: a direct upgrade has conflicting allowlisted scalar values under old random-port WebView origins, or one exporter/rule validation remains pending. The app silently uses the default country/auto-recommendation value while reporting no visible incomplete migration state.
- Baseline contract: these values were persisted and consumed in the original localStorage path; the migration design explicitly forbids silently resetting them. Preserving per-origin copies is correct, but alone does not supply the missing resolution/diagnostic UX.
- Recommendation: expose a recoverable migration status with retry and a clear selection path for conflicts, without deleting source data or declaring migration complete. Verify that rerun preserves all original values until a choice commits durably.
- Left unchanged because deciding the root recovery UI and migration choice contract spans app/data boundaries.

## Verification

- Lint: not run here; root-only Gradle ownership was explicit in the dispatch.
- TypeCheck: not run here; production compilation is tracked by the main session.
- Tests: no new execution by this reviewer. Existing baseline reservation fixture and the old/new call paths were inspected; none of the eight findings is presented as an emulator/device pass.
- Files changed by this reviewer: this report only.
- Required follow-up: owner fixes, unified compile/tests, then targeted Android scenarios. In particular same-PID relaunch, cold TV-home intent, actual empty-revision watch recording, and pause/resume editor revocation need runtime evidence.
