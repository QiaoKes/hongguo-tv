package rocks.aston.hongguotv.feature.discover

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoveryViewModelTest {
    @Test fun rapidRankAndNewSeriesReturnReusesPendingReadsAndIsolatesTheirResponses() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val catalog = Catalog { destination, _ ->
                val rank = destination is Destination.Ranks
                kotlinx.coroutines.delay(if (rank) 800L else 300L)
                CatalogPage(Page(listOf(Drama(if (rank) "rank" else "new", "Title"))))
            }
            val vm = DiscoveryViewModel(catalog, library(), Accounts(), Navigation())
            store.put("discover", vm); runCurrent()
            vm.enter(Destination.Ranks()); runCurrent()
            advanceTimeBy(200)
            vm.enter(Destination.NewSeries()); runCurrent()
            advanceTimeBy(200)
            vm.enter(Destination.Ranks()); runCurrent()
            advanceTimeBy(200)
            assertTrue(vm.state.value.results.loading)
            assertTrue(vm.state.value.results.items.isEmpty())
            advanceTimeBy(200); runCurrent()
            assertEquals("rank", vm.state.value.results.items.single().seriesId)
            vm.enter(Destination.NewSeries())
            assertEquals("new", vm.state.value.results.items.single().seriesId)
            assertEquals(2, catalog.calls.size)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun calendarIsANavigationDestinationAndDeepPagesSurviveDetailPlayerAndModeReturns() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val next = PageCursor.Subscription("calendar", 20, "session", 7)
            val last = PageCursor.Subscription("calendar", 40, "session", 9)
            val catalog = Catalog { destination, cursor ->
                if (destination is Destination.Calendar) when (cursor) {
                    null -> CatalogPage(Page(listOf(Drama("first", "First")), next))
                    next -> CatalogPage(Page(listOf(Drama("second", "Second")), last))
                    last -> CatalogPage(Page(listOf(Drama("third", "Third"))))
                    else -> error("Unexpected cursor $cursor")
                } else CatalogPage(Page(emptyList()))
            }
            val navigation = Navigation()
            val vm = DiscoveryViewModel(catalog, library(), Accounts(), navigation)
            store.put("discover", vm); runCurrent()
            vm.enter(Destination.NewSeries()); runCurrent()
            vm.selectMode(Destination.Calendar())
            assertEquals(Destination.Calendar(), navigation.opens.last().first)
            assertEquals("release-view:calendar", navigation.opens.last().second?.focus?.actionKey)
            vm.enter(navigation.opens.last().first); runCurrent()
            vm.selectDate("2026-12-10"); runCurrent()
            vm.loadMore(); runCurrent()
            vm.loadMore(); runCurrent()
            val saved = vm.state.value
            val reads = catalog.calls.size
            assertEquals(listOf("first", "second", "third"), saved.results.items.map { it.seriesId })

            val third = saved.results.items.last()
            vm.detail(third)
            assertEquals(Destination.Detail("third"), navigation.opens.last().first)
            assertEquals("calendar-detail:third", navigation.opens.last().second?.focus?.actionKey)
            vm.enter(Destination.Calendar()); runCurrent()
            assertSame(saved.results.items, vm.state.value.results.items)
            vm.play(third)
            assertEquals("calendar-result:third", navigation.plays.last().origin?.focus?.actionKey)
            vm.enter(Destination.Calendar()); runCurrent()
            assertSame(saved.results.items, vm.state.value.results.items)
            assertEquals(reads, catalog.calls.size)
            assertEquals(CalendarQuery("2026-12-10"), (vm.state.value.destination as Destination.Calendar).query)

            vm.selectMode(Destination.NewSeries())
            vm.enter(navigation.opens.last().first); runCurrent()
            vm.selectMode(Destination.Calendar())
            vm.enter(navigation.opens.last().first); runCurrent()
            assertSame(saved.results.items, vm.state.value.results.items)
            assertEquals(saved.destination, vm.state.value.destination)
            assertFalse(vm.state.value.results.hasMore)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun radarNavigationAndSelectionsSurviveOverlayPlayerAndOfficialModeReturns() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val snapshot = RadarSnapshot(growth = RadarGrowth("20261207", "20261206", 1, emptyList()))
            val catalog = Catalog { _, _ -> CatalogPage(Page(listOf(Drama("official", "Official")))) }.apply { radarSnapshot = snapshot }
            val navigation = Navigation()
            val vm = DiscoveryViewModel(catalog, library(), Accounts(), navigation)
            store.put("discover", vm); runCurrent()
            vm.enter(Destination.Ranks()); runCurrent()
            vm.selectMode(Destination.Radar)
            assertEquals(Destination.Radar, navigation.opens.last().first)
            assertEquals("rank-view:radar", navigation.opens.last().second?.focus?.actionKey)
            vm.enter(navigation.opens.last().first); runCurrent()
            vm.radarView(true); vm.radarKind(RadarRankKind.COMIC)
            vm.radarMetric(RadarMetric.RATE); vm.radarContent(ContentKind.UNKNOWN)
            val saved = vm.state.value
            vm.detail(Drama("radar", "Radar"))
            assertEquals("radar-result:radar", navigation.opens.last().second?.focus?.actionKey)
            vm.enter(Destination.Radar); runCurrent()
            vm.play(Drama("radar", "Radar"))
            assertEquals("radar-result:radar", navigation.plays.last().origin?.focus?.actionKey)
            vm.enter(Destination.Radar); runCurrent()
            assertEquals(saved, vm.state.value)
            vm.selectMode(Destination.Ranks())
            vm.enter(navigation.opens.last().first); runCurrent()
            vm.selectMode(Destination.Radar)
            vm.enter(navigation.opens.last().first); runCurrent()
            assertSame(snapshot, vm.state.value.radar)
            assertTrue(vm.state.value.radarGrowth)
            assertEquals(RadarRankKind.COMIC, vm.state.value.radarKind)
            assertEquals(RadarMetric.RATE, vm.state.value.radarMetric)
            assertEquals(ContentKind.UNKNOWN, vm.state.value.radarContent)
            assertEquals(1, catalog.radarReads)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun emptyAdvancingCalendarPageIsRestoredWithoutRestartingItsCursor() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val next = PageCursor.Subscription("calendar", 20, "session", 0)
            val catalog = Catalog { destination, cursor ->
                if (destination is Destination.Calendar && cursor == null) CatalogPage(Page(emptyList(), next))
                else CatalogPage(Page(listOf(Drama("following", "Following"))))
            }
            val vm = DiscoveryViewModel(catalog, library(), Accounts(), Navigation())
            store.put("discover", vm); runCurrent()
            vm.enter(Destination.Calendar()); runCurrent()
            assertTrue(vm.state.value.results.hasLoaded)
            vm.enter(Destination.NewSeries()); runCurrent()
            vm.enter(Destination.Calendar()); runCurrent()
            assertEquals(next, vm.state.value.results.cursor)
            assertEquals(1, catalog.calls.count { it.first is Destination.Calendar })
            vm.loadMore(); runCurrent()
            assertEquals(next, catalog.calls.last().second)
            assertEquals(listOf("following"), vm.state.value.results.items.map { it.seriesId })
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun successfulEmptyTerminalPageDoesNotRefetchOnModeReturn() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val catalog = Catalog { _, _ -> CatalogPage(Page(emptyList())) }
            val vm = DiscoveryViewModel(catalog, library(), Accounts(), Navigation())
            store.put("discover", vm); runCurrent()
            vm.enter(Destination.Calendar()); runCurrent()
            vm.enter(Destination.NewSeries()); runCurrent()
            vm.enter(Destination.Calendar()); runCurrent()
            assertTrue(vm.state.value.results.hasLoaded)
            assertFalse(vm.state.value.results.hasMore)
            assertEquals(1, catalog.calls.count { it.first is Destination.Calendar })
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    private class Catalog(private val read: suspend (Destination, PageCursor?) -> CatalogPage) : CatalogRepository {
        val calls = mutableListOf<Pair<Destination, PageCursor?>>()
        var radarSnapshot = RadarSnapshot()
        var radarReads = 0
        private suspend fun page(destination: Destination, cursor: PageCursor?): CatalogPage {
            calls += destination to cursor
            return read(destination, cursor)
        }
        override suspend fun categories(context: RequestContext, query: CategoryQuery, cursor: PageCursor?) = page(Destination.Category(query), cursor)
        override suspend fun ranks(context: RequestContext, query: RankQuery, cursor: PageCursor?) = page(Destination.Ranks(query), cursor)
        override suspend fun newSeries(context: RequestContext, query: NewSeriesQuery, cursor: PageCursor?) = page(Destination.NewSeries(query), cursor)
        override suspend fun calendar(context: RequestContext, query: CalendarQuery, cursor: PageCursor?) = page(Destination.Calendar(query), cursor)
        override suspend fun radar(context: RequestContext, forceRefresh: Boolean): RadarSnapshot { radarReads++; return radarSnapshot }
        override suspend fun recommendations(context: RequestContext, channel: RecommendationChannel, cursor: PageCursor?): CatalogPage = error("Unused")
        override suspend fun search(context: RequestContext, query: String, cursor: PageCursor?): CatalogPage = error("Unused")
        override suspend fun suggestions(context: RequestContext, query: String): List<SearchSuggestion> = error("Unused")
        override suspend fun searchDiscovery(context: RequestContext): SearchDiscovery = error("Unused")
    }
    private class Accounts : AccountRepository {
        override val state = MutableStateFlow(AccountState(RequestContext("owner", 1))).asStateFlow()
        override suspend fun initialize() = Unit
        override suspend fun refresh(context: RequestContext) = Unit
        override suspend fun requestPhoneCode(phone: String, countryCode: String) = error("Unexpected write")
        override suspend fun loginWithPhoneCode(phone: String, countryCode: String, code: String) = error("Unexpected login")
        override suspend fun loginWithAppCode(phone: String, countryCode: String, code: String) = error("Unexpected login")
        override suspend fun confirmOutgoingSms() = error("Unexpected write")
        override suspend fun startQrLogin() = error("Unexpected login")
        override suspend fun cancelLogin() = Unit
        override suspend fun logout(context: RequestContext) = Unit
        override suspend fun importGuestHistory(context: RequestContext): GuestHistoryImport = error("Unexpected write")
    }
    private class Navigation : Navigator {
        val opens = mutableListOf<Pair<Destination, NavigationOrigin?>>()
        val plays = mutableListOf<PlayIntent>()
        override fun open(destination: Destination, origin: NavigationOrigin?) { opens += destination to origin }
        override fun play(intent: PlayIntent) { plays += intent }
        override fun back() = error("Unused")
        override fun restoreFocus(key: FocusKey) = error("Unused")
        override fun openInstallPermission() = error("Unused")
        override fun chooseApkSaveDestination(suggestedName: String) = error("Unused")
    }
    private fun library(): LibraryRepository = Proxy.newProxyInstance(LibraryRepository::class.java.classLoader, arrayOf(LibraryRepository::class.java)) { _, method, _ ->
        error("Unexpected library operation ${method.name}")
    } as LibraryRepository
}
