# Navigation, retained playback and TV focus

## 1. Scope / Trigger

Apply when changing `AppNavigation`, Activity intents/lifecycle, detail overlays, focus restoration or player action chrome. A retained ViewModel, a Compose route and a platform window have different lifetimes; conflating them can replay an old episode or restore another overlay's focus.

## 2. Signatures

```kotlin
data class FocusKey(val destinationKey: String, val itemKey: String, val actionKey: String? = null)
data class NavigationOrigin(val destinationKey: String, val focus: FocusKey?, val scrollAnchorId: String? = null)
AppNavigation.start(page: StartupPage)
AppNavigation.play(intent: PlayIntent)
AppNavigation.consumePlaybackRequest(requestId: Long): Boolean
DetailViewModel.open(seriesId: String, contentType: String = "1004", activeVideoId: String? = null,
    initialSection: DetailSection = DetailSection.EPISODES,
    resumePresentation: Boolean = false, presentationId: Long = 0)
DetailViewModel.pause(presentationId: Long? = null)
PlayerDialogInitialFocus(focus: FocusRequester, key: Any?)
SearchViewModel.dismissSuggestions(): Boolean
data class DiscoveryModeFocusRequest(val id: Long, val pageKey: String, val focusKey: String)
DiscoveryViewModel.selectMode(destination: Destination)
DiscoveryViewModel.consumeModeFocus(request: DiscoveryModeFocusRequest): Boolean
LibraryViewModel.openStatistics()
LibraryViewModel.openNotifications()
LibraryViewModel.consumeNotificationEntryFocus(request: Long, owner: RequestContext): Boolean
DateFormats.date(date: LocalDate): String
DateFormats.date(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String
DateFormats.dateTime(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault(), includeSeconds: Boolean = false): String
DateFormats.monthDay(date: LocalDate): String
```

These qualified method lines describe existing signatures; they are not Kotlin extension declarations. Sources: [navigation](../../../app/src/main/kotlin/rocks/aston/hongguotv/AppNavigation.kt), [Activity](../../../app/src/main/kotlin/rocks/aston/hongguotv/MainActivity.kt), [detail](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/detail/DetailViewModel.kt).

## 3. Contracts

