# Discover/detail implementation evidence

Date: 2026-12-06. Source oracle: v2@dbe3517. This is an implementation checkpoint; UI/device parity is pending.

## Owned native paths

- `feature/src/main/kotlin/rocks/aston/hongguotv/feature/discover/DiscoveryState.kt`: retained-page merge, dependent category filter reset, Radar metric/type projection.
- `SearchViewModel.kt`, `SearchRoute.kt`: browse and keyword states, native IME editor, 100 UTF-16-unit input bound, 220ms cancellable suggestions, history removal/clear, anonymous discovery projections, source-owned cursors, owner/query fences, native phone QR and foreground lease lifetime.
- `DiscoveryViewModel.kt`, `DiscoveryRoute.kt`: category query, official rank tree/subtree and scalar mutually exclusive panel/background draft, apply/cancel, official/growth Radar metrics/types/status and stale read support, new-series gender, calendar dates and confirmed reservations.
- `feature/src/main/kotlin/rocks/aston/hongguotv/feature/detail/DetailViewModel.kt`, `DetailRoute.kt`: normal detail vs player drawer presentation, selected/remembered episode beyond200, explicit episode play intent, album1003 detail vs upload1001 playback, seasons/upcoming reservation, cast/all-cast/actor and social tabs.
- `ActorViewModel.kt`: owner-bound complete works continuation and stale result isolation; actor rank targets use actor ID rather than synthetic series card key.

All production reads/mutations use frozen core/model repository interfaces. No raw JSON, account store access, signer, network client, libmpv instance or sibling feature implementation is imported by this lane.

## Integration contract

- `SearchViewModel(catalog,settings,accounts,phoneInput,navigator)`; `SearchRoute(viewModel,modifier,onSidebarFocus,active)`. Root may call initialize(initialQuery) before route entry for explicit search destinations. Active must be false while a root overlay/exit prompt prevents phone searches; it is combined with the resumed lifecycle.
- `DiscoveryViewModel(catalog,library,accounts,navigator)`; `DiscoveryRoute(viewModel,destination,modifier,onSidebarFocus)`. Route uses enter(destination) for sidebar cache restoration; explicit filter changes use open.
- `DetailViewModel(series,library,accounts,navigator)`; `DetailRoute(viewModel,seriesId,contentType,drawer,activeVideoId,onDismiss,modifier,initialSection,resumePresentation)`. Root hosts regular dialog or320px drawer and synchronizes Surface viewport; this lane creates no media host. Explicit resume restores an existing owner/series/type presentation after an actor/related overlay; a fresh open honors initialSection.
- `ActorViewModel(actors,accounts,navigator)`; `ActorRoute(viewModel,actorId,onDismiss,modifier)`.
- Search displays only the persistent bookmark QR and consumes only the current foreground SEARCH lease. It never starts/cancels a one-shot editor or consumes another editor's submission. Foreground lease renews every3s against implementation TTL10s; canceled creation is retired before acquiring a replacement, and releases only its captured ID. Account, lifecycle and request-generation fences apply before and after exact submission/session acknowledgement.
- Calendar does not expose gender: original app.js renderNewMode intentionally hides that filter and upstream calendar gender_type remains2. New-series filters retain ALL2/MALE1/FEMALE0.

## Checks and remaining acceptance

- Literal locale-key scan against native zh-CN catalog: no unknown keys. Shared catalogs include original zh-CN/zh-TW/ja-JP values and owner-provided content.loadMore.
- Root centralized compile/test requested; results pending at this checkpoint.
- `DiscoveryStateTest`: stable merge/exact large IDs, empty advancing pages, explicit-all/dependent filters and genre path, Radar metric/type ordering.
- `SearchViewModelTest`: noncancellable abandoned query, delayed old-owner response, failed continuation retains cards and retries same source cursor.
- `DetailIntentTest`: live VID ahead of history, episode240 and shortened-directory clamp, exact album upload identity/type, explicit content type.
- Native IME, DPAD grid/row edges, scroll/focus return, modal focus trap and QR rendering require Android TV emulator acceptance by root. Screenshots at720p/1080p and live read endpoints remain pending.
- Root navigation must retain Compose saveable scroll state or coordinate owned scroll anchors, and must restore origin focus keys when modal/player exits. Initial season tab routing is requested through root-owned pure DetailSection contract.
- No live SMS/publication was requested or performed; no reference implementation deleted by this lane.

## Integration follow-up (2026-12-07)

Root reported the eight production files passed central feature compilation before these follow-ups. Added DetailRoute.initialSection and one-time ViewModel initialization: subsequent active-video/section recompositions retain the user's selected tab; reopening or switching series uses the requested initial section. All search/discover/actor/detail navigation origins now carry exact focus registry keys in FocusKey.actionKey. Root supplies SaveableStateHolder per stable destination type for scroll retention.

