package rocks.aston.hongguotv.feature.home

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val store = ViewModelStore()
    private val accounts = Accounts()
    private val settings = Settings()
    private val catalog = Catalog()
    private var key = 0

    @Before fun mainDispatcher() { Dispatchers.setMain(StandardTestDispatcher()) }
    @After fun clear() { store.clear(); Dispatchers.resetMain() }
    private fun viewModel() = HomeViewModel(catalog, accounts, settings).also { store.put("vm${key++}", it) }
    private fun drama(id: String) = Drama(id, "Drama $id")
    private fun page(vararg ids: String, cursor: PageCursor? = null) = CatalogPage(Page(ids.map(::drama), cursor))
    private fun cursor(offset: Long) = PageCursor.Recommendation("feed", offset, "session", "cell", "plan")

    @Test fun automaticStartAvoidsLastSeriesButSingleItemStillPlays() = runTest {
        settings.preferences.value = AppPreferences(lastAutomaticRecommendationSeriesId = "a")
        catalog.read = { _, _, _ -> page("a", "b", "c") }
        val vm = viewModel()
        runCurrent()
        assertEquals("b", vm.state.value.current?.seriesId)
        assertTrue(vm.state.value.selection!!.automatic)
        assertNull(settings.lastRemembered)
        vm.onPlaybackStarted(vm.state.value.selection!!.revision)
        runCurrent()
        assertEquals("b", settings.lastRemembered)
        assertEquals(0, HomeViewModel.chooseStart(listOf(drama("a")), "a"))
        assertEquals(-1, HomeViewModel.chooseStart(emptyList(), "a"))
    }

    @Test fun followingGuestHasExplicitLoginStateAndNoRequest() = runTest {
        val vm = viewModel()
        runCurrent()
        val calls = catalog.calls
        vm.selectChannel(RecommendationChannel.FOLLOWING)
        runCurrent()
        assertTrue(vm.state.value.loginRequired)
        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.selection)
        assertEquals(calls, catalog.calls)
    }

    @Test fun accountSwitchRejectsNonCooperativeOldCompletion() = runTest {
        val oldResponse = CompletableDeferred<CatalogPage>()
        catalog.read = { context, _, _ ->
            if (context.isGuest) withContext(NonCancellable) { oldResponse.await() } else page("new-owner")
        }
        val vm = viewModel()
        runCurrent()
        accounts.state.value = AccountState(RequestContext("owner", 2))
        runCurrent()
        assertEquals("new-owner", vm.state.value.current?.seriesId)
        oldResponse.complete(page("old-owner"))
        advanceUntilIdle()
        assertEquals("new-owner", vm.state.value.current?.seriesId)
        assertEquals("owner", vm.state.value.context.ownerId)
    }

    @Test fun downAtTailDuringPrefetchAdvancesWhenPageArrives() = runTest {
        val next = CompletableDeferred<CatalogPage>()
        catalog.read = { _, _, token -> if (token == null) page("a", "b", cursor = cursor(2)) else next.await() }
        val vm = viewModel()
        runCurrent()
        assertTrue(vm.state.value.loadingMore)
        vm.switch(1)
        vm.switch(1)
        next.complete(page("b", "c", "d"))
        advanceUntilIdle()
        assertEquals(listOf("a", "b", "c", "d"), vm.state.value.items.map { it.seriesId })
        assertEquals("c", vm.state.value.current?.seriesId)
        assertFalse(vm.state.value.selection!!.automatic)
    }

    @Test fun reversingAtFirstItemCancelsPendingJumpButRetainsPage() = runTest {
        val next = CompletableDeferred<CatalogPage>()
        catalog.read = { _, _, token -> if (token == null) page("a", cursor = cursor(1)) else next.await() }
        val vm = viewModel()
        runCurrent()
        vm.switch(1)
        vm.switch(-1)
        next.complete(page("b"))
        advanceUntilIdle()
        assertEquals("a", vm.state.value.current?.seriesId)
        assertEquals("ui.firstRecommendation", vm.state.value.noticeKey)
        vm.switch(1)
        assertEquals("b", vm.state.value.current?.seriesId)
        assertEquals(2, catalog.calls)
    }

    @Test fun failedBackgroundPageIsSilentUntilAnExplicitAdvanceFails() = runTest {
        catalog.read = { _, _, token -> if (token == null) page("a", "b", cursor = cursor(2)) else error("offline") }
        val vm = viewModel()
        advanceUntilIdle()
        vm.switch(1)
        advanceUntilIdle()
        assertNull(vm.state.value.noticeKey)
        assertEquals(2, catalog.calls)
        vm.switch(1)
        advanceUntilIdle()
        assertEquals("ui.recommendationRetry", vm.state.value.noticeKey)
        assertEquals(3, catalog.calls)
        catalog.read = { _, _, _ -> page("c") }
        vm.switch(1)
        advanceUntilIdle()
        assertEquals("c", vm.state.value.current?.seriesId)
        assertNull(vm.state.value.noticeKey)
    }

    @Test fun emptyAdvancingPagesAreNotPresentedAsEndOfFeed() = runTest {
        catalog.read = { _, _, token -> when (token) {
            null -> page(cursor = cursor(1))
            cursor(1) -> page(cursor = cursor(2))
            else -> page("a")
        } }
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("a", vm.state.value.current?.seriesId)
        assertEquals(3, catalog.calls)
        assertNull(vm.state.value.failure)
    }

    @Test fun stalledPaginationKeepsVisibleItemsAndReportsRetryableFailure() = runTest {
        catalog.read = { _, _, token -> if (token == null) page("a", "b", cursor = cursor(2)) else page("a", cursor = cursor(2)) }
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), vm.state.value.items.map { it.seriesId })
        assertEquals(FailureKind.INVALID_DATA, vm.state.value.pagingFailure?.kind)
        assertTrue(vm.state.value.hasMore)
    }

    @Test fun orientationSkipsAtMostEightCandidatesAndManualSelectionBypassesIt() = runTest {
        settings.preferences.value = AppPreferences(recommendationDirection = RecommendationDirection.LANDSCAPE)
        catalog.read = { _, _, _ -> page(*(0..9).map { "$it" }.toTypedArray()) }
        val vm = viewModel()
        advanceUntilIdle()
        vm.onVideoDimensions(vm.state.value.selection!!.revision, 0, 0)
        assertEquals(0, vm.state.value.index)
        repeat(10) { vm.onVideoDimensions(vm.state.value.selection!!.revision, 720, 1280) }
        assertEquals(7, vm.state.value.index)
        vm.switch(1)
        val manual = vm.state.value.selection!!
        assertFalse(manual.automatic)
        assertEquals(RecommendationDirection.ALL, manual.direction)
        vm.onVideoDimensions(manual.revision, 720, 1280)
        assertEquals(8, vm.state.value.index)
        assertNull(HomeViewModel.matchesDirection(RecommendationDirection.LANDSCAPE, 720, 720))
    }

    private class Catalog : CatalogRepository {
        var calls = 0
        var read: suspend (RequestContext, RecommendationChannel, PageCursor?) -> CatalogPage = { _, _, _ -> CatalogPage(Page(emptyList())) }
        override suspend fun recommendations(context: RequestContext, channel: RecommendationChannel, cursor: PageCursor?): CatalogPage {
            calls++
            return read(context, channel, cursor)
        }
        override suspend fun categories(context: RequestContext, query: CategoryQuery, cursor: PageCursor?) = error("unused")
        override suspend fun search(context: RequestContext, query: String, cursor: PageCursor?) = error("unused")
        override suspend fun suggestions(context: RequestContext, query: String) = error("unused")
        override suspend fun searchDiscovery(context: RequestContext) = error("unused")
        override suspend fun ranks(context: RequestContext, query: RankQuery, cursor: PageCursor?) = error("unused")
        override suspend fun newSeries(context: RequestContext, query: NewSeriesQuery, cursor: PageCursor?) = error("unused")
        override suspend fun calendar(context: RequestContext, query: CalendarQuery, cursor: PageCursor?) = error("unused")
        override suspend fun radar(context: RequestContext, forceRefresh: Boolean) = error("unused")
    }

    private class Accounts : AccountRepository {
        override val state = MutableStateFlow(AccountState(RequestContext("", 1)))
        override suspend fun initialize() = Unit
        override suspend fun refresh(context: RequestContext) = Unit
        override suspend fun requestPhoneCode(phone: String, countryCode: String) = error("unused")
        override suspend fun loginWithPhoneCode(phone: String, countryCode: String, code: String) = error("unused")
        override suspend fun loginWithAppCode(phone: String, countryCode: String, code: String) = error("unused")
        override suspend fun confirmOutgoingSms() = error("unused")
        override suspend fun startQrLogin() = error("unused")
        override suspend fun cancelLogin() = Unit
        override suspend fun logout(context: RequestContext) = Unit
        override suspend fun importGuestHistory(context: RequestContext) = error("unused")
    }

    private class Settings : SettingsRepository {
        override val preferences = MutableStateFlow(AppPreferences())
        override val searchHistory = MutableStateFlow(emptyList<String>())
        var lastRemembered: String? = null
        override suspend fun initialize() = MigrationReport(true, emptySet())
        override suspend fun update(change: PreferenceChange) {
            if (change is PreferenceChange.LastAutomaticRecommendation) {
                lastRemembered = change.seriesId
                preferences.value = preferences.value.copy(lastAutomaticRecommendationSeriesId = change.seriesId)
            }
        }
        override suspend fun recordSearch(query: String) = Unit
        override suspend fun removeSearch(query: String) = Unit
        override suspend fun clearSearchHistory() = Unit
        override suspend fun markAnnouncementRead(id: String) = Unit
        override suspend fun isAnnouncementRead(id: String) = false
    }
}
