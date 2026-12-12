# Independent feature parity review

Date: 2026-12-07. Scope: discover/detail/library/account/settings and the navigation/lifecycle boundaries they consume. Baseline: `v2@dbe3517` TV JS/CSS/Android source. This is a read-only source review of the migrating working tree, not a claim of emulator or physical TV validation. The root is integrating concurrently, so line numbers describe the inspected checkpoint. No production files were changed and no Gradle process was started by this reviewer.

Read: parent PRD/design/implementation/migration matrix, `.trellis/spec/android/index.md`, the check skill, injected cross-layer/UI/business/playback/build research, current routes/ViewModels/shared focus helpers, and relevant baseline paths. Existing central test results are not counted as UI evidence.

## Findings requiring integration or owner fixes

### F1 — P1: secondary tabs are reset after playback or route re-entry

- Native: `feature/.../discover/DiscoveryRoute.kt:40-47` changes the ViewModel destination for Radar/Calendar without changing `AppNavigation`'s destination. `DiscoveryViewModel.kt:48-61` treats the root destination passed by the remounted route as a page change. `feature/.../library/LibraryRoutes.kt:34,50-54` similarly keeps Likes/Reservations only inside the ViewModel, while `LibraryViewModel.kt:69-79` forcefully re-enters the root kind.
- Trigger: Ranks → Radar → play an item → Back; New → Calendar → play a published item → Back; Favorites → Likes → play → Back; Following → Reservations → play → Back.
- Result: the root still holds Ranks/New/Favorites/Following, so re-entry switches away from Radar/Calendar/Likes/Reservations. The requested original item focus key belongs to the discarded view.
- Baseline: `core/cmd/hongguotv/ui/app.js:8715-8733` explicitly restores `rankView`, `newMode`, `followView`, and the library view; `:6464-6474` returns to the original page/card.
- Recommendation: define one authoritative selected subview/query per destination (or a route entry versus return distinction) and preserve it during playback return. Add ViewModel/navigation regressions for all four sequences and verify DPAD Back on TV. The navigation contract is root-owned, so this reviewer did not change it.

### F2 — P1: library return destroys deep pagination before restoring focus

- Native: `LibraryViewModel.kt:69-71` always refreshes an unchanged library on re-entry; `:84-97` requests the first page and replaces all accumulated items when `append=false`. `LibraryRoutes.kt:33-38` restores a lazy-grid state separately, while focus helpers cannot materialize an item absent from the data list (`core/.../designsystem/Focus.kt:37-42,77-82`).
- Trigger: load several library pages, play a card beyond the first page, then return.
- Result: the selected card can be removed from the current item list; retained scroll is clamped and the deferred focus request has no target. Automatic tail loading is not guaranteed to reconstruct the removed pages or original position.
- Baseline: `app.js:4033-4042` keeps the previous local pager item count and existing order while restoring, and `:6473` restores the original card.
- Recommendation: preserve/reconcile the loaded window on return, including membership/progress changes, rather than replacing it with page one. An explicit Refresh may reset pagination. Cover a return from at least page three, including a changed progress record and one removed item.

### F3 — P1: search displays a temporary QR instead of the reusable bookmark

- Native: `SearchViewModel.kt:165-173` always starts a one-shot SEARCH editor. `SearchRoute.kt:127-128` preferentially displays that editor QR even when the stable bookmark exists. `core/.../data/input/NativePhoneInputRepository.kt:144-153,157-160,261-262` assigns a random `/input/<id>` URL, five-minute TTL, and revokes it on dialog close.
- Trigger: scan the search QR, bookmark the phone page, close/reopen TV search or restart the app, then reuse the bookmarked phone page.
- Result: the scanned URL is no longer usable. The persistent bookmark implementation exists but the QR UI does not expose it.
- Baseline: `app.js:8096-8099` chooses reusable `phoneSearch` on Android, with one-shot input only as fallback. `phone-search.js:35-43` binds that capability to a replaceable foreground lease; durable URL/token are separate from the lease.
- Recommendation: use `state.phone.bookmark.qr` for the search dialog while the existing foreground search lease is active. Keep one-shot editors for numeric login and discussion input. Verify that the bookmarked URL is stable across cold start, becomes unavailable when search leaves the foreground, and resumes with a new lease/nonce.

### F4 — P1: delayed search QR creation can reopen a departed/background route

- Native: `SearchViewModel.kt:165-178` launches editor creation without keeping a Job or capturing a generation/active route flag. `foreground(false)` (`:77-97`) calls `closePhone`, which can only cancel the editor ID already known at that moment.
- Trigger: delay `startEditor`, open phone search, leave the page or background the app before creation returns, then release the delayed creation.
- Result: the stale continuation stores a new editor ID and sets `phoneDialog=true`; an active LAN editor survives despite the foreground being gone. Returning later can resurrect the stale dialog. Repeated open/refresh requests can also complete out of order.
- Baseline: `number-input.js:61-64` and `phone-search.js:35-41` reject and cancel creation results whose generation no longer owns the UI. `app.js:3623` closes the scan when backgrounding.
- Recommendation: use a dedicated creation Job and monotonic generation, invalidate on close/foreground loss, and immediately revoke a late returned editor. F3 may remove the ordinary search one-shot path; the remaining fallback must still obey this contract. Add delayed-create/close/replace tests.