- `AppNavigation` is Activity-ViewModel retained. Every explicit `play` increments `playRequestId`, even for an identical `PlayIntent`. Consumption succeeds once for the current, positive, newer request ID. `AppRoot` opens the player only after consumption; recomposition/recreation alone cannot open the original episode again.
- `AppNavigation.start` publishes the configured startup destination and matching `restoreFocus = FocusKey("rail", railKey)` together in one `AppNavigationState` update. Recommended/Rankings/New series/History/Favorites map to `home/ranks/new/history/favorites`. Once `started`, deferred/repeated startup cannot replace explicit navigation or reissue consumed focus. The root dispatches that stable rail key to its focus registry once and clears `restoreFocus`; an off-screen History/Favorites item must compose, scroll into view and receive focus before the first remote key. The first Right enters content once without navigating through unrelated rail items.
- [AppSidebar](../../../app/src/main/kotlin/rocks/aston/hongguotv/AppSidebar.kt) re-reveals a focused rail item after focus or measured navigation viewport height changes. Require a positive viewport height, wait one layout frame, recheck that the item is still focused, then call its `BringIntoViewRequester.bringIntoView()` without another focus request. This handles deferred/pre-content startup and the Continue watching card appearing later and shrinking the scroll viewport. Preserve nearest-edge scrolling with the existing `tvDp(6)` focus-ring allowance; viewport changes must neither recenter visible items nor take focus back from content.
- Start the configured destination before consuming a TV-home launch. `MainActivity` saves `external_launch_consumed`; `onNewIntent` clears it for the new intent, while recreation of a consumed launch keeps it consumed. The initial player foreground value comes from the actual lifecycle state, not just an `onStart` callback that may already have happened.
- Preserve `MainActivity`'s actual `start → consumeLaunchIntent → play` order: explicit play clears any unconsumed startup rail focus while retaining its actual caller origin (the intent's origin, or the outermost covered overlay's origin). Startup focus must not become a fabricated player-return origin. Replacing an existing player still keeps its original caller as described below.
- Details and actor details are overlays with unique `overlayIds`. Return origins are keyed by presentation ID; equal series IDs do not imply equal presentations. Starting playback from a nested overlay retains its outer page origin. Replacing the player episode retains the original return destination.
- Content-to-sidebar Back/Up callbacks use [AppRoot](../../../app/src/main/kotlin/rocks/aston/hongguotv/AppRoot.kt)'s current `sidebarSelection(sidebarDestination)` to derive `sidebarFocusKey`, never a transient global last-focused rail control. Radar maps to Rankings and Calendar to New series. Keep overlay/player Back handling and Statistics' direct navigation Back ahead of this ordinary content-to-rail path.
- Only a dedicated `Destination.Player` uses the restricted detail drawer. Home recommendations use the full detail dialog, including reviews, related shows and actors.
- Ordinary detail/actor dialogs have natural content height with an outer `88%` viewport-height maximum, not a fixed `88%` height. Their width is `min(92% viewport, 1080 scaled dp)` for detail and `min(92% viewport, 1000 scaled dp)` for actors. Episode/season panels retain their own bounded height. The player drawer uses the full viewport width at `LocalTvLayout.viewportWidth <= 800`; otherwise it is `320` scaled dp. `SharedPlayerStage` reserves exactly the same drawer width so the video and overlay cannot disagree about available space.
- Notification popup state belongs to the captured account context. The first successful inbox initializes durable seen IDs without replaying old messages. Queue every later unseen item once; playback, background, overlays and confirmation/input dialogs defer the queue. Dismissing or timing out one item must leave the remaining items available, and a suspended seen write cannot resurrect a dismissed item.
- [LibraryViewModel.openStatistics](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/library/LibraryViewModel.kt) captures the exact `library:statistics` action key in its origin. [StatisticsRoute](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/library/LibraryStatistics.kt) requests `statistics:back` once after entry/owner change and one frame; statistics/loading/reset updates do not retrigger entry focus. Back restores the history action rather than a generic library item.
- Notification-tab initial focus is a VM-owned entry event, not a route-mount effect. Actual `openNotifications` and account-owner reset increment `entryFocusRequest`; [NotificationsRoute](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/library/LibraryRoutes.kt) captures that ID and owner, waits one frame, then focuses `follow-tab:notifications` only after `consumeNotificationEntryFocus` validates the current owner/ID and atomically clears it with compare-and-set. Refresh creates no new entry event. Play/detail/follow-tab navigation clears pending entry focus; their playback/detail origins retain the exact `notification:<id>` or `notification-detail:<id>` action. A Player return may fully remount NotificationsRoute: restore that row and viewport, never reinitialize its tab or let an old owner/ID steal focus.
- Root passes the overlay ID into `DetailRoute`/`DetailViewModel`. Detail cache key is `(RequestContext, presentationId, seriesId, contentType)`, bounded to eight covered presentations. `pause(oldId)` must not cancel the active replacement. Fresh open applies `initialSection`; exact resume restores the prior tab/cast. Initial episode autofocus runs once on a fresh presentation and yields to restored actor focus.
- The [search editor](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/SearchRoute.kt) handles Down before text editing: focus the first actual visible suggestion (`search-suggestion:<key>`), otherwise `search:phone`; Up invokes the current sidebar callback. Left/Right remain text-editing keys. Back intercepts only an open phone dialog or a visible nonempty suggestion list. Empty/failed suggestions close the popup without replacing usable search results or creating a hidden Back trap. [SearchViewModel](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/SearchViewModel.kt) publishes suggestions only for the matching suggestion generation, captured account context and current query. Every edit/dismiss/search/account replacement invalidates the old generation, including dismissal before a popup exists; an uncooperative same-query success, empty response or failure cannot reopen/close a replacement popup.
- Explicit discovery mode clicks create one uncached `DiscoveryModeFocusRequest` with a new ID, target page and mode-control key, separate from cached page data. [DiscoveryRoute](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryRoute.kt) mounts a workspace only when its route `pageKey` matches the retained VM destination. Scroll its heading into composition, wait for its layout/requesters, then call `consumeModeFocus` before requesting focus. A stale workspace under a replacement saveable-state key cannot consume the target's request. Delayed Radar/Calendar data and later refreshes must not replay this transfer or move a deliberately scrolled result.
- [DiscoveryViewModel](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryViewModel.kt) consumes/cancels mode focus by compare-and-set of the full request; the latest click supersedes earlier IDs. Clear pending transfer on account change, another sidebar destination, Back or target removal. `attachModeRoute`/`detachModeRoute` track route-owner identity; detach yields through replacement composition, then cancels if the requested target never mounted. Cached sidebar/mode returns restore their query/content and navigation origin without retaining a prior focus request.
- A native `Dialog` has its own focus root; the covered window may retain a focused semantics node. Inject test keys into an explicitly identified focusable control. Visible focus is distinct from selection; preserve stable item/action keys across pagination, deletion and return.
- [PlayerDialogInitialFocus](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/PlayerPanels.kt) runs inside the Dialog content, observes that content window's `LocalWindowInfo.current.isWindowFocused`, waits one layout frame, then requests initial focus once per `(FocusRequester, key)`. Do not request before the Dialog window owns focus or repeatedly steal focus when it returns. Speed/quality initially focus the selected option; each EOF prompt uses its `(source, kind)` key to focus Later/cancel rather than retain the preceding prompt's confirm focus.
- Low-height quality/speed/composer panels keep the existing visual placement and option set while allowing their content area to scroll. The speed list remains the original two columns of `0.5, 0.75, 1.0, 1.25, 1.5, 2.0`; the last row, composer actions and close control must stay reachable by D-pad without clipped controls or extra options. A long [license body](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/settings/SettingsRoute.kt) is a focusable vertical scroll region with visible focus and unchanged body styling; Up at its start returns to Back, and exiting detail restores the selected license. These scroll paths require actual device validation.
- `HongguoTheme` supplies the shared Foundation `NearestEdgeBringIntoViewSpec` via `LocalBringIntoViewSpec`; keep its default nearest-edge behavior. An already visible focused item stays still; an off-screen item scrolls only enough to reveal its nearest edge, and an oversized item spanning the viewport does not jump to a TV pivot. Tail loading and focus handoff follow [paging and scroll](paging-and-scroll.md).
- Centered controls must size the actual content region, not only their outer surface. In pinned TV Material `1.1.0`, the clickable Surface's second inner `Box` uses `propagateMinConstraints = false`; caller minimum/fixed dimensions do not become the natural content's minimum dimensions. Preserve the ordering in [TvButton/TvChip](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/designsystem/Components.kt) and [TvAccountAction](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/designsystem/AccountAction.kt): caller constraints and existing minimum/padding, then `width(IntrinsicSize.Max).height(IntrinsicSize.Min)` on the control, then a `fillMaxSize()` content `Box`/`Row` with centered alignment. This preserves wrap-content width/height while centering within extra fixed/minimum space; an unconditional outer fill must not expand a natural-width control to its row.
- Treat icon + spacing + text, a tab label + count badge, or stacked calendar labels as one centered content group; centering only the text shifts the group. Centered multiline text also needs `TextAlign.Center` so its short final line is centered within the paragraph. Keep original left-aligned subnavigation/list rows, page headings and body copy aligned as before. At font scales `1.0` and `1.2`, normal/selected/focused controls must retain complete paragraph width/height and original fixed/minimum/natural geometry; semantics text alone does not prove centering or lack of clipping.
- In [SharedPlayerStage](../../../feature/src/main/kotlin/rocks/aston/hongguotv/feature/player/SharedPlayerStage.kt), format counts first, measure all three strings with the rendering style (`19sp`, `SemiBold`), then use their maximum width plus `18` scaled dp, with a `66` scaled-dp minimum. `PlayerAction` count stays one line with `softWrap=false`. The `万` suffix is content and cannot be clipped. Favorite uses the outlined/filled five-point star and retains favorite accessibility/selection semantics.
- User-visible copy describes content, actions, necessary status or recoverable errors. Do not add connected/debug/storage-origin explanations to ordinary screens. Keep accessible labels even when visible helper text is removed.
- Full user-facing numeric dates share [DateFormats](../../../core/src/main/kotlin/rocks/aston/hongguotv/core/designsystem/DateFormats.kt): `yyyy/M/d`, with unpadded month/day and `Locale.ROOT` numeric ordering. Full timestamps retain 24-hour `HH:mm` or existing seconds precision (`HH:mm:ss`). Preserve each field's timezone meaning: history/notifications/statistics/device diagnostics use the device-local calendar/zone, resolved per call; publication/reservation times explicitly use `Asia/Shanghai`. Keep chart compact `M/d`, split calendar month/day, standalone `HH:mm` and relative times in their existing forms. This changes presentation only, not ISO storage/query keys or business-date boundaries.

