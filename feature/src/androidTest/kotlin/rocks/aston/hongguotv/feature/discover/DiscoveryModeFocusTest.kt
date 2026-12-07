package rocks.aston.hongguotv.feature.discover

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*

/** Retains the VM while replacing the actual destination's saved composition, as AppRoot does. */
@OptIn(ExperimentalTestApi::class)
class DiscoveryModeFocusTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var focus: TvFocusRegistry

    @Test fun rankModeFocusSurvivesDestinationReplacementAndDelayedRadarData() = check(Destination.Ranks()) { fixture ->
        confirmMode("榜单雷达", "rank-view:radar")
        compose.waitUntil { fixture.model.pendingModeFocus.value == null && fixture.model.state.value.destination == Destination.Radar }
        mode("榜单雷达").assertIsFocused()
        compose.onNodeWithTag("discover-heading").assertIsDisplayed()
        compose.runOnIdle { focus.request("radar:refresh") }
        action("刷新").assertIsFocused()
        fixture.catalog.radar.complete(radarSnapshot())
        compose.waitUntil { fixture.model.state.value.radar != null && !fixture.model.state.value.results.loading }
        action("刷新").assertIsFocused()

        // Loading again must retain a deliberately scrolled result, rather than replay mode entry.
        compose.runOnIdle { focus.request("radar-result:radar-20") }
        val row = action("Radar 20")
        row.assertIsDisplayed().assertIsFocused()
        val top = row.fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithTag("discover-heading").assertIsNotDisplayed()
        compose.runOnIdle { fixture.model.refresh() }
        compose.waitUntil { fixture.catalog.radarReads == 2 && !fixture.model.state.value.results.loading }
        row.assertIsDisplayed().assertIsFocused()
        assertEquals(top, row.fetchSemanticsNode().boundsInRoot.top, 1f)
        action("推荐").assertIsNotFocused()
    }

    @Test fun calendarModeBackRestoresTheNewSeriesQueryAndItsClickedOrigin() = check(Destination.NewSeries()) { fixture ->
        compose.runOnIdle { fixture.model.selectGender(GenderFilter.FEMALE) }
        compose.waitUntil { !fixture.model.state.value.results.loading && fixture.catalog.newQueries.lastOrNull()?.gender == GenderFilter.FEMALE }
        val newReads = fixture.catalog.newQueries.size
        confirmMode("上新日历", "release-view:calendar")
        compose.waitUntil { fixture.model.pendingModeFocus.value == null && fixture.model.state.value.destination is Destination.Calendar }
        mode("上新日历").assertIsFocused()
        fixture.catalog.calendar.complete(page())
        compose.waitUntil { fixture.model.state.value.results.hasLoaded && !fixture.model.state.value.results.loading }
        mode("上新日历").assertIsFocused()

        compose.runOnIdle { fixture.navigation.back() }
        compose.waitUntil { fixture.model.state.value.destination is Destination.NewSeries }
        mode("上新日历").assertIsFocused()
        mode("新剧推荐").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(GenderFilter.FEMALE, (fixture.model.state.value.destination as Destination.NewSeries).query.gender)
            assertEquals(newReads, fixture.catalog.newQueries.size)
            assertNull(fixture.model.pendingModeFocus.value)
        }
        action("推荐").assertIsNotFocused()
    }

    @Test fun leavingForTheSidebarCancelsAnUnconsumedTransferAndItsLateLoad() = check(Destination.Ranks()) { fixture ->
        pauseDuringModeEntry(fixture, Destination.Radar)
        compose.runOnIdle {
            fixture.navigation.selectSidebar(Destination.Home())
            focus.request("rail:home")
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.runOnIdle { assertNull(fixture.model.pendingModeFocus.value) }
        fixture.catalog.radar.complete(radarSnapshot())
        compose.waitUntil { fixture.model.state.value.radar != null }
        action("推荐").assertIsFocused()

        // A later sidebar entry restores content but never creates a new mode-focus intent.
        compose.runOnIdle {
            fixture.navigation.selectSidebar(Destination.Ranks())
            focus.request("rail:rank")
        }
        compose.waitForIdle()
        action("排行榜").assertIsFocused()
        mode("红果榜").assertIsNotFocused()
    }

    @Test fun anAccountChangeCancelsThePendingModeTransfer() = check(Destination.Ranks()) { fixture ->
        pauseDuringModeEntry(fixture, Destination.Radar)
        compose.runOnIdle {
            fixture.accounts.value = AccountState(RequestContext("other-owner", 2))
            focus.request("rail:home")
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.runOnIdle { assertNull(fixture.model.pendingModeFocus.value) }
        fixture.catalog.radar.complete(radarSnapshot())
        compose.waitUntil { fixture.model.state.value.radar != null }
        action("推荐").assertIsFocused()
        mode("榜单雷达").assertIsNotFocused()
    }

    @Test fun aSidebarReplacementBeforeTargetCompositionDoesNotRetainAnIntent() = check(Destination.Ranks()) { fixture ->
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            fixture.model.selectMode(Destination.Radar)
            fixture.navigation.selectSidebar(Destination.Home())
            focus.request("rail:home")
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.runOnIdle {
            assertNull(fixture.model.pendingModeFocus.value)
            assertEquals(0, fixture.catalog.radarReads)
        }
        action("推荐").assertIsFocused()
        compose.runOnIdle {
            fixture.navigation.selectSidebar(Destination.Ranks())
            focus.request("rail:rank")
        }
        compose.waitForIdle()
        action("排行榜").assertIsFocused()
        mode("红果榜").assertIsNotFocused()
    }

    @Test fun backBeforeTheTransferRestoresTheOriginAndCancelsTheAbandonedMode() = check(Destination.Ranks()) { fixture ->
        pauseDuringModeEntry(fixture, Destination.Radar)
        compose.runOnIdle { fixture.navigation.back() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(fixture.model.state.value.destination is Destination.Ranks)
            assertNull(fixture.model.pendingModeFocus.value)
        }
        mode("榜单雷达").assertIsFocused()
    }

    @Test fun consecutiveModeRequestsOnlyFocusTheLatestDestination() = check(Destination.Ranks()) { fixture ->
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            fixture.model.selectMode(Destination.Radar)
            fixture.model.selectMode(Destination.Ranks())
        }
        compose.mainClock.autoAdvance = true
        compose.waitUntil { fixture.model.pendingModeFocus.value == null }
        mode("红果榜").assertIsFocused()
        compose.runOnIdle {
            assertTrue(fixture.navigation.state.value.destination is Destination.Ranks)
            assertEquals(0, fixture.catalog.radarReads)
        }
    }

    private fun pauseDuringModeEntry(fixture: Fixture, destination: Destination) {
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { fixture.model.selectMode(destination) }
        // The destination replacement and enter() run, but the heading's frame barrier cannot finish.
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertNotNull(fixture.model.pendingModeFocus.value) }
    }

    private fun mode(text: String) = compose.onNode(hasText(text, substring = false) and isFocusable() and hasAnyAncestor(hasTestTag("discover-heading")))
    private fun action(text: String) = compose.onNode(hasText(text, substring = false) and isFocusable())
    private fun confirmMode(text: String, key: String) {
        compose.runOnIdle { focus.request(key) }
        mode(text).assertIsDisplayed().assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
    }

    private fun check(initial: Destination, assertions: (Fixture) -> Unit) {
        val fixture = Fixture(initial)
        try {
            compose.setContent { Host(fixture) }
            compose.waitUntil { fixture.model.state.value.results.hasLoaded && !fixture.model.state.value.results.loading }
            assertions(fixture)
        } finally {
            compose.mainClock.autoAdvance = true
            compose.runOnIdle { fixture.store.clear() }
        }
    }

    @Composable private fun Host(fixture: Fixture) {
        val nav by fixture.navigation.state.collectAsState()
        HongguoTheme(referenceViewportWidth = 960) {
            focus = rememberTvFocusRegistry()
            val holder = rememberSaveableStateHolder()
            CompositionLocalProvider(LocalTvFocusRegistry provides focus) {
                LaunchedEffect(Unit) { focus.request("rail:home") }
                // Same one-shot global restoration used by AppRoot: stale mode controls must not consume it.
                LaunchedEffect(nav.restoreFocus) {
                    nav.restoreFocus?.let {
                        focus.request(requireNotNull(it.actionKey))
                        fixture.navigation.focusRestored()
                    }
                }
                Row(Modifier.width(tvDp(960)).height(tvDp(468))) {
                    Column(Modifier.width(tvDp(180))) {
                        TvButton("推荐", { fixture.navigation.selectSidebar(Destination.Home()) }, focusKey = "rail:home")
                        TvButton("排行榜", { fixture.navigation.selectSidebar(Destination.Ranks()) }, focusKey = "rail:rank")
                        TvButton("新剧", { fixture.navigation.selectSidebar(Destination.NewSeries()) }, focusKey = "rail:new")
                    }
                    holder.SaveableStateProvider(discoveryPageKey(nav.destination)) {
                        Box(Modifier.width(tvDp(760)).fillMaxHeight()) {
                            if (nav.destination !is Destination.Home) DiscoveryRoute(fixture.model, nav.destination)
                        }
                    }
                }
            }
        }
    }

    private class Fixture(initial: Destination) {
        val store = ViewModelStore()
        val accounts = MutableStateFlow(AccountState(RequestContext("mode-owner", 1)))
        val navigation = Navigation(initial)
        val catalog = Catalog()
        val model = DiscoveryViewModel(catalog,
            stub<LibraryRepository> { error(it) },
            stub<AccountRepository> { if (it == "getState") accounts else error(it) }, navigation,
        ).also { store.put("discovery", it) }
    }

    /** Uses a changing destination and origin stack, rather than a fixed route test parameter. */
    private data class NavigationState(val stack: List<Pair<Destination, NavigationOrigin?>>, val restoreFocus: FocusKey? = null) {
        val destination: Destination get() = stack.last().first
    }
    private class Navigation(initial: Destination) : Navigator {
        val state = MutableStateFlow(NavigationState(listOf(initial to null)))
        override fun open(destination: Destination, origin: NavigationOrigin?) {
            val current = state.value
            state.value = current.copy(stack = current.stack + (destination to origin))
        }
        fun selectSidebar(destination: Destination) { state.value = NavigationState(listOf(destination to null)) }
        override fun back() {
            val current = state.value
            state.value = current.copy(stack = current.stack.dropLast(1), restoreFocus = current.stack.last().second?.focus)
        }
        fun focusRestored() { state.value = state.value.copy(restoreFocus = null) }
        override fun restoreFocus(key: FocusKey) { state.value = state.value.copy(restoreFocus = key) }
        override fun play(intent: PlayIntent) = error("Unused")
        override fun openInstallPermission() = error("Unused")
        override fun chooseApkSaveDestination(suggestedName: String) = error("Unused")
    }

    private class Catalog : CatalogRepository {
        val radar = CompletableDeferred<RadarSnapshot>()
        val calendar = CompletableDeferred<CatalogPage>()
        val newQueries = mutableListOf<NewSeriesQuery>()
        var radarReads = 0
        override suspend fun ranks(context: RequestContext, query: RankQuery, cursor: PageCursor?) = page()
        override suspend fun newSeries(context: RequestContext, query: NewSeriesQuery, cursor: PageCursor?): CatalogPage { newQueries += query; return page() }
        override suspend fun calendar(context: RequestContext, query: CalendarQuery, cursor: PageCursor?) = calendar.await()
        override suspend fun radar(context: RequestContext, forceRefresh: Boolean): RadarSnapshot { radarReads++; return radar.await() }
        override suspend fun categories(context: RequestContext, query: CategoryQuery, cursor: PageCursor?): CatalogPage = error("Unused")
        override suspend fun recommendations(context: RequestContext, channel: RecommendationChannel, cursor: PageCursor?): CatalogPage = error("Unused")
        override suspend fun search(context: RequestContext, query: String, cursor: PageCursor?): CatalogPage = error("Unused")
        override suspend fun suggestions(context: RequestContext, query: String): List<SearchSuggestion> = error("Unused")
        override suspend fun searchDiscovery(context: RequestContext): SearchDiscovery = error("Unused")
    }

    private companion object {
        fun page() = CatalogPage(Page((1..40).map { Drama("$it", "Drama $it", episodeCount = 80) }),
            calendar = CalendarSchema(listOf("20261207", "20261208"), "20261207", "20261207"))
        fun radarSnapshot() = RadarSnapshot(ranks = mapOf(RadarRankKind.HOT to RadarRankBucket("2026-12-07", "2026-12-06",
            (1..30).map { RadarRankItem("radar-$it", it, "Radar $it") })))
        inline fun <reified T> stub(noinline invoke: (String) -> Any?): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> invoke(method.name) } as T
    }
}
