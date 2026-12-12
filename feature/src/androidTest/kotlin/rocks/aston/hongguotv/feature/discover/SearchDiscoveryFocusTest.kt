package rocks.aston.hongguotv.feature.discover

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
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
import org.junit.Assert.assertFalse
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

    @Test fun suggestionsFloatBelowTheEditorWithoutDisplacingHistoryAndReturnUpToInput() {
        val fixture = EditorFixture(listOf(SearchSuggestion("suggestion", "Suggested title", SuggestionKind.KEYWORD, description = "Actual description")))
        try {
            compose.setContent { fixture.Content() }
            compose.waitUntil { fixture.vm.state.value.results.hasLoaded }
            val history = compose.onNode(hasText("History anchor") and isFocusable())
            val originalTop = history.fetchSemanticsNode().boundsInRoot.top
            compose.runOnIdle { fixture.vm.edit("Suggested") }
            compose.waitUntil { fixture.vm.state.value.suggestions.isNotEmpty() }
            assertEquals(originalTop, history.fetchSemanticsNode().boundsInRoot.top, 1f)
            compose.onNodeWithText("Actual description", useUnmergedTree = true).assertExists()
            compose.runOnIdle { fixture.registry.request("search:input") }
            val input = editor()
            input.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.onNode(hasText("Suggested title") and isFocusable()).assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
            input.assertIsFocused()
            compose.onNode(hasText("Suggested title") and isFocusable()).assertExists()
            compose.runOnIdle { fixture.backDispatcher.onBackPressed() }
            compose.onNode(hasText("Suggested title") and isFocusable()).assertDoesNotExist()
            compose.runOnIdle { assertEquals("Visible popup consumes one Back before leaving the page", 0, fixture.backReturns) }
            assertEditorToScanAndBack(fixture)
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    @Test fun emptyEditorMovesDownToScanAndUpToTheCurrentSidebar() = checkEditorBoundary("")

    @Test fun keywordWithoutSuggestionsMovesDownToScanAndKeepsHorizontalEditing() = checkEditorBoundary("No suggestion")

    @Test fun failedSuggestionsCloseTheirInvisiblePopupWithoutConsumingBack() = checkEditorBoundary("Failed suggestion", failure = true)

    private fun checkEditorBoundary(query: String, failure: Boolean = false) {
        val fixture = EditorFixture(emptyList(), failure)
        try {
            compose.setContent { fixture.Content() }
            compose.waitUntil { fixture.vm.state.value.results.hasLoaded }
            if (query.isNotEmpty()) {
                compose.runOnIdle { fixture.vm.edit(query) }
                compose.waitUntil { fixture.suggestionRequests > 0 }
                compose.runOnIdle {
                    assertTrue(fixture.vm.state.value.suggestions.isEmpty())
                    assertFalse(fixture.vm.state.value.suggestionsVisible)
                }
            }
            compose.runOnIdle { fixture.registry.request("search:input") }
            editor().assertIsFocused().performKeyInput { pressKey(Key.DirectionLeft); pressKey(Key.DirectionRight) }
            editor().assertIsFocused()
            assertEditorToScanAndBack(fixture)
            compose.runOnIdle { assertEquals(query, fixture.vm.state.value.query) }
            compose.runOnIdle { fixture.registry.request("search:input") }
            editor().assertIsFocused()
            compose.runOnIdle { fixture.backDispatcher.onBackPressed() }
            compose.onNode(hasText("Current sidebar") and isFocusable()).assertIsFocused()
            compose.runOnIdle { assertEquals("An invisible popup must not consume an extra Back", 1, fixture.backReturns) }
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    private fun assertEditorToScanAndBack(fixture: EditorFixture) {
        editor().assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNode(hasText("扫码输入") and isFocusable()).assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        editor().assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNode(hasText("Current sidebar") and isFocusable()).assertIsFocused()
        compose.runOnIdle { assertEquals(1, fixture.sidebarReturns) }
    }

    private fun editor() = compose.onNode(hasContentDescription("输入剧名或关键词") and isFocusable())

    private inner class EditorFixture(suggestions: List<SearchSuggestion>, failure: Boolean = false) {
        val store = ViewModelStore()
        lateinit var registry: TvFocusRegistry
        lateinit var backDispatcher: OnBackPressedDispatcher
        var suggestionRequests = 0
        var sidebarReturns = 0
        var backReturns = 0
        val vm = SearchViewModel(
            stub<CatalogRepository> { name -> when (name) {
                "categories" -> CatalogPage(Page(emptyList()))
                "searchDiscovery" -> SearchDiscovery(emptyList(), emptyList())
                "suggestions" -> {
                    suggestionRequests++
                    if (failure) throw AppException(AppFailure(FailureKind.NETWORK, "offline"))
                    suggestions
                }
                else -> error(name)
            } },
            stub<SettingsRepository> { name -> if (name == "getSearchHistory") MutableStateFlow(listOf("History anchor")) else error(name) },
            stub<AccountRepository> { name -> if (name == "getState") MutableStateFlow(AccountState(RequestContext("owner", 1))) else error(name) },
            stub<PhoneInputRepository> { name -> when (name) { "getState" -> MutableStateFlow(PhoneInputState()); "getSubmissions" -> emptyFlow<PhoneInputSubmission>(); else -> error(name) } },
            stub<Navigator> { name -> error(name) },
        ).also { store.put("search", it) }

        @Composable fun Content() {
            HongguoTheme(referenceViewportWidth = 960) {
                registry = rememberTvFocusRegistry()
                backDispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                    BackHandler {
                        backReturns++
                        registry.request("test-sidebar:search")
                    }
                    Row(Modifier.fillMaxSize()) {
                        TvButton("Current sidebar", {}, Modifier.width(tvDp(150)), focusKey = "test-sidebar:search")
                        SearchRoute(vm, Modifier.weight(1f), onSidebarFocus = {
                            sidebarReturns++
                            registry.request("test-sidebar:search")
                        }, active = false)
                    }
                }
            }
        }
    }

    private inline fun <reified T> stub(noinline invoke: (String) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> invoke(method.name) } as T
}
