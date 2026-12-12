package rocks.aston.hongguotv.feature.detail

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class DetailViewModelTest {
    @Test fun cachedDirectoryOpensImmediatelyWithoutCallingProgressOrDetail() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val context = RequestContext("owner", 1)
            val accounts = stub<AccountRepository> { name, _ -> if (name == "getState") MutableStateFlow(AccountState(context)) else error(name) }
            val library = stub<LibraryRepository> { name, _ -> if (name == "getState") MutableStateFlow(LibraryState(context)) else error(name) }
            val vm = DetailViewModel(series { _, _, _ -> error("unexpected detail") }, library, accounts, stub<Navigator> { name, _ -> error(name) })
            store.put("detail", vm)
            val detail = SeriesDetail(Drama("series", "Series"), listOf(Episode(1, "a"), Episode(2, "b")))
            vm.open("series", activeVideoId = "b", cached = { owner, id, type ->
                assertEquals(context, owner)
                assertEquals("series", id)
                assertEquals("1004", type)
                detail
            })
            assertSame(detail, vm.state.value.detail)
            assertFalse(vm.state.value.loading)
            assertEquals(2, vm.state.value.rememberedEpisode)
            runCurrent()
            assertNull(vm.state.value.failure)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun initialSectionAppliesOncePerOpenAndNeverOverwritesUserTab() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val context = RequestContext("owner", 1)
            var seasonReads = 0
            val series = object : SeriesRepository {
                override suspend fun detail(context: RequestContext, seriesId: String, contentType: String) = SeriesDetail(Drama(seriesId, "Series"), listOf(Episode(1, "v1"), Episode(2, "v2")))
                override suspend fun seasons(context: RequestContext, seriesId: String): List<SeriesSeason> { seasonReads++; return emptyList() }
                override suspend fun nextSeason(context: RequestContext, seriesId: String): SeriesSeason? = null
                override suspend fun continuation(context: RequestContext, seriesId: String): SeasonContinuation = SeasonContinuation(null, null, SeasonContinuationSource.NO_RELATION, complete = false, allowRecommendationAdvance = false)
            }
            val accounts = stub<AccountRepository> { name, _ -> if (name == "getState") MutableStateFlow(AccountState(context)) else error(name) }
            val library = stub<LibraryRepository> { name, _ -> when (name) { "getState" -> MutableStateFlow(LibraryState(context)); "progress" -> null; else -> error(name) } }
            val navigator = stub<Navigator> { name, _ -> error(name) }
            val vm = DetailViewModel(series, library, accounts, navigator)
            store.put("detail", vm)
            vm.open("series", initialSection = DetailSection.SEASONS)
            runCurrent()
            assertEquals(DetailTab.SEASONS, vm.state.value.tab)
            assertEquals(1, seasonReads)
            vm.selectTab(DetailTab.REVIEWS)
            vm.open("series", activeVideoId = "v2", initialSection = DetailSection.SEASONS)
            runCurrent()
            assertEquals(DetailTab.REVIEWS, vm.state.value.tab)
            assertEquals("v2", vm.state.value.activeVideoId)
            vm.close()
            vm.open("series", initialSection = DetailSection.RELATED)
            runCurrent()
            assertEquals(DetailTab.RELATED, vm.state.value.tab)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun episodeAndHeaderPlaybackCarryTheirExactFocusRegistryKeys() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val context = RequestContext("owner", 1)
            val series = object : SeriesRepository {
                override suspend fun detail(context: RequestContext, seriesId: String, contentType: String) = SeriesDetail(Drama(seriesId, "Series"), listOf(Episode(1, "v1")))
                override suspend fun seasons(context: RequestContext, seriesId: String) = emptyList<SeriesSeason>()
                override suspend fun nextSeason(context: RequestContext, seriesId: String): SeriesSeason? = null
                override suspend fun continuation(context: RequestContext, seriesId: String): SeasonContinuation = SeasonContinuation(null, null, SeasonContinuationSource.NO_RELATION, complete = false, allowRecommendationAdvance = false)
            }
            val accounts = stub<AccountRepository> { name, _ -> if (name == "getState") MutableStateFlow(AccountState(context)) else error(name) }
            val library = stub<LibraryRepository> { name, _ -> when (name) { "getState" -> MutableStateFlow(LibraryState(context)); "progress" -> null; else -> error(name) } }
            val played = mutableListOf<PlayIntent>()
            val navigator = stub<Navigator> { name, args -> if (name == "play") { played += args!![0] as PlayIntent; Unit } else error(name) }
            val vm = DetailViewModel(series, library, accounts, navigator)
            store.put("detail", vm)
            vm.open("series"); runCurrent()
            vm.play(Episode(1, "v1")); vm.playRemembered()
            assertEquals(listOf("detail-episode:v1", "detail:play"), played.map { it.origin?.focus?.actionKey })
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun sixthActorReturnResumesAllCastAndTheSelectedTabWithoutReloading() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val context = RequestContext("owner", 1)
            var reads = 0
            val actors = (1..8).map { Actor("actor-$it", "Actor $it") }
            val series = series { _, id, _ -> reads++; SeriesDetail(Drama(id, id), emptyList(), actors = actors) }
            val accounts = stub<AccountRepository> { name, _ -> if (name == "getState") MutableStateFlow(AccountState(context)) else error(name) }
            val library = stub<LibraryRepository> { name, _ -> when (name) { "getState" -> MutableStateFlow(LibraryState(context)); "progress" -> null; else -> error(name) } }
            val origins = mutableListOf<Pair<Destination, NavigationOrigin>>()
            val navigator = stub<Navigator> { name, args -> if (name == "open") { origins += (args!![0] as Destination) to (args[1] as NavigationOrigin); Unit } else error(name) }
            val vm = DetailViewModel(series, library, accounts, navigator)
            store.put("detail", vm)
            vm.open("series"); runCurrent()
            vm.selectTab(DetailTab.REVIEWS); vm.cast(true)
            vm.actor(actors[5], "detail-cast-actor:actor-6")
            assertEquals(Destination.ActorDetail("actor-6"), origins.last().first)
            assertEquals("detail-cast-actor:actor-6", origins.last().second.focus?.actionKey)
            vm.pause()
            vm.open("series", resumePresentation = true); runCurrent()
            assertTrue(vm.state.value.castOpen)
            assertEquals(DetailTab.REVIEWS, vm.state.value.tab)
            assertEquals("actor-6", vm.state.value.detail?.actors?.get(5)?.id)
            assertEquals(1, reads)
            vm.close()
            vm.open("series", initialSection = DetailSection.RELATED); runCurrent()
            assertFalse(vm.state.value.castOpen)
            assertEquals(DetailTab.RELATED, vm.state.value.tab)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun coveredDetailsKeepSeparatePresentationAndFreshOpenHonorsInitialSection() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val context = RequestContext("owner", 1)
            val series = series { _, id, _ -> SeriesDetail(Drama(id, id), emptyList(), actors = listOf(Actor("$id-actor", id))) }
            val accounts = stub<AccountRepository> { name, _ -> if (name == "getState") MutableStateFlow(AccountState(context)) else error(name) }
            val library = stub<LibraryRepository> { name, _ -> when (name) { "getState" -> MutableStateFlow(LibraryState(context)); "progress" -> null; else -> error(name) } }
            val vm = DetailViewModel(series, library, accounts, stub<Navigator> { name, _ -> error(name) })
            store.put("detail", vm)
            vm.open("a"); runCurrent()
            vm.selectTab(DetailTab.REVIEWS); vm.cast(true); vm.pause()
            vm.open("b", initialSection = DetailSection.RELATED); runCurrent()
            assertFalse(vm.state.value.castOpen)
            assertEquals(DetailTab.RELATED, vm.state.value.tab)
            assertEquals("b", vm.state.value.detail?.drama?.seriesId)
            vm.selectTab(DetailTab.SEASONS); runCurrent(); vm.pause()
            vm.open("a", resumePresentation = true); runCurrent()
            assertTrue(vm.state.value.castOpen)
            assertEquals(DetailTab.REVIEWS, vm.state.value.tab)
            assertEquals("a-actor", vm.state.value.detail?.actors?.single()?.id)
            vm.pause()
            vm.open("b", resumePresentation = true); runCurrent()
            assertFalse(vm.state.value.castOpen)
            assertEquals(DetailTab.SEASONS, vm.state.value.tab)
            assertEquals("b", vm.state.value.detail?.drama?.seriesId)
            vm.pause()
            vm.open("a", initialSection = DetailSection.EPISODES); runCurrent()
            assertFalse(vm.state.value.castOpen)
            assertEquals(DetailTab.EPISODES, vm.state.value.tab)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun sameSeriesNestedFromActorCannotEraseTheOriginalPresentation() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val context = RequestContext("owner", 1)
            var reads = 0
            val actors = (1..8).map { Actor("actor-$it", "Actor $it") }
            val series = series { _, id, _ -> reads++; SeriesDetail(Drama(id, id), listOf(Episode(1, "v1")), actors = actors) }
            val accounts = stub<AccountRepository> { name, _ -> if (name == "getState") MutableStateFlow(AccountState(context)) else error(name) }
            val library = stub<LibraryRepository> { name, _ -> when (name) { "getState" -> MutableStateFlow(LibraryState(context)); "progress" -> null; else -> error(name) } }
            val origins = mutableListOf<NavigationOrigin>()
            val navigator = stub<Navigator> { name, args -> if (name == "open") { assertEquals(Destination.ActorDetail("actor-6"), args!![0]); origins += args[1] as NavigationOrigin; Unit } else error(name) }
            val vm = DetailViewModel(series, library, accounts, navigator)
            store.put("detail", vm)

            // Search -> first A -> sixth actor -> a fresh A from that actor's works.
            vm.open("a", presentationId = 11); runCurrent()
            vm.selectTab(DetailTab.SEASONS); runCurrent()
            vm.cast(true); vm.actor(actors[5], "detail-cast-actor:actor-6")
            vm.pause(11)
            vm.open("a", initialSection = DetailSection.RELATED, presentationId = 33); runCurrent()
            assertFalse(vm.state.value.castOpen)
            assertEquals(DetailTab.RELATED, vm.state.value.tab)
            vm.selectTab(DetailTab.REVIEWS)

            // Back closes the nested A, then reveals the actor and the first A.
            vm.pause(33)
            vm.open("a", resumePresentation = true, presentationId = 11); runCurrent()
            assertTrue(vm.state.value.castOpen)
            assertEquals(DetailTab.SEASONS, vm.state.value.tab)
            assertEquals("actor-6", vm.state.value.detail?.actors?.get(5)?.id)
            assertEquals("detail-cast-actor:actor-6", origins.single().focus?.actionKey)
            assertEquals(2, reads)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun newActivePresentationOfSameSeriesDoesNotAcceptThePreviousRoutesDispose() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val context = RequestContext("owner", 1)
            var reads = 0
            val series = series { _, id, _ -> reads++; SeriesDetail(Drama(id, id), emptyList()) }
            val accounts = stub<AccountRepository> { name, _ -> if (name == "getState") MutableStateFlow(AccountState(context)) else error(name) }
            val library = stub<LibraryRepository> { name, _ -> when (name) { "getState" -> MutableStateFlow(LibraryState(context)); "progress" -> null; else -> error(name) } }
            val vm = DetailViewModel(series, library, accounts, stub<Navigator> { name, _ -> error(name) })
            store.put("detail", vm)
            vm.open("a", presentationId = 11); runCurrent()
            vm.selectTab(DetailTab.REVIEWS); vm.cast(true)
            vm.open("a", initialSection = DetailSection.RELATED, presentationId = 33); runCurrent()
            assertFalse(vm.state.value.castOpen)
            assertEquals(DetailTab.RELATED, vm.state.value.tab)
            vm.pause(11) // A late disposal must not pause the currently composed instance33.
            vm.retry(); runCurrent()
            assertEquals(3, reads)
            vm.pause(33)
            vm.open("a", resumePresentation = true, presentationId = 11); runCurrent()
            assertTrue(vm.state.value.castOpen)
            assertEquals(DetailTab.REVIEWS, vm.state.value.tab)
            assertEquals(3, reads)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun accountReplacementCannotResumeAnotherOwnersCastOrTab() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accountState = MutableStateFlow(AccountState(RequestContext("owner-a", 1)))
            val series = series { context, id, _ -> SeriesDetail(Drama(id, context.ownerId), emptyList(), actors = listOf(Actor(context.ownerId, context.ownerId))) }
            val accounts = stub<AccountRepository> { name, _ -> if (name == "getState") accountState else error(name) }
            val library = stub<LibraryRepository> { name, _ -> when (name) { "getState" -> MutableStateFlow(LibraryState(accountState.value.context)); "progress" -> null; else -> error(name) } }
            val vm = DetailViewModel(series, library, accounts, stub<Navigator> { name, _ -> error(name) })
            store.put("detail", vm)
            vm.open("series"); runCurrent()
            vm.selectTab(DetailTab.RELATED); vm.cast(true); vm.pause()
            accountState.value = AccountState(RequestContext("owner-b", 2)); runCurrent()
            vm.open("series", initialSection = DetailSection.SEASONS, resumePresentation = true); runCurrent()
            assertFalse(vm.state.value.castOpen)
            assertEquals(DetailTab.SEASONS, vm.state.value.tab)
            assertEquals("owner-b", vm.state.value.detail?.actors?.single()?.id)
            vm.selectTab(DetailTab.REVIEWS); vm.cast(true)
            accountState.value = AccountState(RequestContext("owner-c", 3)); runCurrent()
            assertFalse(vm.state.value.castOpen)
            assertEquals(DetailTab.SEASONS, vm.state.value.tab)
            assertEquals("owner-c", vm.state.value.detail?.actors?.single()?.id)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    private fun series(read: suspend (RequestContext, String, String) -> SeriesDetail) = object : SeriesRepository {
        override suspend fun detail(context: RequestContext, seriesId: String, contentType: String) = read(context, seriesId, contentType)
        override suspend fun seasons(context: RequestContext, seriesId: String) = emptyList<SeriesSeason>()
        override suspend fun nextSeason(context: RequestContext, seriesId: String): SeriesSeason? = null
        override suspend fun continuation(context: RequestContext, seriesId: String) = SeasonContinuation(null, null, SeasonContinuationSource.NO_RELATION, complete = false, allowRecommendationAdvance = false)
    }

    private inline fun <reified T> stub(crossinline call: (String, Array<out Any?>?) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args -> call(method.name, args) } as T
}
