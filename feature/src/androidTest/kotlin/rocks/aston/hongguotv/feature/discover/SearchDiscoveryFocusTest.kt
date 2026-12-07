package rocks.aston.hongguotv.feature.discover

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import java.lang.reflect.Proxy

/** Verify remote geometry and exact activation, not only the number of rendered items. */
@OptIn(ExperimentalTestApi::class)
class SearchDiscoveryFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun hotBoardWrapsIntoTwoColumnsAndRetainsScoreAndRemoteOrigin() {
        lateinit var registry: TvFocusRegistry
        val activated = mutableListOf<Pair<String, String>>()
        val board = SearchHotBoard("short", (1..6).map { SearchHotItem(Drama("series-$it", "Drama $it"), position = it, score = "score-$it") })
        compose.setContent {
            HongguoTheme(referenceViewportWidth = 960) {
                registry = rememberTvFocusRegistry()
                CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                    Box(Modifier.width(tvDp(700))) { SearchHotItems(board) { item, origin -> activated += item.drama.seriesId to origin } }
                }
            }
        }
        val first = compose.onNode(hasText("Drama 1") and isFocusable())
        val second = compose.onNode(hasText("Drama 2") and isFocusable())
        val third = compose.onNode(hasText("Drama 3") and isFocusable())
        val firstBounds = first.fetchSemanticsNode().boundsInRoot
        val secondBounds = second.fetchSemanticsNode().boundsInRoot
        val thirdBounds = third.fetchSemanticsNode().boundsInRoot
        assertEquals(firstBounds.top, secondBounds.top, 1f)
        assertTrue(secondBounds.left > firstBounds.left)
        assertTrue(thirdBounds.top > firstBounds.bottom)
        (1..6).forEach { compose.onNodeWithText("score-$it", useUnmergedTree = true).assertExists() }
        compose.runOnIdle { registry.request("search-hot:short:series-1") }
        first.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        second.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        val fourth = compose.onNode(hasText("Drama 4") and isFocusable())
        fourth.assertIsFocused().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.runOnIdle { assertEquals(listOf("series-4" to "search-hot:short:series-4"), activated) }
    }

    @Test fun fullSearchPageKeepsLegacyHistoryAndEveryAcceptedHotRowReachable() {
        val store = ViewModelStore()
        val history = listOf("History one", "History two")
        // More than the wire adapter's six-item cap makes an accidental UI
        // take()/height cap observable independently of live response filtering.
        val board = SearchHotBoard("short", (1..10).map { SearchHotItem(Drama("series-$it", "Drama $it"), position = it, score = "score-$it") })
        val vm = SearchViewModel(
            stub<CatalogRepository> { name -> when (name) {
                "categories" -> CatalogPage(Page(listOf(Drama("category-result", "Category result"))))
                "searchDiscovery" -> SearchDiscovery(listOf(SearchHotItem(Drama("query:guess", "Guess"), query = "Guess")), listOf(board))
                else -> error("Unexpected catalog operation $name")
            } },
            stub<SettingsRepository> { name -> if (name == "getSearchHistory") MutableStateFlow(history) else error(name) },
            stub<AccountRepository> { name -> if (name == "getState") MutableStateFlow(AccountState(RequestContext("owner", 1))) else error(name) },
            stub<PhoneInputRepository> { name -> when (name) {
                "getState" -> MutableStateFlow(PhoneInputState())
                "getSubmissions" -> emptyFlow<PhoneInputSubmission>()
                else -> error(name)
            } },
            stub<Navigator> { name -> error("Unexpected navigation $name") },
        ).also { store.put("search", it) }
        try {
            compose.setContent {
                HongguoTheme(referenceViewportWidth = 960) {
                    val registry = rememberTvFocusRegistry()
                    CompositionLocalProvider(LocalTvFocusRegistry provides registry) { SearchRoute(vm, Modifier.testTag("search-page"), active = false) }
                }
            }
            compose.waitUntil { vm.state.value.discovery != null && vm.state.value.results.hasLoaded }
            history.forEach { compose.onNode(hasText(it) and isFocusable()).assertExists() }
            (1..10).forEach { index ->
                compose.onNode(hasText("Drama $index") and isFocusable()).performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("score-$index", useUnmergedTree = true).assertIsDisplayed()
            }
            compose.onNodeWithTag("search-page").performScrollToNode(hasText("Category result"))
            compose.onNode(hasText("Category result") and isFocusable()).assertIsDisplayed()
            compose.runOnIdle { assertEquals(10, vm.state.value.discovery!!.boards.single().items.size) }
        } finally { compose.runOnIdle { store.clear() } }
    }

    private inline fun <reified T> stub(noinline invoke: (String) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> invoke(method.name) } as T
}
