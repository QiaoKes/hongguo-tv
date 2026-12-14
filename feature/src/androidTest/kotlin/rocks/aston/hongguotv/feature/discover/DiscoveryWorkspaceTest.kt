package rocks.aston.hongguotv.feature.discover

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*

/** The original TV workspace scrolls headings, date controls and results together. */
@OptIn(ExperimentalTestApi::class)
class DiscoveryWorkspaceTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var registry: TvFocusRegistry

    @Test fun rapidNewSeriesReversalsKeepColumn() = checkWorkspace(Destination.NewSeries()) {
        for (id in listOf(1, 3)) {
            compose.runOnIdle { registry.request("new-result:$id") }
            compose.onNodeWithText("Drama $id").assertIsFocused()
            compose.onRoot().performKeyInput {
                repeat(3) { pressKey(Key.DirectionDown) }
                repeat(3) { pressKey(Key.DirectionUp) }
            }
            compose.onNodeWithText("Drama $id").assertIsFocused().assertIsDisplayed()
            compose.onRoot().performKeyInput { repeat(3) { pressKey(Key.DirectionDown) } }
            compose.onNodeWithText("Drama ${id + 15}").assertIsFocused().assertIsDisplayed()
            compose.onRoot().performKeyInput { repeat(3) { pressKey(Key.DirectionUp) } }
            compose.onNodeWithText("Drama $id").assertIsFocused().assertIsDisplayed()
        }
    }

    @Test fun newSeriesHeadingScrollsWithPostersAndCanBeReachedAgain() = checkWorkspace(Destination.NewSeries()) {
        compose.onNodeWithTag("discover-workspace").performScrollToNode(hasText("Drama 25"))
        compose.onNodeWithText("Drama 25").assertIsDisplayed()
        compose.onNodeWithTag("discover-heading").assertIsNotDisplayed()
        compose.onNodeWithTag("discover-workspace").performScrollToIndex(0)
        compose.onNodeWithTag("discover-heading").assertIsDisplayed()
    }

    @Test fun calendarDatesAndHeadingUseTheSameScrollAsPublications() = checkWorkspace(Destination.Calendar()) {
        compose.onNodeWithTag("calendar-dates").assertIsDisplayed()
        compose.onNodeWithTag("discover-workspace").performScrollToNode(hasText("Drama 12"))
        compose.onNodeWithText("Drama 12").assertIsDisplayed()
        compose.onNodeWithTag("discover-heading").assertIsNotDisplayed()
        compose.onNodeWithTag("calendar-dates").assertIsNotDisplayed()
        compose.onNodeWithTag("discover-workspace").performScrollToIndex(0)
        compose.onNodeWithTag("calendar-dates").assertIsDisplayed()
    }

    @Test fun rankSubnavAndHeadingScrollWithTheRankedRows() = checkWorkspace(Destination.Ranks()) {
        compose.onNode(hasText("Subrank 1", substring = false) and isFocusable()).assertIsDisplayed()
        compose.onNodeWithTag("discover-workspace").performScrollToNode(hasText("Drama 12"))
        compose.onNodeWithText("Drama 12").assertIsDisplayed()
        compose.onNodeWithTag("discover-heading").assertIsNotDisplayed()
        compose.onNode(hasText("Subrank 1", substring = false) and isFocusable()).assertIsNotDisplayed()
        compose.onNodeWithTag("discover-workspace").performScrollToIndex(0)
        compose.onNode(hasText("Subrank 1", substring = false) and isFocusable()).assertIsDisplayed()
    }

    @Test fun directRankPanelAppliesWithoutAModalAndPreservesItsBackground() = checkWorkspace(Destination.Ranks(RankQuery("test-rank", "sub-1", backgroundSelections = mapOf("theme" to "b")))) { model ->
        compose.onNodeWithText("Period one", substring = false).assertIsDisplayed()
        confirm("Period two", "rank-panel:false:period:two")
        compose.waitUntil { (model.state.value.destination as? Destination.Ranks)?.query?.panelSelections == mapOf("period" to "two") }
        compose.onNode(hasText("Period two", substring = false) and isFocusable()).assertIsFocused()
        compose.runOnIdle {
            assertFalse(model.state.value.rankFilterOpen)
            assertEquals(mapOf("theme" to "b"), (model.state.value.destination as Destination.Ranks).query.backgroundSelections)
        }
    }

    @Test fun hotRankStartsCollapsedAndExpandsTheOriginalInlineOptions() = checkWorkspace(Destination.Ranks(RankQuery("test-rank", "hot_play"))) { model ->
        compose.onNodeWithText("Period one", substring = false).assertDoesNotExist()
        compose.onNodeWithText("展开筛选", substring = false).assertIsDisplayed()
        confirm("展开筛选", "rank-filter:toggle")
        compose.onNode(hasText("Period one", substring = false) and isFocusable()).assertIsDisplayed().assertIsFocused()
        confirm("Theme two", "rank-panel:true:theme:b")
        compose.waitUntil { (model.state.value.destination as? Destination.Ranks)?.query?.backgroundSelections == mapOf("theme" to "b") }
        compose.onNode(hasText("Theme two", substring = false) and isFocusable()).assertIsFocused()
        compose.runOnIdle {
            assertFalse(model.state.value.rankFilterOpen)
            assertTrue((model.state.value.destination as Destination.Ranks).query.panelSelections.isEmpty())
        }
    }

    @Test fun growthOnlyComposesVisibleRowsAndCanReachLastRank() = checkWorkspace(Destination.Radar) {
        confirm("飙升榜", "radar-view:growth")
        compose.onNodeWithText("Growth 833").assertExists()
        compose.onNodeWithText("Growth 1").assertDoesNotExist()
        compose.onNodeWithTag("discover-workspace").performScrollToIndex(834)
        compose.onNodeWithText("Growth 1").assertIsDisplayed()
    }

    private fun confirm(text: String, key: String) {
        compose.runOnIdle { registry.request(key) }
        compose.onNode(hasText(text, substring = false) and isFocusable()).assertIsDisplayed().assertIsFocused()
            .performKeyInput { pressKey(Key.DirectionCenter) }
    }

    private fun checkWorkspace(destination: Destination, assertions: (DiscoveryViewModel) -> Unit) {
        val store = ViewModelStore()
        val catalog = object : CatalogRepository {
            private val panels = listOf(FilterRow("period", "Period", listOf(FilterOption("one", "Period one", true), FilterOption("two", "Period two"))))
            private val backgrounds = listOf(FilterRow("theme", "Theme", listOf(FilterOption("a", "Theme one", true), FilterOption("b", "Theme two"))))
            private fun page() = CatalogPage(
                Page((1..40).map { Drama("$it", "Drama $it", episodeCount = 80) }),
                ranks = listOf(RankOption("test-rank", "Rank kind", children = (1..6).map { RankOption("sub-$it", "Subrank $it", panels = panels, backgrounds = backgrounds) } + RankOption("hot_play", "Hot rank", panels = panels, backgrounds = backgrounds))),
                calendar = CalendarSchema(listOf("20261207", "20261208"), "20261207", "20261207"),
            )
            override suspend fun newSeries(context: RequestContext, query: NewSeriesQuery, cursor: PageCursor?) = page()
            override suspend fun calendar(context: RequestContext, query: CalendarQuery, cursor: PageCursor?) = page()
            override suspend fun ranks(context: RequestContext, query: RankQuery, cursor: PageCursor?) = page()
            override suspend fun categories(context: RequestContext, query: CategoryQuery, cursor: PageCursor?): CatalogPage = error("Unused")
            override suspend fun recommendations(context: RequestContext, channel: RecommendationChannel, cursor: PageCursor?): CatalogPage = error("Unused")
            override suspend fun search(context: RequestContext, query: String, cursor: PageCursor?): CatalogPage = error("Unused")
            override suspend fun suggestions(context: RequestContext, query: String): List<SearchSuggestion> = error("Unused")
            override suspend fun searchDiscovery(context: RequestContext): SearchDiscovery = error("Unused")
            override suspend fun radar(context: RequestContext, forceRefresh: Boolean) =
                RadarSnapshot(growth = RadarGrowth("2026-12-14", null, 1, (1..833).map {
                    RadarGrowthItem("$it", "Growth $it", ContentKind.REAL, 1, 1, 1, it.toLong(), 0, 0, 0.0, 1)
                }))
        }
        val account = MutableStateFlow(AccountState(RequestContext("workspace-test", 1)))
        val model = DiscoveryViewModel(catalog,
            stub<LibraryRepository> { error(it) },
            stub<AccountRepository> { if (it == "getState") account else error(it) },
            stub<Navigator> { error(it) },
        ).also { store.put("discovery", it) }
        try {
            compose.setContent { Workspace(model, destination) }
            compose.waitUntil { (model.state.value.radar != null || model.state.value.results.items.size == 40) && !model.state.value.results.loading }
            compose.onNodeWithTag("discover-heading").assertIsDisplayed()
            compose.onAllNodes(hasScrollToIndexAction()).assertCountEquals(1)
            assertions(model)
            compose.onNodeWithText("加载更多").assertDoesNotExist()
        } finally { compose.runOnIdle { store.clear() } }
    }

    @Composable private fun Workspace(model: DiscoveryViewModel, destination: Destination) {
        HongguoTheme(referenceViewportWidth = 960) {
            registry = rememberTvFocusRegistry()
            CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                Box(Modifier.width(tvDp(760)).height(tvDp(468))) { DiscoveryRoute(model, destination) }
            }
        }
    }

    private inline fun <reified T> stub(noinline invoke: (String) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> invoke(method.name) } as T
}