Added DetailViewModelTest (2 scenarios): initial section vs subsequent user-selected tab/reopen, and episode/header playback exact focus keys. These new tests and the changed production files await the next centralized gate; no child Gradle process was run.

## Integration review follow-up (2026-12-07)

Root reported 43 centralized feature unit tests passing before this review follow-up. Current changes await another centralized compile/test gate:

- Search QR now uses the stable bookmark and the existing localized bookmark/reconnect hints. Closing the QR keeps foreground reusable search available; pause, route removal and account replacement invalidate ownership and retire exact leases. Delayed acquisition cannot open a dialog, and delayed acknowledgement cannot search or close a replacement account's QR.
- Rank/Radar and new/calendar switches use Navigator destinations with exact switch focus origins, so returning from a modal or standalone player cannot re-enter an obsolete parent mode. Per-mode query, complete accumulated pages and Radar selections are retained.
- Successful empty pages are distinct from an uninitialized page. Empty advancing or exhausted pages survive mode returns without restarting first-page requests; an advancing empty page exposes continuation/retry in the native list.
- Added six SearchViewModel regressions for stable repeated bookmark submissions, foreign-editor isolation, pause/route-removal/QR-close races, serialized replacement creation and account-switch acknowledgement. Added four DiscoveryViewModel regressions for deep calendar pages and exact detail/player origins, Radar state returns, empty advancing cursors and terminal empty pages.

SearchRoute now exposes the approved active flag and combines it with current lifecycle state on every lifecycle event; an old ON_RESUME cannot bypass a root overlay's active=false. Root integrates overlay/exit eligibility.

Detail overlays pause rather than permanently clear when temporarily covered. A bounded eight-entry cache is keyed by owner/revision/series/type; explicit resume retains cast visibility and the selected tab, while fresh opens and account replacement reset them. Header actors and the all-cast dialog use distinct exact focus keys to prevent duplicate registration/detach, and episode initial focus is suppressed while the all-cast dialog is open. Three regressions cover sixth-actor return, separate A/B detail presentations vs fresh initialSection, and account isolation. Root supplies the matching overlay SaveableStateHolder for Lazy scroll state.

Actual Android TV focus movement, QR rendering and modal eligibility remain root-owned device acceptance. No Gradle or device process was run by this lane.


## Visual parity correction (2026-12-07)

The visual review is source based; no emulator screenshots or connected-test results are claimed by this lane. Oracle anchors remain in `core/cmd/hongguotv/ui/app.css` and `app.js` until root's deletion gate.

- Search hot results follow CSS546–562: two wrapping columns, 42px minimum targets, position/title/score, per-card exact navigation origins. Query-only guesses invoke search; a real series invokes playback with its supplied content type, matching app.js discovery activation. The search page now uses one LazyColumn for headings, discovery, selectors and lazy poster rows, so headers scroll away when moving through results. The suggestions list remains explicitly height bounded.
- Official ranks follow CSS644–678/867–869: underline kind tabs, 140/160px vertical subnavigation, right-side heading/list, compact rank/cover/action tracks and text sizes. Existing filter draft, cursors and cache behavior remain intact.
- Calendar dates follow CSS748–755 and app.js7757–7765: weekday/today and M/d on 88×70 minimum date targets. Calendar still has no audience selector.
- Radar follows CSS1186–1206: whole-row remote targets, fixed metric tracks, single-line ellipsis, horizontal overflow with left/right remote scrolling. The source track widths require at least1002px official/931px growth once gaps and padding are included; the narrow TV viewport scrolls rather than wrapping metrics.
- Detail follows CSS796–827/972–987: 76×106 header cover, title/meta/intro and follow/favorite icon actions, underline tabs, season covers/status rows, 58px minimum episode tracks, four-column all-cast grid and circular avatars. Header cast and all-cast retain different exact focus keys. The existing icon paths were ported from index.html into `detail_ic_follow.xml`/`detail_ic_favorite.xml`.
- Actor uses the shared ACTOR poster style (four columns at960px; six above1080px), with its existing52px circle avatar and source14px title/12px metadata. New and related content use the shared NEW/RELATED styles; root owns outer overlay sizing.

Added `SearchViewModelTest.discoverySeriesPlaysItsExactTypeWhileQueryOnlyGuessStartsSearch`, `SearchDiscoveryFocusTest.hotBoardWrapsIntoTwoColumnsAndRetainsScoreAndRemoteOrigin`, and `DetailCastFocusTest.fourthColumnAndSixthActorReturnKeepTheirExactRemoteTarget`. The two Android tests assert actual row geometry, DPAD movement and exact focus restoration after temporary removal; execution is root-owned and pending. Latest local read-only checks: all literal tvText keys exist in zh-CN, all seven dynamic weekday keys exist, both new vector XML files parse, and owned production Kotlin has no trailing whitespace. Parent requested centralized compilation and test execution; this lane ran no Gradle or device process.


## User-requested visible copy cleanup (2026-12-07)

