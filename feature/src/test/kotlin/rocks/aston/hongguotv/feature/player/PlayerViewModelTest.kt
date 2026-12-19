package rocks.aston.hongguotv.feature.player

import android.graphics.Bitmap
import android.view.Surface
import android.view.SurfaceView
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.playback.*
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelTest {
    private val guest = RequestContext("",0)
    private class Lease(val video: String): MediaLease {
        var closed = false
        override val media = PreparedMedia(video,"s",video,"http://127.0.0.1/minireel-proxy/media/000000000000000000000000.mp4","720P",listOf("720P"),"h264",1280,720,60_000,null,MediaDiagnostics())
        override fun close() { closed = true }
    }
    private class Engine: PlaybackController {
        override val state = MutableStateFlow(PlaybackSnapshot(null))
        override val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 20)
        var plays = 0; var stops = 0; var sequence = 0L
        var playIntent = true
        override fun play(identity: PlaybackIdentity,source: PreparedMedia,startMs:Long,playWhenReady:Boolean) {
            plays++; playIntent = playWhenReady; state.value = PlaybackSnapshot(identity,PlaybackSourceIdentity(identity,++sequence,source.id),PlaybackPhase.PREPARING,positionMs = startMs,durationMs = source.durationMs ?: 0)
        }
        fun ready() { val old = state.value; state.value = old.copy(phase = if (playIntent) PlaybackPhase.PLAYING else PlaybackPhase.PAUSED,firstFrameReady = true); events.tryEmit(PlaybackEvent.PresentationReady(old.source!!,1280,720)) }
        override fun attachSurface(surface:Surface,epoch:Long,width:Int,height:Int) {}
        override fun detachSurface(epoch:Long) {}
        override fun bindSurfaceView(view:SurfaceView?) {}
        override suspend fun captureBackdrop():Bitmap? = null
        override fun pause() { playIntent = false; state.value = state.value.copy(phase = PlaybackPhase.PAUSED) }
        override fun resume() { playIntent = true; state.value = state.value.copy(phase = PlaybackPhase.PLAYING) }
        override fun seekTo(positionMs:Long) { state.value = state.value.copy(positionMs = positionMs) }
        override fun setSpeed(speed:Double) {}
        override fun setDecodeMode(mode:DecodeMode) {}
        override fun setVolume(volume:Double) {}
        override fun setMuted(muted:Boolean) {}
        override fun setForeground(foreground:Boolean) {}
        override fun setVideoVisible(visible:Boolean) {}
        override fun requestDiagnostics() {}
        override fun prepareCandidate(ticket:String,source:PreparedMedia) {}
        override fun cancelCandidate(ticket:String?) {}
        override suspend fun stop() { stops++; state.value = PlaybackSnapshot(null) }
        override suspend fun close() { stop() }
    }
    private class Accounts: AccountRepository {
        override val state = MutableStateFlow(AccountState(RequestContext("",0)))
        override suspend fun initialize() {}
        override suspend fun refresh(context:RequestContext) {}
        override suspend fun requestPhoneCode(phone:String,countryCode:String) { error("Not called") }
        override suspend fun loginWithPhoneCode(phone:String,countryCode:String,code:String) { error("Not called") }
        override suspend fun loginWithAppCode(phone:String,countryCode:String,code:String) { error("Not called") }
        override suspend fun confirmOutgoingSms() { error("Not called") }
        override suspend fun startQrLogin() { error("Not called") }
        override suspend fun cancelLogin() {}
        override suspend fun logout(context:RequestContext) {}
        override suspend fun importGuestHistory(context:RequestContext) = GuestHistoryImport(0,0)
    }
    private class Settings: SettingsRepository {
        override val preferences = MutableStateFlow(AppPreferences(playback = PlaybackPreferences(prefetch = PrefetchMode.DISABLED)))
        override val searchHistory = MutableStateFlow(emptyList<String>())
        override suspend fun initialize() = MigrationReport(true,emptySet())
        override suspend fun update(change:PreferenceChange) {}
        override suspend fun recordSearch(query:String) {}
        override suspend fun removeSearch(query:String) {}
        override suspend fun clearSearchHistory() {}
        override suspend fun markAnnouncementRead(id:String) {}
        override suspend fun isAnnouncementRead(id:String) = false
    }
    private class Input: PhoneInputRepository {
        override val state = MutableStateFlow(PhoneInputState())
        override val submissions = MutableSharedFlow<PhoneInputSubmission>()
        var result: CompletableDeferred<PhoneInputSession>? = null
        val canceled = mutableListOf<String>()
        override suspend fun initialize() {}
        override suspend fun acquireSearchLease():PhoneInputLease = error("Not called")
        override suspend fun renewSearchLease(leaseId:String):PhoneInputLease = error("Not called")
        override suspend fun releaseSearchLease(leaseId:String) {}
        override suspend fun startEditor(purpose:PhoneInputPurpose,initialValue:String,countryCode:String):PhoneInputSession = result?.await() ?: error("Not called")
        override suspend fun cancelEditor(sessionId:String) { canceled += sessionId }
        override suspend fun acknowledge(submissionId:String,sessionId:String) {}
        override suspend fun close() {}
    }
    private class Library(private val owner:RequestContext): LibraryRepository {
        override val state = MutableStateFlow(LibraryState(owner))
        val progress = mutableListOf<Pair<RequestContext,PlaybackProgress>>()
        val watches = mutableListOf<Pair<RequestContext,WatchBatch>>()
        override fun observeStatistics(context:RequestContext) = flowOf(WatchStatistics(context,"",0,null,emptyList()))
        override suspend fun load(context:RequestContext) {}
        override suspend fun page(context:RequestContext,query:LibraryQuery,cursor:PageCursor?) = Page<LibraryEntry>(emptyList())
        override suspend fun progress(context:RequestContext,seriesId:String):LibraryEntry? = null
        var saving: CompletableDeferred<Unit>? = null
        override suspend fun saveProgress(context:RequestContext,progress:PlaybackProgress):MutationReceipt {
            saving?.await()
            this.progress += context to progress
            return MutationReceipt(context,MutationAcknowledgement.LOCAL_COMMITTED)
        }
        override suspend fun setFavorite(context:RequestContext,drama:Drama,favorite:Boolean) = MutationReceipt(context,MutationAcknowledgement.LOCAL_COMMITTED)
        override suspend fun setVideoLike(context:RequestContext,drama:Drama,videoId:String,episode:Int,liked:Boolean) = MutationReceipt(context,MutationAcknowledgement.SERVER_CONFIRMED)
        override suspend fun remove(context:RequestContext,kind:LibraryKind,seriesIds:Set<String>) = MutationReceipt(context,MutationAcknowledgement.LOCAL_COMMITTED)
        override suspend fun clear(context:RequestContext,kind:LibraryKind) = MutationReceipt(context,MutationAcknowledgement.LOCAL_COMMITTED)
        override suspend fun synchronize(context:RequestContext) {}
        override suspend fun setFollow(context:RequestContext,drama:Drama,followed:Boolean) = FollowState(drama.seriesId,followed)
        override suspend fun setReservation(context:RequestContext,drama:Drama,reserved:Boolean) = ReservationState(drama.seriesId,null,reserved)
        override suspend fun notifications(context:RequestContext,forceRefresh:Boolean) = NotificationInbox(emptyList(),0,null)
        override suspend fun markNotificationsRead(context:RequestContext,ids:Set<String>) {}
        override suspend fun markNotificationPopupsSeen(context:RequestContext,ids:Set<String>) {}
        override suspend fun recordWatch(context:RequestContext,batch:WatchBatch) { watches += context to batch }
        override suspend fun resetStatistics(context:RequestContext) = WatchStatistics(context,"new",0,null,emptyList())
    }
    private inline fun <reified T> unused(): T = Proxy.newProxyInstance(T::class.java.classLoader,arrayOf(T::class.java)) { _,method,_ -> error("Unexpected call ${method.name}") } as T
    private class Media: MediaRepository {
        override val cacheState = MutableStateFlow(MediaCacheState(0,0,0))
        val leases = mutableListOf<Lease>()
        val prefetchRequests = mutableListOf<MediaRequest>()
        var prepareGate: CompletableDeferred<Unit>? = null
        var prepareFailure: Throwable? = null
        override suspend fun prepare(request:MediaRequest):MediaLease { prepareGate?.await(); prepareFailure?.let { throw it }; return Lease(request.videoId).also { leases += it } }
        override suspend fun prefetch(request:MediaRequest):MediaLease { prefetchRequests += request; return Lease(request.videoId) }
        override suspend fun clearCache() {}
        override suspend fun close() {}
    }
    private fun detail(id:String) = SeriesDetail(Drama(id,"Title $id",episodeCount = 2),listOf(Episode(1,id+"1"),Episode(2,id+"2")))

    @Test fun resumeUsesSavedVideoWhenDirectoryIsEmpty() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine()
        val media = Media()
        val library = Library(guest)
        val series = object : SeriesRepository {
            override suspend fun detail(context: RequestContext, seriesId: String, contentType: String): SeriesDetail =
                throw AppException(AppFailure(FailureKind.INVALID_DATA, "empty", code = "DIRECTORY_EMPTY"))
            override suspend fun seasons(context: RequestContext, seriesId: String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context: RequestContext, seriesId: String): SeriesSeason? = null
            override suspend fun continuation(context: RequestContext, seriesId: String) =
                SeasonContinuation(1, null, SeasonContinuationSource.PRIMARY_SELECTOR, true, true)
        }
        val vm = PlayerViewModel(engine, media, series, unused(), library, unused(), Settings(), Accounts(), Input(), unused(), { testScheduler.currentTime }, { 1_000_000 + testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player", vm) }
        try {
            vm.open(PlayIntent("10", kind = PlayIntentKind.RESUME, episodeIndex = 4, videoId = "7700000000000000004", startPositionMs = 34_000, drama = Drama("10", "History", episodeCount = 4)))
            runCurrent()
            assertEquals("7700000000000000004", media.leases.single().video)
            assertEquals(4, vm.state.value.episode?.index)
            assertEquals(34_000, engine.state.value.positionMs)
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun resumeDoesNotUseSavedVideoForBusinessDirectoryFailure() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine()
        val media = Media()
        val library = Library(guest)
        val series = object : SeriesRepository {
            override suspend fun detail(context: RequestContext, seriesId: String, contentType: String): SeriesDetail =
                throw AppException(AppFailure(FailureKind.BUSINESS, "blocked", code = "VIDEO_BLOCKED"))
            override suspend fun seasons(context: RequestContext, seriesId: String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context: RequestContext, seriesId: String): SeriesSeason? = null
            override suspend fun continuation(context: RequestContext, seriesId: String) =
                SeasonContinuation(1, null, SeasonContinuationSource.PRIMARY_SELECTOR, true, true)
        }
        val vm = PlayerViewModel(engine, media, series, unused(), library, unused(), Settings(), Accounts(), Input(), unused(), { testScheduler.currentTime }, { 1_000_000 + testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player", vm) }
        try {
            vm.open(PlayIntent("10", kind = PlayIntentKind.RESUME, episodeIndex = 4, videoId = "7700000000000000004", drama = Drama("10", "History", episodeCount = 4)))
            runCurrent()
            assertTrue(media.leases.isEmpty())
            assertEquals(FailureKind.BUSINESS, vm.state.value.failure?.kind)
            assertEquals("VIDEO_BLOCKED", vm.state.value.failure?.code)
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun automaticEpisodeFailureStopsAtCurrentEpisodeWithoutAdvancingAgain() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine()
        val media = Media()
        val library = Library(guest)
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext, seriesId:String, contentType:String) = detail(seriesId)
            override suspend fun seasons(context:RequestContext, seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext, seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext, seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        val vm = PlayerViewModel(engine,media,series,unused(),library,unused(),Settings(),Accounts(),Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            vm.open(PlayIntent("10")); runCurrent(); engine.ready(); runCurrent()
            assertEquals(1, engine.plays)
            media.prepareFailure = AppException(AppFailure(FailureKind.INVALID_DATA,"VIDEO_MODEL_EMPTY",code = "VIDEO_MODEL_EMPTY",stage = "video_model",httpStatus = 200,responseBytes = 0))
            vm.playEpisode(Episode(2,"102"), automatic = true); runCurrent()
            assertEquals(2, vm.state.value.episode?.index)
            assertEquals(1, engine.plays)
            assertEquals(PlaybackPhase.PAUSED, engine.state.value.phase)
            assertEquals("VIDEO_MODEL_EMPTY", vm.state.value.failure?.code)
            assertTrue(vm.state.value.controlsVisible)
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun endedEventAdvancesEvenWhenTerminalSnapshotHasNotReachedTheStateCollector() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine()
        val media = Media()
        val series = object : SeriesRepository {
            override suspend fun detail(context: RequestContext, seriesId: String, contentType: String) = detail(seriesId)
            override suspend fun seasons(context: RequestContext, seriesId: String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context: RequestContext, seriesId: String): SeriesSeason? = null
            override suspend fun continuation(context: RequestContext, seriesId: String) =
                SeasonContinuation(1, null, SeasonContinuationSource.PRIMARY_SELECTOR, true, true)
        }
        val vm = PlayerViewModel(engine, media, series, unused(), Library(guest), unused(), Settings(), Accounts(), Input(), unused(), { testScheduler.currentTime }, { 1_000_000 + testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player", vm) }
        try {
            vm.open(PlayIntent("10")); runCurrent(); engine.ready(); runCurrent()
            val source = engine.state.value.source!!
            assertEquals(PlaybackPhase.PLAYING, vm.state.value.playback.phase)

            // The real controller publishes ENDED and emits its event back to
            // back. Exercise that ordering by emitting the event while the
            // fake controller snapshot still reports PLAYING.
            engine.events.tryEmit(PlaybackEvent.Ended(source)); runCurrent()

            assertEquals(2, engine.plays)
            assertEquals(2, vm.state.value.episode?.index)
            assertEquals("102", vm.state.value.episode?.videoId)
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun cardCinemaRequiresFocusAndOnlyEntersOnceOnFirstFrame() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine()
        val media = Media()
        val library = Library(guest)
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext, seriesId:String, contentType:String) = detail(seriesId)
            override suspend fun seasons(context:RequestContext, seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext, seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext, seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        val settings = Settings()
        val vm = PlayerViewModel(engine,media,series,unused(),library,unused(),settings,Accounts(),Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent()
            fun openCard(id: String, origin: String) {
                vm.open(PlayIntent(id, origin = NavigationOrigin(origin, null)))
                runCurrent()
                vm.feedFocus(true)
                assertFalse(vm.state.value.fullscreen)
            }
            openCard("10", "discover")
            engine.ready(); runCurrent()
            assertTrue(vm.state.value.fullscreen)
            assertTrue(vm.back())
            engine.ready(); runCurrent()
            assertFalse(vm.state.value.fullscreen)
            vm.playEpisode(Episode(2, "102"), automatic = true); runCurrent()
            engine.ready(); runCurrent()
            assertFalse(vm.state.value.fullscreen)

            openCard("20", "search")
            vm.feedFocus(false)
            engine.ready(); runCurrent()
            assertFalse(vm.state.value.fullscreen)
            openCard("30", "notifications")
            engine.ready(); runCurrent()
            assertFalse(vm.state.value.fullscreen)
            settings.preferences.update { it.copy(autoCinema = false) }
            openCard("40", "library:HISTORY")
            engine.ready(); runCurrent()
            assertFalse(vm.state.value.fullscreen)
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun supersededSelectionCannotSaveOldEpisodeUnderNewDramaOrAcceptLateEvents() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine()
        val media = Media()
        val library = Library(guest)
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext, seriesId:String, contentType:String) = detail(seriesId)
            override suspend fun seasons(context:RequestContext, seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext, seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext, seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        val vm = PlayerViewModel(engine,media,series,unused(),library,unused(),Settings(),Accounts(),Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent()
            vm.selectRecommendation(Drama("10","First"),1,false); runCurrent()
            engine.ready(); engine.seekTo(32_000); runCurrent()
            library.saving = CompletableDeferred()
            media.prepareGate = CompletableDeferred()
            vm.selectRecommendation(Drama("20","Second"),2,false); runCurrent()
            assertEquals(PlaybackPhase.PAUSED, engine.state.value.phase)
            assertTrue(vm.state.value.showCover)
            assertTrue(vm.state.value.controlsVisible)
            assertEquals("201", vm.state.value.episode?.videoId)
            assertNull(vm.state.value.engagement)
            engine.ready()
            engine.events.tryEmit(PlaybackEvent.Ended(engine.state.value.source!!))
            runCurrent()
            assertTrue(vm.state.value.preparing)
            assertNull(vm.state.value.presentationSource)
            media.prepareGate = null
            vm.selectRecommendation(Drama("30","Third"),3,false); runCurrent()
            assertEquals("301",vm.state.value.episode?.videoId)
            assertEquals(listOf("101","301"),media.leases.map { it.video })
            assertTrue(library.progress.isEmpty())
            library.saving!!.complete(Unit)
            runCurrent()
            val progress = library.progress.single().second
            assertEquals("10",progress.drama.seriesId)
            assertEquals("101",progress.videoId)
            assertEquals(32_000L,progress.positionMs)
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun renewExpiringDirectoryBeforeEofAndCancelWhenHidden() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine()
        var now = 1L
        var calls = 0
        var cancelled = false
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext, seriesId:String, contentType:String): SeriesDetail {
                calls++
                if (calls == 4) try { awaitCancellation() } finally { cancelled = true }
                return detail(seriesId)
            }
            override suspend fun seasons(context:RequestContext, seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext, seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext, seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        val settings = Settings().apply { preferences.value = AppPreferences(playback = PlaybackPreferences(prefetch = PrefetchMode.FULL)) }
        val media = Media()
        val vm = PlayerViewModel(engine,media,series,unused(),Library(guest),unused(),settings,Accounts(),Input(),unused(),{ now },{ now })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent()
            val first = Drama("10","Title")
            vm.setVisible(false)
            vm.setRecommendationCandidate(first, now, first)
            runCurrent()
            assertEquals("101", media.prefetchRequests.single().videoId)
            vm.setVisible(true)
            vm.setRecommendationCandidate(null, now, first)
            fun playNearExpiry(id: String) {
                vm.selectRecommendation(Drama(id,"Title"),now,false); runCurrent()
                engine.ready(); runCurrent()
                now += 110_000
                engine.seekTo(45_000); runCurrent()
                advanceTimeBy(2_001); runCurrent()
            }
            playNearExpiry("10")
            assertTrue(media.leases.isEmpty())
            assertEquals(2, calls)
            now += 15_000
            engine.state.value = engine.state.value.copy(phase = PlaybackPhase.ENDED)
            runCurrent()
            engine.events.tryEmit(PlaybackEvent.Ended(engine.state.value.source!!)); runCurrent()
            assertEquals("102",vm.state.value.episode?.videoId)
            assertEquals(2,calls)
            playNearExpiry("20")
            assertEquals(4,calls)
            vm.setVisible(false); runCurrent()
            assertTrue(cancelled)
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun directoryReuseAcrossEpisodeAndRecommendationRespectsExpiryAndLocks() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine()
        val media = Media()
        val calls = mutableListOf<String>()
        val gates = listOf("40", "50", "60").associateWith { CompletableDeferred<Unit>() }
        val canceled = mutableListOf<String>()
        var now = 1L
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext,seriesId:String,contentType:String):SeriesDetail {
                calls += seriesId
                try { gates[seriesId]?.await() }
                catch (e: CancellationException) { canceled += seriesId; throw e }
                val result = detail(seriesId)
                return if (seriesId == "30") result.copy(episodes = listOf(Episode(1,"301"), Episode(2,"302",locked = true))) else result
            }
            override suspend fun seasons(context:RequestContext,seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext,seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        val settings = Settings().apply { preferences.value = AppPreferences(playback = PlaybackPreferences(prefetch = PrefetchMode.FULL)) }
        val vm = PlayerViewModel(engine,media,series,unused(),Library(guest),unused(),settings,Accounts(),Input(),unused(),{ now },{ 1_000_000+now })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent()
            vm.selectRecommendation(Drama("10","First"),1,false); runCurrent()
            vm.stepEpisode(1); runCurrent()
            assertEquals("102", vm.state.value.episode?.videoId)
            vm.stepEpisode(-1); runCurrent()
            assertEquals(listOf("10"),calls)
            engine.ready(); runCurrent()
            val next = Drama("20","Next")
            vm.setRecommendationCandidate(next,1); runCurrent()
            assertEquals(ReadingMode.RANGE, media.prefetchRequests.single { it.videoId == "201" }.readingMode)
            assertEquals(ReadingMode.RANGE, media.prefetchRequests.single { it.videoId == "102" }.readingMode)
            now += 13_000
            advanceTimeBy(1_001); runCurrent()
            assertEquals(1, media.prefetchRequests.count { it.videoId == "201" })
            assertEquals(ReadingMode.SEQUENTIAL, media.prefetchRequests.last { it.videoId == "102" }.readingMode)
            vm.setRecommendationCandidate(Drama("10","First"),2,next)
            runCurrent()
            assertFalse(media.prefetchRequests.any { it.videoId == "101" })
            vm.selectRecommendation(next,2,false); runCurrent()
            assertTrue(vm.state.value.preparing)
            assertFalse(vm.state.value.showCover)
            assertTrue(vm.state.value.controlsVisible)
            assertEquals(listOf("10","20"),calls)
            assertEquals("201",vm.state.value.episode?.videoId)
            assertFalse(media.leases.any { it.video == "201" })
            engine.ready(); runCurrent()
            assertFalse(media.prefetchRequests.any { it.videoId == "101" })
            val first = media.leases.last()
            assertFalse(first.closed)
            val callsBeforeReturn = media.leases.size
            vm.selectRecommendation(Drama("10","First"),3,false); runCurrent()
            assertFalse(vm.state.value.showCover)
            assertEquals("101", vm.state.value.episode?.videoId)
            assertEquals(callsBeforeReturn, media.leases.size)
            engine.ready(); runCurrent()
            vm.selectRecommendation(next,4,false); runCurrent()
            vm.setRecommendationCandidate(null,4,next)
            engine.ready(); runCurrent()
            assertFalse(first.closed)
            advanceTimeBy(10_001); runCurrent()
            assertFalse(first.closed)
            advanceTimeBy(110_000); runCurrent()
            assertTrue(first.closed)
            now += 13_000
            advanceTimeBy(1_001); runCurrent()
            engine.state.value = engine.state.value.copy(phase = PlaybackPhase.ENDED)
            runCurrent()
            engine.events.tryEmit(PlaybackEvent.Ended(engine.state.value.source!!)); runCurrent()
            assertEquals("202",vm.state.value.episode?.videoId)
            assertFalse(vm.state.value.controlsVisible)
            engine.ready(); runCurrent()
            assertFalse(vm.state.value.controlsVisible)
            vm.revealControls(true)
            assertTrue(vm.state.value.controlsVisible)
            assertFalse(media.leases.any { it.video == "202" })
            now += 120_000
            vm.stepEpisode(-1); runCurrent()
            assertEquals(2,calls.count { it == "20" })
            vm.open(PlayIntent("30")); runCurrent()
            vm.playEpisode(vm.state.value.episodes.last()); runCurrent()
            assertEquals(2,calls.count { it == "30" })
            assertEquals(FailureKind.LOCKED,vm.state.value.failure?.kind)
            val near = Drama("70", "Near")
            val farther = Drama("80", "Farther")
            vm.setRecommendationCandidate(near, 100); runCurrent()
            vm.setRecommendationCandidate(near, 100, afterNext = farther); runCurrent()
            assertEquals(1, calls.count { it == "70" })
            assertEquals(1, calls.count { it == "80" })
            vm.setRecommendationCandidate(farther, 101, near); runCurrent()
            assertEquals(1, calls.count { it == "80" })
            val a = Drama("40","A")
            val b = Drama("50","B")
            vm.setRecommendationCandidate(a,5); runCurrent()
            vm.setRecommendationCandidate(b,6,a); runCurrent()
            vm.selectRecommendation(a,6,false); runCurrent()
            gates.getValue("40").complete(Unit); runCurrent()
            assertEquals("401", vm.state.value.episode?.videoId)
            vm.selectRecommendation(b,7,false); runCurrent()
            vm.setRecommendationCandidate(Drama("60","C"),7,b); runCurrent()
            gates.getValue("50").complete(Unit); runCurrent()
            assertEquals("501", vm.state.value.episode?.videoId)
            vm.setRecommendationCandidate(null,8,b); runCurrent()
            assertEquals(listOf("60"), canceled)
            assertEquals(listOf("40","50","60"), calls.takeLast(3))
            assertEquals(1, calls.count { it == "40" })
            assertEquals(1, calls.count { it == "50" })
            vm.closeAndFlush()
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun finalSecondsUseCachedSeasonsWithoutASeparateHintRequestAndKeepEofContinuation() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine()
        val current = SeriesSeason(Drama("10","Current",episodeCount = 2,seasonIndex = 1),true)
        val next = SeriesSeason(Drama("20","Next",episodeCount = 2,videoId = "201",seasonIndex = 2),true)
        var catalogReads = 0
        var relationshipReads = 0
        var continuationReads = 0
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext,seriesId:String,contentType:String) =
                detail(seriesId).copy(drama = if (seriesId == "10") current.drama else next.drama)
            override suspend fun seasons(context:RequestContext,seriesId:String):List<SeriesSeason> {
                catalogReads++
                return listOf(current,next)
            }
            override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? {
                relationshipReads++
                return next
            }
            override suspend fun continuation(context:RequestContext,seriesId:String):SeasonContinuation {
                continuationReads++
                return SeasonContinuation(1,next,SeasonContinuationSource.PRIMARY_SELECTOR,true,false)
            }
        }
        val vm = PlayerViewModel(engine,Media(),series,unused(),Library(guest),unused(),Settings(),Accounts(),Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent(); vm.open(PlayIntent("10",episodeIndex = 2)); runCurrent(); engine.ready(); runCurrent()
            vm.setFullscreen(true)
            for (remaining in listOf(10_000L,3_000L,1_000L)) {
                engine.state.value = engine.state.value.copy(positionMs = 60_000-remaining)
                runCurrent(); advanceTimeBy(1_000); runCurrent()
                assertEquals(1,catalogReads)
                assertEquals("The noninteractive hint must not fetch relationship metadata",0,relationshipReads)
                assertEquals(0,continuationReads)
                if (remaining == 10_000L) assertNull(playerNextSeasonHint(vm.state.value,true,true))
                else assertEquals(next,playerNextSeasonHint(vm.state.value,true,true)?.next)
            }
            val source = engine.state.value.source!!
            engine.state.value = engine.state.value.copy(phase = PlaybackPhase.ENDED)
            engine.events.tryEmit(PlaybackEvent.Ended(source)); runCurrent()
            assertEquals(1,continuationReads)
            assertEquals("20",vm.state.value.drama?.seriesId)
            assertEquals(2,engine.plays)
            vm.closeAndFlush(); runCurrent()
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    private class Discussions: EngagementRepository {
        val parent = DiscussionItem("parent","Comment","Author",createdAtMs = 0,replies = 50)
        val cursor = PageCursor.Opaque("replies","/replies","next")
        val pending = ArrayDeque<CompletableDeferred<DiscussionPage>>()
        val requests = mutableListOf<Pair<DiscussionQuery,PageCursor?>>()
        override suspend fun engagement(context:RequestContext,seriesId:String,videoId:String) = Engagement(seriesId,videoId)
        override suspend fun discussions(context:RequestContext,query:DiscussionQuery,cursor:PageCursor?):DiscussionPage {
            requests += query to cursor
            if (query.kind != DiscussionKind.REPLY) return DiscussionPage(Page(listOf(parent)),1)
            val gate = pending.removeFirst()
            return withContext(NonCancellable) { gate.await() }
        }
        override suspend fun publish(context:RequestContext,publication:DiscussionPublication):DiscussionItem = error("Not called")
        override suspend fun setDiscussionLike(context:RequestContext,itemId:String,liked:Boolean) = MutationReceipt(context,MutationAcknowledgement.SERVER_CONFIRMED)
        override suspend fun deleteDiscussion(context:RequestContext,itemId:String) = MutationReceipt(context,MutationAcknowledgement.SERVER_CONFIRMED)
    }
    private fun discussionModel(engagement: EngagementRepository): PlayerViewModel {
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext,seriesId:String,contentType:String) = detail(seriesId)
            override suspend fun seasons(context:RequestContext,seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext,seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        return PlayerViewModel(Engine(),Media(),series,unused(),Library(guest),engagement,Settings(),Accounts(),Input(),unused(),{ 0L },{ 1_000_000L })
    }

    @Test fun replyPagesSerializeAndRepeatedCursorTerminatesWithoutAButton() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engagement = Discussions(); val vm = discussionModel(engagement)
        val store = ViewModelStore().apply { put("player",vm) }
        val first = CompletableDeferred<DiscussionPage>(); val second = CompletableDeferred<DiscussionPage>()
        engagement.pending.addAll(listOf(first,second))
        try {
            runCurrent(); vm.open(PlayIntent("10")); runCurrent(); vm.showPanel(PlayerPanel.COMMENTS); runCurrent()
            vm.toggleReplies(engagement.parent); vm.loadReplies(engagement.parent); runCurrent()
            assertEquals(1,engagement.requests.count { it.first.kind == DiscussionKind.REPLY })
            assertEquals(setOf("parent"),vm.state.value.replyLoading)
            first.complete(DiscussionPage(Page(listOf(DiscussionItem("r1","First","A",createdAtMs = 0)),engagement.cursor),50)); runCurrent()
            vm.loadReplies(engagement.parent,true); vm.loadReplies(engagement.parent,true); runCurrent()
            assertEquals(2,engagement.requests.count { it.first.kind == DiscussionKind.REPLY })
            second.complete(DiscussionPage(Page(listOf(DiscussionItem("r1","First","A",createdAtMs = 0),DiscussionItem("r2","Second","B",createdAtMs = 0)),engagement.cursor),50)); runCurrent()
            assertEquals(listOf("r1","r2"),vm.state.value.replies["parent"]!!.map { it.id })
            assertNull(vm.state.value.replyCursors["parent"])
            assertTrue(vm.state.value.replyLoading.isEmpty())
            vm.loadReplies(engagement.parent,true); runCurrent()
            assertEquals(2,engagement.requests.count { it.first.kind == DiscussionKind.REPLY })
            vm.closeAndFlush(); runCurrent()
        } finally { first.complete(DiscussionPage(Page(emptyList()),0)); second.complete(DiscussionPage(Page(emptyList()),0)); store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun collapsedReplyRequestCannotOverwriteReopenedRepliesAndFailureCanRetry() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engagement = Discussions(); val vm = discussionModel(engagement)
        val store = ViewModelStore().apply { put("player",vm) }
        val stale = CompletableDeferred<DiscussionPage>(); val fresh = CompletableDeferred<DiscussionPage>(); val retry = CompletableDeferred<DiscussionPage>()
        engagement.pending.addAll(listOf(stale,fresh,retry))
        try {
            runCurrent(); vm.open(PlayIntent("10")); runCurrent(); vm.showPanel(PlayerPanel.COMMENTS); runCurrent()
            vm.toggleReplies(engagement.parent); runCurrent(); vm.toggleReplies(engagement.parent)
            assertTrue(vm.state.value.expandedReplies.isEmpty()); assertTrue(vm.state.value.replyLoading.isEmpty())
            vm.toggleReplies(engagement.parent); runCurrent()
            stale.complete(DiscussionPage(Page(listOf(DiscussionItem("stale","Stale","A",createdAtMs = 0))),1)); runCurrent()
            assertFalse(vm.state.value.replyLoaded.contains("parent")); assertEquals(setOf("parent"),vm.state.value.replyLoading)
            fresh.completeExceptionally(AppException(AppFailure(FailureKind.NETWORK,"Retry",retryable = true))); runCurrent()
            assertNotNull(vm.state.value.replyFailures["parent"]); assertTrue(vm.state.value.replyLoading.isEmpty())
            vm.loadReplies(engagement.parent); runCurrent()
            retry.complete(DiscussionPage(Page(listOf(DiscussionItem("fresh","Fresh","A",createdAtMs = 0))),1)); runCurrent()
            assertEquals(listOf("fresh"),vm.state.value.replies["parent"]!!.map { it.id }); assertTrue(vm.state.value.replyFailures.isEmpty())
            vm.closePanel(); assertTrue(vm.state.value.replyLoading.isEmpty())
            vm.closeAndFlush(); runCurrent()
        } finally { stale.complete(DiscussionPage(Page(emptyList()),0)); fresh.complete(DiscussionPage(Page(emptyList()),0)); retry.complete(DiscussionPage(Page(emptyList()),0)); store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun partialAndFullPrefetchSendExplicitMediaReadingModes() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            for ((preference,readingMode) in listOf(PrefetchMode.PARTIAL to ReadingMode.RANGE,PrefetchMode.FULL to ReadingMode.SEQUENTIAL)) {
                val engine = Engine(); val media = Media(); val settings = Settings()
                settings.preferences.value = AppPreferences(playback = PlaybackPreferences(prefetch = preference))
                val series = object: SeriesRepository {
                    override suspend fun detail(context:RequestContext,seriesId:String,contentType:String) =
                        SeriesDetail(Drama(seriesId,"Title",episodeCount = 3), (1..3).map { Episode(it,seriesId+it) })
                    override suspend fun seasons(context:RequestContext,seriesId:String) = emptyList<SeriesSeason>()
                    override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? = null
                    override suspend fun continuation(context:RequestContext,seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
                }
                val vm = PlayerViewModel(engine,media,series,unused(),Library(guest),unused(),settings,Accounts(),Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
                val store = ViewModelStore().apply { put("player",vm) }
                try {
                    runCurrent(); vm.open(PlayIntent("10")); runCurrent(); engine.ready(); runCurrent()
                    advanceTimeBy(12_000); runCurrent()
                    assertEquals(if (preference == PrefetchMode.FULL) 2 else 1, media.prefetchRequests.size)
                    assertEquals(ReadingMode.RANGE,media.prefetchRequests.first().readingMode)
                    val request = media.prefetchRequests.last()
                    assertEquals(readingMode,request.readingMode)
                    assertEquals(MediaPurpose.PREFETCH,request.purpose)
                    assertEquals("102",request.videoId)
                    vm.playEpisode(vm.state.value.episodes.last()); runCurrent(); engine.ready(); runCurrent()
                    vm.stepEpisode(-1); runCurrent(); engine.ready(); runCurrent()
                    advanceTimeBy(12_000); runCurrent()
                    assertTrue(media.prefetchRequests.any { it.videoId == "101" && it.readingMode == readingMode })
                    engine.seekTo(50_000); runCurrent(); advanceTimeBy(1000); runCurrent()
                    assertTrue(media.prefetchRequests.any { it.videoId == "103" && it.readingMode == readingMode })
                    vm.closeAndFlush(); runCurrent()
                } finally { store.clear(); runCurrent() }
            }
        } finally { Dispatchers.resetMain() }
    }

    @Test fun feedKeysPreserveHiddenControlsIgnoreRepeatsAndReversePendingEpisode() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine()
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext,seriesId:String,contentType:String) = detail(seriesId)
            override suspend fun seasons(context:RequestContext,seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext,seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        val vm = PlayerViewModel(engine,Media(),series,unused(),Library(guest),unused(),Settings(),Accounts(),Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent(); vm.open(PlayIntent("10")); runCurrent(); engine.ready(); runCurrent()
            vm.revealControls()
            assertTrue(vm.back())
            vm.handleKey(android.view.KeyEvent.KEYCODE_DPAD_RIGHT,0); runCurrent()
            assertEquals(10_000L,engine.state.value.positionMs)
            assertFalse(vm.state.value.controlsVisible)
            vm.handleKey(android.view.KeyEvent.KEYCODE_DPAD_DOWN,1); runCurrent()
            assertEquals(1,engine.plays)
            vm.handleKey(android.view.KeyEvent.KEYCODE_DPAD_DOWN,0)
            vm.handleKey(android.view.KeyEvent.KEYCODE_DPAD_UP,0); runCurrent()
            assertEquals("101",vm.state.value.episode?.videoId)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun firstInstallRecordsWatchWithLegalEmptyStatisticsRevision() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine(); val media = Media(); val accounts = Accounts(); val library = Library(guest)
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext,seriesId:String,contentType:String) = detail(seriesId)
            override suspend fun seasons(context:RequestContext,seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext,seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        val vm = PlayerViewModel(engine,media,series,unused(),library,unused(),Settings(),accounts,Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent(); vm.open(PlayIntent("10")); runCurrent(); engine.ready(); runCurrent()
            repeat(12) {
                advanceTimeBy(1_000)
                engine.state.value = engine.state.value.copy(positionMs = (it+1)*1_000L)
                runCurrent()
            }
            assertTrue(library.watches.isNotEmpty())
            assertTrue(library.watches.all { it.first == guest && it.second.revision == "" })
            assertTrue(library.watches.sumOf { it.second.segments.sumOf { segment -> segment.durationMs } } >= 10_000)
            vm.closeAndFlush(); runCurrent()
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun closingComposerRetiresAStillCreatingPhoneEditor() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val input = Input().apply { result = CompletableDeferred() }
        val vm = PlayerViewModel(Engine(),Media(),unused(),unused(),Library(guest),unused(),Settings(),Accounts(),input,unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent(); vm.showPanel(PlayerPanel.DANMAKU_COMPOSER); vm.startPhoneEditor()
            vm.closePanel(); runCurrent()
            input.result!!.complete(PhoneInputSession("late-editor",PhoneInputPurpose.DANMAKU,PhoneInputPhase.WAITING,"",null)); runCurrent()
            assertNull(vm.state.value.phoneEditor); assertEquals(listOf("late-editor"),input.canceled)
            vm.closeAndFlush(); runCurrent()
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun pauseWhilePreparingSurvivesVisibilityAndForegroundChanges() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine(); val media = Media(); val accounts = Accounts()
        val gate = CompletableDeferred<Unit>().also { media.prepareGate = it }
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext,seriesId:String,contentType:String) = detail(seriesId)
            override suspend fun seasons(context:RequestContext,seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext,seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        val vm = PlayerViewModel(engine,media,series,unused(),Library(guest),unused(),Settings(),accounts,Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent(); vm.open(PlayIntent("10")); runCurrent()
            assertTrue(vm.state.value.preparing)
            vm.togglePause(); gate.complete(Unit); runCurrent(); engine.ready(); runCurrent()
            assertFalse(engine.playIntent); assertEquals(PlaybackPhase.PAUSED,vm.state.value.playback.phase)
            vm.setVisible(false); vm.setVisible(true); vm.setForeground(false); vm.setForeground(true); runCurrent()
            assertFalse(engine.playIntent)
            vm.togglePause(); runCurrent(); assertTrue(engine.playIntent)
            vm.closeAndFlush(); runCurrent()
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun hiddenPreparationWaitsForVisibleStageBeforePlaying() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine(); val media = Media(); val accounts = Accounts()
        val gate = CompletableDeferred<Unit>().also { media.prepareGate = it }
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext,seriesId:String,contentType:String) = detail(seriesId)
            override suspend fun seasons(context:RequestContext,seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext,seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        val vm = PlayerViewModel(engine,media,series,unused(),Library(guest),unused(),Settings(),accounts,Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent(); vm.open(PlayIntent("10")); runCurrent(); vm.setVisible(false)
            gate.complete(Unit); runCurrent(); engine.ready(); runCurrent()
            assertFalse(engine.playIntent)
            vm.setVisible(true); runCurrent(); assertTrue(engine.playIntent)
            vm.closeAndFlush(); runCurrent()
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun replacementPreservesPrimaryAndOldLeaseUntilNewPresentation() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine(); val accounts = Accounts(); val media = Media(); val library = Library(guest)
        library.state.value = LibraryState(guest,listOf(LibraryEntry(Drama("10","Title 10"),favoriteAtMs = 1,likedVideos = listOf(LikedVideo("101",1,1)))))
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext,seriesId:String,contentType:String) = detail(seriesId)
            override suspend fun seasons(context:RequestContext,seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext,seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        val engagement = object: EngagementRepository {
            override suspend fun engagement(context:RequestContext,seriesId:String,videoId:String) = Engagement(seriesId,videoId)
            override suspend fun discussions(context:RequestContext,query:DiscussionQuery,cursor:PageCursor?) = DiscussionPage(Page(emptyList()),0)
            override suspend fun publish(context:RequestContext,publication:DiscussionPublication):DiscussionItem = error("Not called")
            override suspend fun setDiscussionLike(context:RequestContext,itemId:String,liked:Boolean) = MutationReceipt(context,MutationAcknowledgement.SERVER_CONFIRMED)
            override suspend fun deleteDiscussion(context:RequestContext,itemId:String) = MutationReceipt(context,MutationAcknowledgement.SERVER_CONFIRMED)
        }
        val vm = PlayerViewModel(engine,media,series,unused(),library,engagement,Settings(),accounts,Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent(); vm.open(PlayIntent("10")); runCurrent(); engine.ready(); runCurrent()
            assertEquals(1,engine.plays); val first = media.leases.single(); assertFalse(first.closed)
            assertTrue(vm.state.value.favorite); assertTrue(vm.state.value.liked)
            vm.playEpisode(Episode(2,"102")); runCurrent()
            assertEquals(2,engine.plays); assertEquals(0,engine.stops); assertFalse(first.closed)
            assertTrue(vm.state.value.favorite); assertFalse(vm.state.value.liked)
            engine.ready(); runCurrent(); assertTrue(first.closed); assertFalse(media.leases.last().closed)
            assertTrue(library.progress.all { it.first == guest })
            vm.closeAndFlush(); runCurrent(); assertTrue(media.leases.last().closed)
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }
    @Test fun accountSwitchDiscardsNonCancellableOldDirectoryBeforePlayback() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine(); val accounts = Accounts(); val media = Media(); val gate = CompletableDeferred<Unit>()
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext,seriesId:String,contentType:String):SeriesDetail = withContext(NonCancellable) { gate.await(); detail(seriesId) }
            override suspend fun seasons(context:RequestContext,seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext,seriesId:String) = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        }
        val vm = PlayerViewModel(engine,media,series,unused(),Library(guest),unused(),Settings(),accounts,Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent(); vm.open(PlayIntent("10")); runCurrent()
            accounts.state.value = AccountState(RequestContext("new-owner",1)); runCurrent()
            gate.complete(Unit); runCurrent()
            assertEquals(0,engine.plays); assertTrue(media.leases.isEmpty()); assertEquals("new-owner",vm.state.value.context.ownerId)
            vm.closeAndFlush(); runCurrent()
        } finally { store.clear(); runCurrent(); Dispatchers.resetMain() }
    }
    @Test fun eofAutoFeedRequiresPrimaryProofAndEmitsOnlyOncePerSource() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            for (source in listOf(SeasonContinuationSource.PRIMARY_SELECTOR,SeasonContinuationSource.RELATED_RELATION,SeasonContinuationSource.NO_RELATION)) {
                val engine = Engine(); val media = Media(); val accounts = Accounts()
                val series = object: SeriesRepository {
                    override suspend fun detail(context:RequestContext,seriesId:String,contentType:String) = SeriesDetail(Drama(seriesId,"Title",episodeCount = 1),listOf(Episode(1,seriesId+"1")))
                    override suspend fun seasons(context:RequestContext,seriesId:String) = emptyList<SeriesSeason>()
                    override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? = null
                    override suspend fun continuation(context:RequestContext,seriesId:String) = SeasonContinuation(1,null,source,source == SeasonContinuationSource.PRIMARY_SELECTOR,source == SeasonContinuationSource.PRIMARY_SELECTOR)
                }
                val catalog = Proxy.newProxyInstance(CatalogRepository::class.java.classLoader,arrayOf(CatalogRepository::class.java)) { _,method,_ ->
                    check(method.name == "recommendations"); CatalogPage(Page<Drama>(emptyList()))
                } as CatalogRepository
                val vm = PlayerViewModel(engine,media,series,catalog,Library(guest),unused(),Settings(),accounts,Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
                val store = ViewModelStore().apply { put("player",vm) }
                val effects = mutableListOf<PlayerEffect>()
                val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.toList(effects) }
                try {
                    runCurrent(); vm.selectRecommendation(Drama("10","Title"),7,true); runCurrent()
                    vm.setRecommendationCandidate(Drama("20","Next"),7); runCurrent(); engine.ready(); runCurrent()
                    val identity = engine.state.value.source!!
                    engine.state.value = engine.state.value.copy(phase = PlaybackPhase.ENDED)
                    engine.events.tryEmit(PlaybackEvent.Ended(identity)); engine.events.tryEmit(PlaybackEvent.Ended(identity)); runCurrent()
                    if (source == SeasonContinuationSource.PRIMARY_SELECTOR) {
                        assertEquals(1,effects.size)
                        assertEquals(7L,(effects.single() as PlayerEffect.AdvanceRecommendation).selectionRevision)
                    } else {
                        assertTrue(effects.isEmpty()); assertEquals(PlayerPanel.NONE,vm.state.value.panel)
                    }
                    vm.closeAndFlush(); runCurrent()
                } finally { collector.cancel(); store.clear(); runCurrent() }
            }
        } finally { Dispatchers.resetMain() }
    }

    @Test fun lateSeasonContinuationCannotReplaceManualSelection() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val engine = Engine(); val media = Media(); val accounts = Accounts(); val gate = CompletableDeferred<Unit>()
        val series = object: SeriesRepository {
            override suspend fun detail(context:RequestContext,seriesId:String,contentType:String) = SeriesDetail(Drama(seriesId,"Title",episodeCount = 1),listOf(Episode(1,seriesId+"1")))
            override suspend fun seasons(context:RequestContext,seriesId:String) = emptyList<SeriesSeason>()
            override suspend fun nextSeason(context:RequestContext,seriesId:String):SeriesSeason? = null
            override suspend fun continuation(context:RequestContext,seriesId:String):SeasonContinuation = withContext(NonCancellable) {
                gate.await(); SeasonContinuation(1,SeriesSeason(Drama("99","Obsolete next season"),true),SeasonContinuationSource.PRIMARY_SELECTOR,true,false)
            }
        }
        val vm = PlayerViewModel(engine,media,series,unused(),Library(guest),unused(),Settings(),accounts,Input(),unused(),{ testScheduler.currentTime },{ 1_000_000+testScheduler.currentTime })
        val store = ViewModelStore().apply { put("player",vm) }
        try {
            runCurrent(); vm.open(PlayIntent("10")); runCurrent(); engine.ready(); runCurrent()
            engine.state.value = engine.state.value.copy(phase = PlaybackPhase.ENDED)
            engine.events.tryEmit(PlaybackEvent.Ended(engine.state.value.source!!)); runCurrent()
            vm.open(PlayIntent("20")); runCurrent(); gate.complete(Unit); runCurrent()
            assertEquals("20",vm.state.value.drama?.seriesId); assertEquals(2,engine.plays)
            vm.closeAndFlush(); runCurrent()
        } finally { gate.complete(Unit); store.clear(); runCurrent(); Dispatchers.resetMain() }
    }

}