## 4. Validation & Error Matrix

| Condition | Required behavior |
| --- | --- |
| Consumed or obsolete play request | `consumePlaybackRequest` returns false; no player reopen |
| Same explicit play intent requested again | New request ID; consume and open once |
| Startup destination is first published | Publish its matching rail focus in the same state; reveal off-screen initial selections |
| Focus precedes placement or Continue watching shrinks the rail viewport | Wait a frame and reveal the still-focused item without requesting focus again |
| Startup runs after explicit navigation or after its focus was consumed | Leave the page/focus unchanged; no second startup request |
| Explicit play follows startup before rail focus consumption | Clear pending startup focus; Back restores the actual origin only |
| Same series nested through an actor | Independent detail presentation and exact return origin |
| Old route disposed after replacement | `pause(oldId)` leaves the new route active |
| Account revision changes | Clear incompatible detail presentation cache and fence late loads |
| Content Back after transient focus on another rail control | Focus the current sidebar selection: Radar→Rankings, Calendar→New series |
| Statistics data refreshes or notifications remount after Player | Keep the selected statistics control or exact notification origin; no repeated entry focus |
| Notification entry callback has an obsolete owner or request ID | Consume fails; no tab focus request |
| Search has no visible suggestions or its optional request fails | Down goes to scan; Up goes to the sidebar; Back remains available to outer navigation |
| Suggestions were dismissed or superseded while a request ignored cancellation | Reject its late success/empty/error using generation, account and query |
| Discovery target has not mounted, or pending transfer is abandoned | Do not focus the retained old workspace; cancel only that request and preserve the current sidebar/origin |
| Radar/Calendar data arrives or a page refreshes after mode focus | Keep the user's current focus and scroll; no second heading transfer |
| Dialog and background both appear focused in semantics | Target a specific control/root; do not assert global `isFocused()` uniqueness |
| Dialog content window is not yet focused | Defer its initial focus until window focus plus one frame; request once for that presentation key |
| Low-height speed/composer or long license content | Scroll content with reachable actions/close; preserve options and return focus |
| Decimal count needs more than the minimum width | Grow the uniform action column; keep the unit visible |
| Detail opened from Home versus dedicated Player | Full dialog from Home; restricted drawer only from Player |
| Short ordinary detail or viewport width <=800 | Natural dialog height capped at 88%; a player drawer spans the viewport and reserves that same stage width |
| Focus moves between already visible rows | No recentering; reveal only an item that crosses the viewport edge |
| Fixed/minimum control size exceeds natural text size | Fill the inner content region and center it; preserve the caller's outer dimensions |
| Icon/badge or multiline centered content | Center the complete group and every visible paragraph line; preserve intentional left alignment elsewhere |
| Font scale increases to 1.2 | No paragraph overflow or clipping; natural controls retain wrap sizing |
| Full date has a single-digit month/day or device zone changes | Use unpadded `yyyy/M/d` and the current intended local/explicit zone; keep 24-hour time precision |
| Multiple new notifications arrive during playback | Retain all queued arrivals and show them in order after leaving playback |
| First inbox for an account | Initialize seen IDs without popping existing notifications |

