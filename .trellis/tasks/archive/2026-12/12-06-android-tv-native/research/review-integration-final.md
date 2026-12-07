# Native integration review — 2026-12-07

Scope: read-only review of root navigation, retained screen models, shared Surface composition, account replacement, modal focus restoration, migration presentation/retry, and Activity launch/lifecycle. Only this report is owned by this reviewer. Other agents' product edits were neither changed nor reverted. Gradle, ADB, and MCP/device operations remain with the main session.

Context: task `check.jsonl`, PRD, design, implementation contract, injected check/spec context, and referenced research were read before review. Source locations below describe the working tree at review time; concurrent owners may subsequently move them.

## Findings addressed during the parallel review

These were reported to the main session and fixed by the feature owner, not by this reviewer. The updated paths were then inspected statically. Execution of the new tests remains part of the main session's gate.

### 1. Same-content nested Detail presentations shared one saved state

- Original trigger: Detail A on RELATED → Detail B → RELATED → a fresh Detail A → Back B → Back original A. The original A's tab/cast state was overwritten by the new A. Its saved return focus could then refer to a component no longer present.
- Original cause: the Detail cache key contained account context, series ID, and content type, but omitted the navigation presentation identity. `presentations.remove(key).takeIf { resumePresentation }` also removed the old A on a fresh open.
- Current fix observed: `DetailViewModel.kt:65–67` includes `presentationId`; `open(..., presentationId)` at line 90 and `pause(presentationId)` at line 108 fence ownership; the latter rejects a late disposal from the previous route. `AppRoot.kt:232` passes the overlay ID through `DetailRoute`.
- Tests observed: `DetailViewModelTest.kt:136–196` covers independent same-series presentations and stale route disposal; `DetailCastFocusTest.kt` includes the whole DetailRoute with a shared ViewModel and separate SaveableStateProvider identities. The test's synthetic Actor → fresh Detail transition is a harness route; the production related-series cycle above is the directly reachable equivalent. Actor works currently play directly, as in the baseline.

### 2. EpisodeGrid stole the actor return focus

- Original trigger: Detail A on EPISODES → choose a normal header actor → Actor → Back. Root requested `detail-actor:<id>`, but the recomposed EpisodeGrid unconditionally requested the current episode immediately afterwards.
- Current fix observed: `DetailRoute.kt:69` remembers initial focus by presentation; line 88 passes `initialEpisodeFocusPending && !resumePresentation`; `EpisodeGrid` at lines 194–199 only scrolls/requests focus for that first entry. Root focus restoration at `AppRoot.kt:128–132` is then able to restore the actor control.
- Important distinction: the earlier AllCastGrid-only test could not detect this because `castOpen=true` bypassed the EpisodeGrid focus effect. The new Route harness exercises the surrounding route/state path.

## Finding requiring root integration work

### P2 — Activity recreation replays an already-consumed playback entry

This is a source-confirmed execution path; device/ActivityScenario reproduction and the final fix remain with the main session.

1. `AppRoot.kt:116–117` executes `models.player.open(destination.intent)` whenever a new root composition enters with `Destination.Player`.
2. `ScreenModels` uses the Activity `ViewModelStore` (`MainActivity.kt:117–145`), so both the PlayerViewModel and AppNavigation survive a configuration recreation.
3. `PlayerViewModel.open` (`PlayerViewModel.kt:208`) unconditionally calls `start`. `start` at lines 230–275 increments the playback generation, selects the entry's episode again, and chooses the entry's start position. There is no consumed-entry identity check.
4. Automatic next episode (`PlayerViewModel.kt:324–328`) and `playEpisode` at lines 348–350 update the player directly. The navigation destination still contains the original first-episode intent.

Concrete trigger: enter first episode through a fresh playback intent → advance to episode 2 → recreate the Activity. The new AppRoot reopens the original episode 1 intent and can restart at zero. Even with the same episode, a FROM_START/EPISODE entry may reset its position. The manifest handles keyboard/orientation/screen size changes but not all recreation causes (`AndroidManifest.xml:14–15`); `ActivityScenario.recreate()` is a deterministic test entry.

