package rocks.aston.hongguotv.feature.discover

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*

@OptIn(ExperimentalTestApi::class)
class CatalogPagingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun searchLastRowDownContinuesInTheSameColumnWithoutAnotherAction() {
        val fixture = Fixture()
        try {
            compose.setContent { fixture.Content(search = true) }
            compose.waitUntil { fixture.search.state.value.results.items.size == 20 }
            compose.onNodeWithText("搜索", substring = false).assertDoesNotExist()
            compose.onNodeWithTag("page").performScrollToNode(hasText("Drama 17"))
            compose.runOnIdle { fixture.registry.request("search-result:17") }
            compose.onNode(hasText("Drama 17") and isFocusable()).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.runOnIdle { fixture.next.complete(Unit) }
            compose.waitUntil { fixture.search.state.value.results.items.size == 30 }
            compose.onNode(hasText("Drama 22") and isFocusable()).assertIsFocused()
            compose.onNodeWithText("加载更多").assertDoesNotExist()
            compose.runOnIdle { assertEquals(listOf(null, fixture.cursor), fixture.cursors) }
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    @Test fun newSeriesLastRowDownContinuesInTheSameColumnWithoutMoreButton() {
        val fixture = Fixture()
        try {
            compose.setContent { fixture.Content(search = false) }
            compose.waitUntil { fixture.discovery.state.value.results.items.size == 20 }
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(16)
            compose.runOnIdle { fixture.registry.request("new-result:17") }
            compose.onNode(hasText("Drama 17") and isFocusable()).assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
            compose.runOnIdle { fixture.next.complete(Unit) }
            compose.waitUntil { fixture.discovery.state.value.results.items.size == 30 }
            compose.onNode(hasText("Drama 22") and isFocusable()).assertIsFocused()
            compose.onNodeWithText("加载更多").assertDoesNotExist()
            compose.runOnIdle { assertEquals(listOf(null, fixture.cursor), fixture.cursors) }
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    @Test fun calendarEmptyAdvancingPagesContinueWithoutAVisibleMoreTarget() {
        val fixture = Fixture(emptyPages = true)
        try {
            compose.setContent { fixture.Content(search = false, calendar = true) }
            compose.waitUntil { fixture.discovery.state.value.results.items.isNotEmpty() }
            compose.onNodeWithText("Drama 30").assertIsDisplayed()
            compose.onNodeWithText("加载更多").assertDoesNotExist()
            compose.runOnIdle { assertEquals(listOf(null, fixture.cursor, fixture.secondCursor), fixture.cursors) }
        } finally { compose.runOnIdle { fixture.store.clear() } }
    }

    private inner class Fixture(private val emptyPages: Boolean = false) {
        val store = ViewModelStore()
        val cursor = PageCursor.SearchApp("browse", 20, "session", "passback")
        val secondCursor = PageCursor.SearchApp("browse", 40, "session", "passback2")
        val cursors = mutableListOf<PageCursor?>()
        val next = CompletableDeferred<Unit>()
        lateinit var registry: TvFocusRegistry
        private val account = MutableStateFlow(AccountState(RequestContext("owner", 1)))
        private suspend fun read(continuation: PageCursor?): CatalogPage {
            cursors += continuation
            return if (emptyPages) when (continuation) {
                null -> CatalogPage(Page(emptyList(), cursor))
                cursor -> CatalogPage(Page(emptyList(), secondCursor))
                secondCursor -> CatalogPage(Page(listOf(Drama("30", "Drama 30"))))
                else -> error("Unexpected cursor")
            } else if (continuation == null) CatalogPage(Page((1..20).map { Drama("$it", "Drama $it") }, cursor))
            else {
                next.await()
                CatalogPage(Page((21..30).map { Drama("$it", "Drama $it") }))
            }
        }
        private val catalog = object : CatalogRepository {
            override suspend fun categories(context: RequestContext, query: CategoryQuery, cursor: PageCursor?) = read(cursor)
            override suspend fun newSeries(context: RequestContext, query: NewSeriesQuery, cursor: PageCursor?) = read(cursor)
            override suspend fun calendar(context: RequestContext, query: CalendarQuery, cursor: PageCursor?) = read(cursor)
            override suspend fun searchDiscovery(context: RequestContext) = SearchDiscovery(emptyList(), emptyList())
            override suspend fun recommendations(context: RequestContext, channel: RecommendationChannel, cursor: PageCursor?): CatalogPage = error("Unused")
            override suspend fun ranks(context: RequestContext, query: RankQuery, cursor: PageCursor?): CatalogPage = error("Unused")
            override suspend fun radar(context: RequestContext, forceRefresh: Boolean): RadarSnapshot = error("Unused")
            override suspend fun search(context: RequestContext, query: String, cursor: PageCursor?): CatalogPage = error("Unused")
            override suspend fun suggestions(context: RequestContext, query: String): List<SearchSuggestion> = error("Unused")
        }
        private val accounts = stub<AccountRepository> { name -> if (name == "getState") account else error(name) }
        val search = SearchViewModel(
            catalog,
            stub<SettingsRepository> { name -> if (name == "getSearchHistory") MutableStateFlow(emptyList<String>()) else error(name) },
            accounts,
            stub<PhoneInputRepository> { name -> when (name) { "getState" -> MutableStateFlow(PhoneInputState()); "getSubmissions" -> emptyFlow<PhoneInputSubmission>(); else -> error(name) } },
            stub<Navigator> { name -> error(name) },
        ).also { store.put("search", it) }
        val discovery = DiscoveryViewModel(catalog, stub<LibraryRepository> { name -> error(name) }, accounts, stub<Navigator> { name -> error(name) }).also { store.put("discovery", it) }

        @Composable fun Content(search: Boolean, calendar: Boolean = false) {
            HongguoTheme(referenceViewportWidth = 960) {
                registry = rememberTvFocusRegistry()
                CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                    if (search) SearchRoute(this@Fixture.search, Modifier.testTag("page"), active = false)
                    else DiscoveryRoute(discovery, if (calendar) Destination.Calendar() else Destination.NewSeries(), Modifier.testTag("page"))
                }
            }
        }
    }

    private inline fun <reified T> stub(noinline invoke: (String) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> invoke(method.name) } as T
}