The user's follow-up takes priority over literal baseline copy parity. SearchRoute no longer renders the title subtitle (search.description), bookmark-saving explanation or LAN/page-eligibility explanation. The QR title/image/accessibility text, operational URL, reconnect/close actions, loading and real failures remain. DiscoveryRoute replaces the Radar status paragraph (duplicated selected filters, both datasets' counts and cache explanation) with the selected dataset's actual date and loaded result count; its official-mode button uses the concise existing rank.official label instead of rank.officialSnapshot. Detail/actor text is actual content, episode/season status, results, errors or action names, so no changes were needed there. Focus keys and accessibility semantics were preserved. Static locale-reference and whitespace checks passed for both changed routes. No new tests, Gradle or device process were run for these reversible visible-copy changes; root owns integration validation.


## Reentrant detail identity and episode focus (2026-12-07)

DetailRoute and DetailViewModel.open now have trailing presentationId: Long = 0. Root passes the unique navigation overlay ID. PresentationKey includes captured context, presentationId, seriesId and contentType; pause/close use the active entry key rather than the currently displayed series. A fresh second instance of the same series can neither remove nor overwrite the first instance's saved cast/tab state. Route disposal carries its presentationId and is ignored if a newer instance owns the VM. The bounded eight-entry cache and account-replacement clearing remain unchanged.

The route saves a per-presentation pending flag for initial episode focus. A fresh presentation may scroll/focus the current episode once; resumePresentation suppresses this behavior so a root-restored header actor or cast actor retains focus.

Added two unit regressions: Search→A(SEASONS/all-cast actor6)→Actor→fresh same A→Back Actor→Back original A, and active same-series replacement with a delayed old-route disposal. Added two real DetailRoute/DetailViewModel Android tests to DetailCastFocusTest: the same nested chain retaining actor6/SEASONS, and EPISODES→ordinary header actor→Back without the episode grid stealing focus. Existing four-column geometry coverage remains. Four owned code files passed whitespace and static identity/focus-contract checks. Compilation, unit execution and connected Android results are pending root's centralized gate; this lane ran no Gradle or device process.


## Connected-test selector correction (2026-12-07)

Read the complete current feature connected XML failure for sameSeriesOpenedFromActorReturnsToTheOriginalCastAndSeasons. The failure occurs before key injection at the actor6 activation: the global isFocused() matcher finds both covered-window Button #57 (“全部演员”) and native Dialog Button #133 (“Actor6”). They are distinct controls in separate focus owners, not a parent/child duplicate. No same-window product focus conflict is established by this failure. The test helper now accepts the intended control's explicit text/contentDescription matcher, asserts that control is focused, then injects into that control's root. Production code remains unchanged. Explicit-target and whitespace static checks passed. The current XML reports headerActorReturnKeepsActorFocusWhileEpisodesRemainVisible and fourthColumnAndSixthActorReturnKeepTheirExactRemoteTarget passing; the corrected nested-chain test awaits root's rerun. This lane ran no Gradle or device process.


## Actual upgrade search follow-up (2026-12-07)

Root authorized extending this lane to NativeSettingsRepository and its settings tests. The external native-first-migration.zip was inspected only for schema/validity: search-history.json has the expected object/items-array/two-string shape, both entries pass blank/control/length checks, and search-history is inventoried in the migration marker. No private query values were printed or copied into the repository. SearchViewModel collects the history StateFlow and preserves it across account/discovery updates; SearchRoute renders a nonempty history before guesses while browsing.

The per-entry normalizer used the JDK-only inline (?U) flag; history's runCatching discarded normalization failures. Replaced it with the portable Unicode separator expression already used by NativePhoneInputRepository: [\\p{Z}\\s\\u0085]+. Initialization still leaves the old file bytes untouched; updates retain unknown fields and the existing schema/limit. Whole Kotlin/Java search found no other executable (?U) or UNICODE_CHARACTER_CLASS use. New Android NativeSettingsRepositoryTest cases verify reading two synthetic old-schema queries without rewriting bytes, plus Unicode separator write/restart/dedup with old records and unknown fields retained. The tests use an isolated cache directory and never alter production search history or preferences.

Root's loaded search screenshot and observed bounds show exactly two accepted hot controls (positions1/6) followed by filters/posters. Neither the old UI (app.js7979–8030, app.css546–562) nor SearchHotItems collapses the list: both iterate every accepted item into wrapping rows. Both old Go search_discovery.go and NativeCatalogRepository keep the same supported content types, ID validation, deduplication and six-accepted-item cap. No raw live response was retained, so which rows were absent/filtered is unverified; no parser contract or production count was changed. Added a real SearchRoute/ViewModel layout test with two history entries and ten accepted synthetic hot items; it scrolls to every card/score and the following catalog poster to guard against a UI height/take truncation independently of wire filtering.

Owned whitespace/static checks passed. Compilation and both Android test suites remain pending root's centralized gate; no Gradle or device command was run by this lane.