### F5 — P2: Back does not cancel inline QR login or outgoing-SMS verification first

- Native: `AccountRoute.kt:45-78` renders MFA/QR as inline account content, with no BackHandler in the route. Its explicit buttons call cancellation, but device Back reaches `AppNavigation.back` (`app/.../AppNavigation.kt:60-67`) directly.
- Trigger: start QR login or reach outgoing-SMS verification, then press Back once.
- Result: navigation pops or opens the application exit dialog while the inline authentication state remains active. This differs from the established transient-layer priority and may leave polling running under the exit dialog.
- Baseline: `app.js:3591-3592` cancels active account QR/MFA before fullscreen/page/sidebar/exit handling.
- Recommendation: handle Back for active auth phases after editor/country/confirmation dialogs, cancel the exact attempt, and restore the account entry focus. Test a single Back and a held Back without sending real SMS.

### F6 — P1: playing from a modal records a return focus key from a discarded modal

- Native: `DetailViewModel.kt:128-135,181` records detail episode/play keys as `PlayIntent.origin`; `ActorViewModel.kt:37` records actor-result keys. `AppNavigation.kt:45-49,58-66` clears overlays on play and returns only to the underlying destination on Back.
- Trigger: search/rank → detail → select an episode → Back; rank → actor works → play → Back.
- Result: navigation returns to the underlying search/rank view but requests `detail-episode:*`, `detail:play`, or `actor-result:*`, all absent because those overlays were cleared. Selection return is broken even for first-page cards.
- Baseline: `app.js:8616-8618` passes `detailReturnFocus` to `startPlayer`; `:7336-7340` passes `actorWorksReturnFocus`, and `:6435-6437` preserves the original non-player return page/card.
- Recommendation: before clearing overlays, resolve the play origin through the overlay chain to the actual surviving parent view. Preserve that original return target for episode/season changes inside the existing player. Add navigation tests with nested detail/actor origins and TV focus checks.

### F7 — P2: returning from actor works loses the all-cast modal and its focus target

- Native: `AppRoot.kt:208-217` composes only the top overlay. Opening Actor removes DetailRoute from composition; `DetailRoute.kt:50` calls `viewModel.close()`, which clears `castOpen` (`DetailViewModel.kt:88`). On return, `open` resets the detail state (`:80-86`). `DetailViewModel.actor` (`:126`) records `detail-actor:<id>` even for actors only visible in the all-cast modal.
- Trigger: detail with more than four actors → All cast → select a later actor → Back from actor works.
- Result: return reloads the detail episode view, not the all-cast list. The recorded actor may not be in the visible four-person strip, so its focus request has no target.
- Baseline: `app.js:7251-7253` opens actor works without discarding the cast layer; `:7375-7385` restores its original actor button. The cast list state is separate (`:7294-7311`).
- Recommendation: retain per-overlay presentation state or explicitly reconstruct the all-cast return layer and scroll position. Avoid keeping multiple live detail screens bound to one mutable DetailViewModel. Verify actor number six or later, not only the first strip actor.

### F8 — P2: numeric/LAN account input remains active while the app is backgrounded

- Native: `AccountRoute.kt:33` calls enter/leave only on composition/disposal, unlike SearchRoute's lifecycle observer. `MainActivity.kt:101-104` cancels the account repository login but does not close the account ViewModel editor. `AccountViewModel.kt:57-76,97-117` continues accepting matching phone/code submissions in its Activity-scoped ViewModel.
- Trigger: open the account numeric editor, press HOME or open a system screen, submit through the already displayed LAN page.
- Result: a still-valid five-minute editor can alter the account form in the background; the keypad/dialog and editor survive until route disposal or timeout. Auth cancellation does not revoke this independent input capability.
- Baseline: `app.js:3617-3626` closes numeric input on background, invalidating the corresponding one-shot editor via `number-input.js:27-29`.
- Recommendation: connect account transient input to ON_PAUSE/STOP (with an idempotent foreground API), close editor/country/enlargement states as appropriate, and invalidate delayed creations. Preserve the typed field values. Test background/submit/foreground using a fake input repository and on TV.

## Verification and ownership

- Fixed: none; this assignment explicitly restricted production changes and Gradle execution, while the owners/root were concurrently integrating.
- Lint/type-check/tests: not run by this reviewer. Root must run the unified checks after assigning fixes. Static source inspection is the only evidence here.
- No fresh external framework/API claim or recommendation was required; this review uses repository sources only.
- UI visual equality at 720p/1080p, actual Back/DPAD focus and hardware playback remain separate required acceptance. A source fix or passing ViewModel test alone does not close those rows.
