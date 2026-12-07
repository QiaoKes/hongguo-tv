# Navigation, retained playback and TV focus

## 1. Scope / Trigger

Apply when changing `AppNavigation`, Activity intents/lifecycle, detail overlays, focus restoration or player action chrome. A retained ViewModel, a Compose route and a platform window have different lifetimes; conflating them can replay an old episode or restore another overlay's focus.

## 2. Signatures

```kotlin
data class FocusKey(val destinationKey: String, val itemKey: String, val actionKey: String? = null)
data class NavigationOrigin(val destinationKey: String, val focus: FocusKey?, val scrollAnchorId: String? = null)
AppNavigation.play(intent: PlayIntent)
AppNavigation.consumePlaybackRequest(requestId: Long): Boolean
DetailViewModel.open(seriesId: String, contentType: String = "1004", activeVideoId: String? = null,
    initialSection: DetailSection = DetailSection.EPISODES,
    resumePresentation: Boolean = false, presentationId: Long = 0)
DetailViewModel.pause(presentationId: Long? = null)
```

These qualified method lines describe existing signatures; they are not Kotlin extension declarations. Sources: [navigation](../../../app/src/main/kotlin/rocks/aston/hongguotv/AppNavigation.kt), [Activity](../../../app/src/main/kotlin/rocks/aston/hongguotv/MainActivity.kt), [detail](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/detail/DetailViewModel.kt).

## 3. Contracts

- `AppNavigation` is Activity-ViewModel retained. Every explicit `play` increments `playRequestId`, even for an identical `PlayIntent`. Consumption succeeds once for the current, positive, newer request ID. `AppRoot` opens the player only after consumption; recomposition/recreation alone cannot open the original episode again.
- Start the configured destination before consuming a TV-home launch. `MainActivity` saves `external_launch_consumed`; `onNewIntent` clears it for the new intent, while recreation of a consumed launch keeps it consumed. The initial player foreground value comes from the actual lifecycle state, not just an `onStart` callback that may already have happened.
- Details and actor details are overlays with unique `overlayIds`. Return origins are keyed by presentation ID; equal series IDs do not imply equal presentations. Starting playback from a nested overlay retains its outer page origin. Replacing the player episode retains the original return destination.
- Only a dedicated `Destination.Player` uses the restricted detail drawer. Home recommendations use the full detail dialog, including reviews, related shows and actors.
- Notification popup state belongs to the captured account context. The first successful inbox initializes durable seen IDs without replaying old messages. Queue every later unseen item once; playback, background, overlays and confirmation/input dialogs defer the queue. Dismissing or timing out one item must leave the remaining items available, and a suspended seen write cannot resurrect a dismissed item.
- Root passes the overlay ID into `DetailRoute`/`DetailViewModel`. Detail cache key is `(RequestContext, presentationId, seriesId, contentType)`, bounded to eight covered presentations. `pause(oldId)` must not cancel the active replacement. Fresh open applies `initialSection`; exact resume restores the prior tab/cast. Initial episode autofocus runs once on a fresh presentation and yields to restored actor focus.
- A native `Dialog` has its own focus root; the covered window may retain a focused semantics node. Inject test keys into an explicitly identified focusable control. Visible focus is distinct from selection; preserve stable item/action keys across pagination, deletion and return.
- In [SharedPlayerStage](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/SharedPlayerStage.kt), format counts first, measure all three strings with the rendering style (`19sp`, `SemiBold`), then use their maximum width plus `18` scaled dp, with a `66` scaled-dp minimum. `PlayerAction` count stays one line with `softWrap=false`. The `万` suffix is content and cannot be clipped. Favorite uses the outlined/filled five-point star and retains favorite accessibility/selection semantics.
- User-visible copy describes content, actions, necessary status or recoverable errors. Do not add connected/debug/storage-origin explanations to ordinary screens. Keep accessible labels even when visible helper text is removed.

## 4. Validation & Error Matrix

| Condition | Required behavior |
| --- | --- |
| Consumed or obsolete play request | `consumePlaybackRequest` returns false; no player reopen |
| Same explicit play intent requested again | New request ID; consume and open once |
| Same series nested through an actor | Independent detail presentation and exact return origin |
| Old route disposed after replacement | `pause(oldId)` leaves the new route active |
| Account revision changes | Clear incompatible detail presentation cache and fence late loads |
| Dialog and background both appear focused in semantics | Target a specific control/root; do not assert global `isFocused()` uniqueness |
| Decimal count needs more than the minimum width | Grow the uniform action column; keep the unit visible |
| Detail opened from Home versus dedicated Player | Full dialog from Home; restricted drawer only from Player |
| Multiple new notifications arrive during playback | Retain all queued arrivals and show them in order after leaving playback |
| First inbox for an account | Initialize seen IDs without popping existing notifications |

## 5. Good / Base / Bad Cases

- Good: play episode A, explicitly switch to B, recreate the Activity; the retained B session continues without consuming A again.
- Base: open detail, open an actor, return; the original cast control/tab is restored.
- Bad: cache by series ID, or call `player.open` for every composition; nested same-series overlays and current playback lose their state.

## 6. Tests Required

- [AppNavigationTest](../../../app/src/test/kotlin/rocks/aston/hongguotv/AppNavigationTest.kt): one consumption across recreation, explicit identical replay, stale request rejection, nested origins and player replacement.
- [AppPresentationPolicyTest](../../../app/src/test/kotlin/rocks/aston/hongguotv/AppPresentationPolicyTest.kt): Home/player drawer choice, first-inbox suppression, batch queue/deduplication, deferred display and independent account state.
- [DetailViewModelTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/detail/DetailViewModelTest.kt): same-series nested identity, late old dispose, owner switch and exact resume without reloading.
- [DetailCastFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/detail/DetailCastFocusTest.kt): D-pad activation of the fourth column/sixth actor and header actor return using actual Route/VM plus explicit target matchers.
- Device check after affected lifecycle/chrome changes: episode/position across Activity recreation; long-press/back/modal return; visible whole decimal counts such as `7.0万` and `231.0万`. Record observed evidence in the validation ledger; a JVM test does not prove pixels or Android lifecycle behavior.

## 7. Wrong vs Correct

Wrong: `LaunchedEffect(destination) { player.open(destination.intent) }` replays a retained navigation entry after recreation.

Correct (inside the actual destination type check):

```kotlin
if (navigation.consumePlaybackRequest(nav.playRequestId)) {
    models.player.open(destination.intent)
}
```

Wrong: `compose.onNode(isFocused()).performKeyInput { ... }` spans the background and Dialog roots.

Correct: identify the intended text/content-description plus `isFocusable()`, assert that control is focused, then call `performKeyInput` on it, as in `DetailCastFocusTest`.