A second manifestation is external launch replay: `MainActivity.kt:45` copies `Activity.intent` into `launchIntent` on every `onCreate`; `consumeLaunchIntent` at lines 89–92 clears only the private field, while `onNewIntent` at line 84 retains the VIEW intent in the Activity. Channel deep link A → later normal playback B → recreation therefore dispatches A again. This second behavior also existed in the former Activity implementation, so it should not be described as a newly introduced parity regression.

Recommendation: make navigation playback entries explicitly consumable across retained Activity state. Consume each genuine new navigation/deep-link entry once; recreation should rebind the single Surface and retain the current player episode/position. Do not implement content-only deduplication, because an explicit new click on the same episode must still be able to restart playback. Add a retained/recreation test covering both current-episode continuity and a subsequent genuine same-content launch.

## Reviewed paths without a confirmed defect

- `AppNavigation.kt:46–89`: overlay origins use unique overlay IDs, stack origins stay parallel to the destination stack, replacing a player preserves the original caller, and playback opened from a nested modal returns to the outer page origin. The new presentation ID propagation closes the former mismatch with Detail state ownership.
- `AppRoot.kt:87–93,230–235`: saved route state is scoped to `accounts.context`, overlay state is keyed by presentation ID, and presented IDs are retained only while present in the overlay stack. Account replacement does not restore the previous account's saved route UI.
- `AppRoot` retains one `SharedPlayerStage` at its shared composition position while pages/dialogs change. This review found no second player Surface created by the modal/drawer path. Actual first-frame/resize/decoder behavior requires the main session's runtime checks.
- `MigrationPresentation.kt`: only `WEB_STORAGE_CONFLICT` is excluded from the actionable warning list. A mixed report with a serious warning, or an incomplete report without warning details, still requires attention. No serious-warning suppression was identified in the current predicate.
- `AppContainer.kt:93–99,101–127` and `NativeSettingsRepository.kt:35–42,71–93`: native country/recommendation settings use durable commits; the preference listener launches retry asynchronously. Retry takes the initialization mutex and then the settings mutex. The original preference writer does not wait for the launched listener coroutine, and releases the settings mutex after the commit/update. No closed wait cycle or definite deadlock was found.
- Initialization-triggered preference notifications do not reenter migration before startup is ready. The listener also checks that migration remains incomplete. The listener is strongly retained by the application-lifetime container.
- `MainActivity.onStart/onStop`: foreground intent is forwarded to the retained player; stopping cancels login and the player's foreground work. No additional deterministic start/stop ordering defect was established in this review.

## Runtime observations still required

These are verification risks, not confirmed bugs:

- Repeated changes to country/recommendation native preferences while a migration remains unresolved can enqueue more than one serialized retry. The mutex prevents overlapping execution, but the listener does not explicitly coalesce queued requests. Check responsiveness under a deliberately slow WebView export and rapid settings/playback changes before deciding whether coalescing is needed.
- Run the actual Detail A → related B → related A → Back chain, plus normal header actor → Back, with visible focus. Static review cannot establish frame-by-frame focus event order.
- Recreate the Activity during playback and after external channel launch; confirm the chosen fix retains current episode/position and handles a genuinely new launch.
- Repeat account replacement with an open Detail/Actor and active playback. State/context fences are present; remote requests, pending focus attachment, and first-frame behavior still need integrated runtime coverage.

## Verification performed by this reviewer

- Static source tracing: completed for the scope above.
- Lint: not run; main session owns Gradle.
- Kotlin type-check/build: not run; main session owns Gradle.
- Unit/instrumentation tests: inspected relevant current tests, not executed.
- Device/UI validation: not run; main session owns ADB/MCP.
- Product edits: none.
- Report whitespace check: `git diff --no-index --check /dev/null <report>` is run after writing this report.

The lifecycle finding above remains open at the end of this review unless the main session's subsequent integration fixes it. This report does not assert acceptance of any unexecuted runtime item.