## 5. Good / Base / Bad Cases

- Good: play episode A, explicitly switch to B, recreate the Activity; the retained B session continues without consuming A again.
- Base: open detail, open an actor, return; the original cast control/tab is restored.
- Layout: a wide numeric key centers its paragraph in both axes; an unconstrained account action retains the pre-centering natural size, and a detail icon/label pair is centered as a group.
- Bad: cache by series ID, or call `player.open` for every composition; nested same-series overlays and current playback lose their state.

## 6. Tests Required

- [AppNavigationTest](../../../app/src/test/kotlin/rocks/aston/hongguotv/AppNavigationTest.kt): startup destination/rail mapping in one state, repeated/deferred startup protection, actual start-before-play launch order clearing pending rail focus while retaining null/explicit origins, one playback consumption across recreation, explicit identical replay, stale request rejection, nested origins and player replacement.
- [AppSidebarFocusTest](../../../app/src/androidTest/kotlin/rocks/aston/hongguotv/AppSidebarFocusTest.kt): actual History/Favorites startup selects/focuses/reveals the off-screen rail item before input, including Activity pre-start before content, consumes initial focus, and the first Right enters content exactly once; repeated start must not steal it back. Expanded/icon rails retain nearest-edge behavior. Require deferred layout/viewport-shrink reveal while preserving focus and the 6dp allowance; these are required device checks, not an unrun build/device PASS.
- [AppPresentationPolicyTest](../../../app/src/test/kotlin/rocks/aston/hongguotv/AppPresentationPolicyTest.kt): Home/player drawer choice, first-inbox suppression, batch queue/deduplication, deferred display and independent account state.
- [LibraryReturnFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/library/LibraryReturnFocusTest.kt): Statistics entry/back preserves `library:statistics`, chart/preference refresh does not steal focus, and notifications focus their tab only on actual entry while refresh/Player unmount-remount preserves the exact row action. [LibraryViewModelTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/library/LibraryViewModelTest.kt) checks distinct play/detail notification origins and owner-fenced viewport retention. Require stale owner/entry-ID rejection and cancellation before navigation; separately verify Radar/Calendar content Back targets the current sidebar selection. These remain required checks, not an unrun build/device PASS.
- [DetailViewModelTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/detail/DetailViewModelTest.kt): same-series nested identity, late old dispose, owner switch and exact resume without reloading.
- [SearchDiscoveryFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/discover/SearchDiscoveryFocusTest.kt): real suggestion Down/Up, empty/keyword/error scan fallback, horizontal editing and no invisible Back intercept. [SearchViewModelTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/discover/SearchViewModelTest.kt): empty/error popup closure, same-query late empty/error rejection, account-revision fencing and pending dismissal without reopening.
- [DiscoveryModeFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryModeFocusTest.kt): correct workspace across destination replacement, delayed Radar/Calendar data, no refresh refocus/scroll reset, exact Back origin/query restoration, latest-click-only transfer, account/sidebar cancellation and target never mounted. [DiscoveryViewModelTest](../../../feature/src/test/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryViewModelTest.kt) additionally checks cached mode/query/deep-page retention. Record actual run outcomes separately from these required contracts.
- [DetailCastFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/detail/DetailCastFocusTest.kt): D-pad activation of the fourth column/sixth actor and header actor return using actual Route/VM plus explicit target matchers.
- [PlayerFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/player/PlayerFocusTest.kt): real Dialog selected-speed initial focus, original two-column options, and short-screen D-pad access through the complete last row back to Close. Also verify the low-height composer field/phone/send paths and once-only focus after window reacquisition. [SettingsLicenseFocusTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/settings/SettingsLicenseFocusTest.kt) requires focusable license scrolling, Up-at-start Back, selected-license restoration and Close. These are required assertions; no device pass is implied here.
- [ThemeFocusScrollTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/designsystem/ThemeFocusScrollTest.kt): visible list/grid rows keep their positions, crossing the bottom reveals only the next edge, and an oversized visible item does not jump. Compare short/long normal dialogs and <=800/>800 drawer/stage geometry on the target viewport; these are required checks, not evidence of a completed run.
- [ControlContentAlignmentTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/designsystem/ControlContentAlignmentTest.kt): paragraph center versus the actual fixed/minimum control at 1.0/1.2 font scale, selected/focused states, original wrap-size equivalence, multiline empty-state line centers and a pre-fix Material-button negative control. Assert `TextLayoutResult.didOverflowWidth/Height == false`, not only label existence.
- [DiscoveryDetailControlAlignmentTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryDetailControlAlignmentTest.kt): icon/text and label/badge group centers, each wrapped filter line, calendar/episode/close fixed dimensions, natural pills and preserved left-padded rank subnavigation at 1.0/1.2. [LibraryControlAlignmentTest](../../../feature/src/androidTest/kotlin/rocks/aston/hongguotv/feature/library/LibraryControlAlignmentTest.kt): library/home labels before and after focus, disabled labels, natural toolbar/channel widths, reservation minimum width, card-wide remove action and tab underline geometry. These test files describe required geometric checks; record their actual run results in the validation ledger.
- [DateFormatsTest](../../../core/src/test/kotlin/rocks/aston/hongguotv/core/designsystem/DateFormatsTest.kt): unpadded full/compact dates across locales, default-zone changes after formatter initialization, explicit Beijing publication time, calendar-year boundaries and retained minutes/seconds precision. Compare affected full-date labels separately from unchanged compact/calendar/clock/relative displays.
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

Wrong: treat a pending suggestions request as an open popup, or focus a discovery heading whenever its data/loading state changes.

Correct: derive popup visibility from accepted nonempty rows and invalidate dismissed generations; transfer discovery focus once through a current request ID after the matching workspace/heading mounts.

Wrong: rely on the Material Button's natural content alignment after adding only `defaultMinSize`, or add outer `fillMaxWidth()` to repair text centering in a wrap-content action.

Correct: retain caller constraints, use the existing intrinsic outer bounds, and fill/center the bounded content region. The sizing/content portion of `TvButton` is:

```kotlin
// Button modifier, after the caller's modifier/focus/semantics:
.defaultMinSize(minHeight = tvDp(44))
.width(IntrinsicSize.Max).height(IntrinsicSize.Min)

// Inside the Button's content:
Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Text(text, fontSize = tvSp(18), maxLines = 1, overflow = TextOverflow.Ellipsis)
}
```
