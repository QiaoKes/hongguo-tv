package rocks.aston.hongguotv.feature.player

import androidx.lifecycle.ViewModelStore
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.playback.*

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerEndRecommendationTest {
    private inline fun <reified T> repository(crossinline call: (Method,Array<out Any?>)->Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader,arrayOf(T::class.java)) { _,method,args -> call(method,args ?: emptyArray()) } as T

    private class Lease(video: String): MediaLease {
        override val media = PreparedMedia(video,"source",video,"http://127.0.0.1/media/test.mp4","720P",listOf("720P"),"h264",1280,720,60_000,null,MediaDiagnostics())
        override fun close() {}
    }

    private inner class Rig(clock: ()->Long) {
        val accounts = MutableStateFlow(AccountState(RequestContext("",0)))
        val snapshot = MutableStateFlow(PlaybackSnapshot(null))
        val events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 16)
        val navigation = mutableListOf<PlayIntent>()
        val rows = listOf(Drama("related-first","First related"),Drama("related-second","Second related"))
        var continuation = SeasonContinuation(1,null,SeasonContinuationSource.PRIMARY_SELECTOR,true,true)
        var sequence = 0L
        var controllerPlays = 0
        var continuationCalls = 0
        var episodeTotal = 1
        var continuationGate: CompletableDeferred<Unit>? = null
        var dramaStatus: String? = null
        var followed = false
        var followingUpdate = false
        var followCalls = 0
        var reservationCalls = 0
        var followConfirmed = true
        var reservationConfirmed = true
        var followFailure: AppFailure? = null
        var reservationFailure: AppFailure? = null
        var followGate: CompletableDeferred<Unit>? = null
        var reservationGate: CompletableDeferred<Unit>? = null
        val mutations = mutableListOf<Triple<RequestContext,String,Boolean>>()
        val controller = repository<PlaybackController> { method,args -> when(method.name) {
            "getState" -> snapshot
            "getEvents" -> events
            "play" -> {
                val identity = args[0] as PlaybackIdentity; val media = args[1] as PreparedMedia
                controllerPlays++
                snapshot.value = PlaybackSnapshot(identity,PlaybackSourceIdentity(identity,++sequence,media.id),PlaybackPhase.PREPARING,durationMs = 60_000)
                Unit
            }
            "pause" -> { if (snapshot.value.phase != PlaybackPhase.ENDED) snapshot.value = snapshot.value.copy(phase = PlaybackPhase.PAUSED); Unit }
            "resume" -> { if (snapshot.value.phase != PlaybackPhase.ENDED) snapshot.value = snapshot.value.copy(phase = PlaybackPhase.PLAYING); Unit }
            "stop", "close" -> { snapshot.value = PlaybackSnapshot(null); Unit }
            else -> Unit
        } }
        val libraryState = MutableStateFlow(LibraryState(accounts.value.context))
        private val preferences = MutableStateFlow(AppPreferences(playback = PlaybackPreferences(prefetch = PrefetchMode.DISABLED)))
        private val library = object: LibraryRepository by repository<LibraryRepository>({ method,args -> when(method.name) {
            "getState" -> libraryState
            "observeStatistics" -> flowOf(WatchStatistics(args[0] as RequestContext,"",0,null,emptyList()))
            "progress" -> null
            "saveProgress" -> MutationReceipt(args[0] as RequestContext,MutationAcknowledgement.LOCAL_COMMITTED)
            "recordWatch" -> Unit
            else -> error("Unexpected library ${method.name}")
        } }) {
            override suspend fun setFollow(context: RequestContext,drama: Drama,followed: Boolean): FollowState {
                followCalls++; mutations += Triple(context,drama.seriesId,followed)
                followGate?.let { withContext(NonCancellable) { it.await() } }
                followFailure?.let { throw AppException(it) }
                return FollowState(drama.seriesId,followConfirmed)
            }
            override suspend fun setReservation(context: RequestContext,drama: Drama,reserved: Boolean): ReservationState {
                reservationCalls++; mutations += Triple(context,drama.seriesId,reserved)
                reservationGate?.let { withContext(NonCancellable) { it.await() } }
                reservationFailure?.let { throw AppException(it) }
                return ReservationState(drama.seriesId,drama.reservationId,reservationConfirmed)
            }
        }
        val vm = PlayerViewModel(controller,
            repository<MediaRepository> { method,args -> when(method.name) {
                "prepare" -> Lease((args[0] as MediaRequest).videoId)
                else -> error("Unexpected media ${method.name}")
            } },
            object: SeriesRepository {
                override suspend fun detail(context: RequestContext,seriesId: String,contentType: String) =
                    SeriesDetail(Drama(seriesId,"Title $seriesId",episodeCount = episodeTotal,seriesStatus = dramaStatus,
                        followed = followed,followingUpdate = followingUpdate),(1..episodeTotal).map { Episode(it,"$seriesId-$it") },related = rows)
                override suspend fun seasons(context: RequestContext,seriesId: String) = emptyList<SeriesSeason>()
                override suspend fun nextSeason(context: RequestContext,seriesId: String): SeriesSeason? = null
                override suspend fun continuation(context: RequestContext,seriesId: String): SeasonContinuation {
                    continuationCalls++
                    continuationGate?.let { withContext(NonCancellable) { it.await() } }
                    return continuation
                }
            },
            // A fresh recommendation-feed request is an error: the original offer uses detail.related.
            repository<CatalogRepository> { method,_ -> error("Unexpected catalog ${method.name}") },
            library,
            repository<EngagementRepository> { method,args -> when(method.name) {
                "engagement" -> Engagement(args[1] as String,args[2] as String)
                else -> error("Unexpected engagement ${method.name}")
            } },
            repository<SettingsRepository> { method,_ -> when(method.name) {
                "getPreferences" -> preferences
                "getSearchHistory" -> MutableStateFlow(emptyList<String>())
                else -> error("Unexpected settings ${method.name}")
            } },
            repository<AccountRepository> { method,_ -> when(method.name) {
                "getState" -> accounts
                else -> error("Unexpected account ${method.name}")
            } },
            repository<PhoneInputRepository> { method,_ -> when(method.name) {
                "getState" -> MutableStateFlow(PhoneInputState())
                "getSubmissions" -> emptyFlow<PhoneInputSubmission>()
                else -> error("Unexpected phone ${method.name}")
            } },
            repository<RuleUpdateRepository> { method,_ -> error("Unexpected rule ${method.name}") },
            repository<Navigator> { method,args -> when(method.name) {
                "play" -> { navigation += args[0] as PlayIntent; Unit }
                else -> error("Unexpected navigation ${method.name}")
            } },clock,{ 1_000_000+clock() })
        val store = ViewModelStore().apply { put("player",vm) }
        fun ready() {
            snapshot.value = snapshot.value.copy(phase = PlaybackPhase.PLAYING,firstFrameReady = true)
            events.tryEmit(PlaybackEvent.PresentationReady(snapshot.value.source!!,1280,720))
        }
        fun ended(): PlaybackSourceIdentity {
            snapshot.value = snapshot.value.copy(phase = PlaybackPhase.ENDED)
            return snapshot.value.source!!.also { events.tryEmit(PlaybackEvent.Ended(it)) }
        }
        fun login() {
            accounts.value = AccountState(RequestContext("user",1),profile = AccountProfile("user","Viewer"))
            libraryState.value = LibraryState(accounts.value.context)
        }
        fun upcoming(reservationId: String? = "reservation",reserved: Boolean = false) {
            continuation = SeasonContinuation(1,SeriesSeason(Drama("next","Next season",upcoming = true,
                reservationId = reservationId,reserved = reserved),false,"第2季"),SeasonContinuationSource.PRIMARY_SELECTOR,true,false)
        }
    }

    private fun scenario(block: suspend TestScope.(Rig)->Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val rig = Rig { testScheduler.currentTime }
        try { runCurrent(); block(rig) }
        finally {
            rig.continuationGate?.complete(Unit)
            rig.followGate?.complete(Unit); rig.reservationGate?.complete(Unit)
            rig.vm.closeAndFlush(); rig.store.clear(); runCurrent(); Dispatchers.resetMain()
        }
    }
    private fun TestScope.openOffer(rig: Rig): PlaybackSourceIdentity {
        rig.vm.open(PlayIntent("current")); runCurrent(); rig.ready(); runCurrent()
        rig.vm.feedFocus(true)
        val source = rig.ended(); runCurrent()
        assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
        assertEquals(rig.rows,rig.vm.state.value.endRecommendations)
        return source
    }
    private fun TestScope.startCountdown(rig: Rig,source: PlaybackSourceIdentity) {
        rig.vm.endRecommendationFocusChanged(source,true)
        rig.vm.endRecommendationsReady(source); runCurrent()
    }
    private fun TestScope.completeSource(rig: Rig): PlaybackSourceIdentity {
        rig.vm.open(PlayIntent("current")); runCurrent(); rig.ready(); runCurrent(); rig.vm.feedFocus(true)
        return rig.ended().also { runCurrent() }
    }

    @Test fun relatedItemsExcludeInvalidUnavailableAndDuplicateRowsBeforeTheTwentyItemLimit() {
        val rows = listOf(Drama("current","Current"),Drama("","Empty ID"),Drama("blank",""),
            Drama("upcoming","Upcoming",upcoming = true),Drama("offline","Offline",playable = false),
            Drama("first","First",playable = true),Drama("first","Duplicate")) +
            (1..30).map { Drama("item-$it","Item $it") }
        val result = endRecommendationItems(rows,"current")
        assertEquals(20,result.size)
        assertEquals("first",result.first().seriesId)
        assertEquals("item-19",result.last().seriesId)
        assertEquals(20,result.map { it.seriesId }.toSet().size)
    }

    @Test fun waitsForActualCoverAndFirstFocusThenAutoplaysOnceAtThirtySeconds() = scenario { rig ->
        val source = openOffer(rig)
        advanceTimeBy(60_000); runCurrent()
        assertNull(rig.vm.state.value.endRecommendationCountdownSeconds)
        assertTrue(rig.navigation.isEmpty())
        startCountdown(rig,source)
        rig.vm.endRecommendationsReady(source); runCurrent()
        assertEquals(30,rig.vm.state.value.endRecommendationCountdownSeconds)
        advanceTimeBy(29_999); runCurrent()
        assertEquals(1,rig.vm.state.value.endRecommendationCountdownSeconds)
        assertTrue(rig.navigation.isEmpty())
        advanceTimeBy(1); runCurrent()
        assertEquals(listOf("related-first"),rig.navigation.map { it.seriesId })
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        assertNull(rig.vm.state.value.endRecommendationCountdownSeconds)
        rig.events.tryEmit(PlaybackEvent.Ended(source)); rig.vm.endRecommendationsReady(source)
        advanceTimeBy(31_000); runCurrent()
        assertEquals(1,rig.navigation.size)
    }

    @Test fun inputPermanentlyCancelsAutoplayButManualChoiceStillUsesTheOfferedItem() = scenario { rig ->
        val source = openOffer(rig); startCountdown(rig,source)
        advanceTimeBy(7_000); runCurrent()
        rig.vm.cancelEndRecommendationCountdown(source)
        rig.vm.endRecommendationsReady(source)
        advanceTimeBy(40_000); runCurrent()
        assertTrue(rig.navigation.isEmpty())
        assertNull(rig.vm.state.value.endRecommendationCountdownSeconds)
        rig.vm.chooseEndRecommendation(Drama("not-offered","No"))
        assertTrue(rig.navigation.isEmpty())
        rig.vm.chooseEndRecommendation(rig.rows.last())
        assertEquals(listOf("related-second"),rig.navigation.map { it.seriesId })
    }

    @Test fun movingFocusAwayAndBackDoesNotRearmTheCountdown() = scenario { rig ->
        val source = openOffer(rig); startCountdown(rig,source)
        rig.vm.endRecommendationFocusChanged(source,false)
        rig.vm.endRecommendationFocusChanged(source,true)
        rig.vm.endRecommendationsReady(source)
        advanceTimeBy(31_000); runCurrent()
        assertTrue(rig.navigation.isEmpty())
        assertNull(rig.vm.state.value.endRecommendationCountdownSeconds)
    }

    @Test fun backgroundAndPageLeaveDiscardTheOfferAndDoNotResumeIt() = scenario { rig ->
        for (leave in listOf<(Boolean)->Unit>(rig.vm::setForeground,rig.vm::setVisible)) {
            val source = openOffer(rig); startCountdown(rig,source)
            leave(false); leave(true)
            rig.vm.endRecommendationsReady(source)
            advanceTimeBy(31_000); runCurrent()
            assertTrue(rig.navigation.isEmpty())
            assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
            assertNull(rig.vm.state.value.endRecommendationCountdownSeconds)
        }
    }

    @Test fun staleReadyAndCancelCallbacksCannotControlAnotherCompletedSource() = scenario { rig ->
        val old = openOffer(rig); startCountdown(rig,old)
        val replacement = openOffer(rig)
        rig.vm.endRecommendationFocusChanged(old,true); rig.vm.endRecommendationsReady(old)
        advanceTimeBy(31_000); runCurrent()
        assertTrue(rig.navigation.isEmpty())
        startCountdown(rig,replacement)
        rig.vm.cancelEndRecommendationCountdown(old)
        rig.vm.endRecommendationFocusChanged(old,false)
        advanceTimeBy(30_000); runCurrent()
        assertEquals(listOf("related-first"),rig.navigation.map { it.seriesId })
    }

    @Test fun accountReplacementAndBackCancelWithoutNewPlayback() = scenario { rig ->
        val old = openOffer(rig); startCountdown(rig,old)
        rig.vm.back()
        advanceTimeBy(31_000); runCurrent()
        assertTrue(rig.navigation.isEmpty())
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        val source = openOffer(rig); startCountdown(rig,source)
        rig.accounts.value = AccountState(RequestContext("other",1)); runCurrent()
        rig.vm.endRecommendationsReady(source)
        advanceTimeBy(31_000); runCurrent()
        assertTrue(rig.navigation.isEmpty())
        assertEquals("other",rig.vm.state.value.context.ownerId)
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
    }

    @Test fun fallbackSeasonEvidenceAllowsManualChoiceWithoutAutoplay() = scenario { rig ->
        for (evidence in listOf(SeasonContinuationSource.NO_RELATION,SeasonContinuationSource.RELATED_RELATION)) {
            rig.continuation = SeasonContinuation(1,null,evidence,false,false)
            val source = openOffer(rig); startCountdown(rig,source)
            advanceTimeBy(31_000); runCurrent()
            assertNull(rig.vm.state.value.endRecommendationCountdownSeconds)
            val before = rig.navigation.size
            rig.vm.chooseEndRecommendation(rig.rows.first())
            assertEquals(before+1,rig.navigation.size)
        }
    }

    @Test fun offerWaitsForTheRealFeedFocusAndForOtherPanelsToClose() = scenario { rig ->
        rig.vm.open(PlayIntent("current")); runCurrent(); rig.ready(); runCurrent()
        rig.vm.showPanel(PlayerPanel.QUALITY)
        val source = rig.ended(); runCurrent()
        assertEquals(PlayerPanel.QUALITY,rig.vm.state.value.panel)
        rig.vm.closePanel()
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        advanceTimeBy(31_000); runCurrent()
        assertTrue(rig.navigation.isEmpty())
        rig.vm.feedFocus(true)
        assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
        startCountdown(rig,source)
        assertEquals(30,rig.vm.state.value.endRecommendationCountdownSeconds)
        rig.vm.back(); rig.vm.feedFocus(false); rig.vm.feedFocus(true)
        advanceTimeBy(31_000); runCurrent()
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        assertTrue(rig.navigation.isEmpty())
    }

    @Test fun eofWhileBackgroundedDefersContinuationUntilThePageIsVisibleAndForeground() = scenario { rig ->
        rig.vm.open(PlayIntent("current")); runCurrent(); rig.ready(); runCurrent(); rig.vm.feedFocus(true)
        rig.vm.setForeground(false); rig.vm.setVisible(false)
        rig.ended(); runCurrent()
        assertEquals(0,rig.continuationCalls)
        rig.vm.setForeground(true); runCurrent()
        assertEquals(0,rig.continuationCalls)
        rig.vm.setVisible(true); runCurrent()
        assertEquals(1,rig.continuationCalls)
        assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
        rig.vm.setForeground(false); rig.vm.setForeground(true); runCurrent()
        assertEquals(1,rig.continuationCalls)
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        assertTrue(rig.navigation.isEmpty())
    }

    @Test fun aCoveredWindowCannotPresentEvenIfTheFeedStillReportsFocus() = scenario { rig ->
        rig.vm.open(PlayIntent("current")); runCurrent(); rig.ready(); runCurrent()
        rig.vm.feedFocus(true); rig.vm.playbackWindowFocus(false)
        rig.ended(); runCurrent()
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        advanceTimeBy(31_000); runCurrent()
        assertTrue(rig.navigation.isEmpty())
        rig.vm.playbackWindowFocus(true)
        assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
        assertNull(rig.vm.state.value.endRecommendationCountdownSeconds)
    }

    @Test fun canceledInFlightContinuationSettlesBeforeOneForegroundRetry() = scenario { rig ->
        rig.continuationGate = CompletableDeferred()
        rig.vm.open(PlayIntent("current")); runCurrent(); rig.ready(); runCurrent(); rig.vm.feedFocus(true)
        rig.ended(); runCurrent()
        assertEquals(1,rig.continuationCalls)
        rig.vm.setForeground(false); rig.vm.setForeground(true); runCurrent()
        assertEquals(1,rig.continuationCalls)
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        rig.continuationGate!!.complete(Unit); runCurrent()
        assertEquals(2,rig.continuationCalls)
        assertEquals(1,rig.controllerPlays)
        assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
        advanceTimeBy(31_000); runCurrent()
        assertTrue(rig.navigation.isEmpty())
        assertNull(rig.vm.state.value.endRecommendationCountdownSeconds)
    }

    @Test fun hiddenEpisodeBoundaryDoesNotOpenTheNextEpisodeUntilReturn() = scenario { rig ->
        rig.episodeTotal = 2
        rig.vm.open(PlayIntent("current")); runCurrent(); rig.ready(); runCurrent()
        rig.vm.setVisible(false); rig.ended(); runCurrent()
        assertEquals(1,rig.controllerPlays)
        assertEquals(0,rig.continuationCalls)
        rig.vm.setVisible(true); runCurrent()
        assertEquals(2,rig.controllerPlays)
        assertEquals(2,rig.vm.state.value.episode?.index)
        assertEquals(0,rig.continuationCalls)
        rig.vm.setVisible(false); rig.vm.setVisible(true); runCurrent()
        assertEquals(2,rig.controllerPlays)
    }

    @Test fun recommendationFeedDoesNotShowTheDedicatedPlayerEndSheet() = scenario { rig ->
        rig.vm.selectRecommendation(Drama("current","Current"),7,true)
        runCurrent(); rig.ready(); runCurrent(); rig.vm.feedFocus(true)
        rig.ended(); runCurrent()
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        assertTrue(rig.vm.state.value.endRecommendations.isEmpty())
        assertTrue(rig.navigation.isEmpty())
    }

    @Test fun lateContinuationCannotOfferForAnAccountOrPlaybackThatHasBeenReplaced() = scenario { rig ->
        rig.continuationGate = CompletableDeferred()
        rig.vm.open(PlayIntent("current")); runCurrent(); rig.ready(); runCurrent()
        val old = rig.ended(); runCurrent()
        rig.vm.open(PlayIntent("replacement")); runCurrent(); rig.ready(); runCurrent()
        rig.continuationGate!!.complete(Unit); runCurrent()
        rig.vm.endRecommendationFocusChanged(old,true); rig.vm.endRecommendationsReady(old)
        advanceTimeBy(31_000); runCurrent()
        assertEquals("replacement",rig.vm.state.value.drama?.seriesId)
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        assertTrue(rig.navigation.isEmpty())
    }

    @Test fun followEligibilityUsesTheOriginalOngoingStatusAndExistingFollowFlags() {
        for (status in listOf("0","ongoing","serial","updating","连载","更新中"))
            assertTrue(status,endFollowEligible(Drama("current","Title",seriesStatus = status)))
        for (status in listOf(null,"","1","ended","finished","complete","已完结","已结束","unknown"))
            assertFalse(status,endFollowEligible(Drama("current","Title",seriesStatus = status)))
        assertFalse(endFollowEligible(Drama("current","Title",seriesStatus = "0",followed = true)))
        assertFalse(endFollowEligible(Drama("current","Title",seriesStatus = "0",followingUpdate = true)))
    }

    @Test fun authenticatedOngoingSeriesOffersFollowBeforeRelatedAndConfirmsExactlyOnce() = scenario { rig ->
        rig.login(); runCurrent(); rig.dramaStatus = "0"
        val source = completeSource(rig)
        assertEquals(PlayerEndPromptKind.FOLLOW,rig.vm.state.value.endPrompt?.kind)
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        rig.followGate = CompletableDeferred()
        rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.FOLLOW)
        rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.FOLLOW); runCurrent()
        assertTrue(rig.vm.state.value.endPrompt!!.busy)
        assertEquals(1,rig.followCalls)
        rig.followGate!!.complete(Unit); runCurrent()
        assertNull(rig.vm.state.value.endPrompt)
        assertTrue(rig.vm.state.value.drama!!.followed)
        assertTrue(rig.vm.state.value.drama!!.followingUpdate)
        assertEquals("已加入追更",rig.vm.state.value.notice?.message)
        assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
        assertEquals(listOf(Triple(rig.accounts.value.context,"current",true)),rig.mutations)
        startCountdown(rig,source); advanceTimeBy(30_000); runCurrent()
        assertEquals(listOf("related-first"),rig.navigation.map { it.seriesId })
    }

    @Test fun confirmationWaitsForOtherPanelsButDoesNotRequireTheFeedToHaveFocus() = scenario { rig ->
        rig.login(); runCurrent(); rig.dramaStatus = "0"
        rig.vm.open(PlayIntent("current")); runCurrent(); rig.ready(); runCurrent()
        rig.vm.showPanel(PlayerPanel.QUALITY)
        val source = rig.ended(); runCurrent()
        assertNull(rig.vm.state.value.endPrompt)
        assertEquals(PlayerPanel.QUALITY,rig.vm.state.value.panel)
        rig.vm.closePanel()
        assertEquals(PlayerEndPromptKind.FOLLOW,rig.vm.state.value.endPrompt?.kind)
        rig.vm.dismissEndPrompt(source,PlayerEndPromptKind.FOLLOW)
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        rig.vm.feedFocus(true)
        assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
    }

    @Test fun reservationThenFollowThenRelatedRetainsTheOriginalConfirmationOrder() = scenario { rig ->
        rig.login(); runCurrent(); rig.dramaStatus = "连载"; rig.upcoming()
        val source = completeSource(rig)
        val reservation = rig.vm.state.value.endPrompt!!
        assertEquals(PlayerEndPromptKind.RESERVATION,reservation.kind)
        assertEquals("第2季",reservation.seasonLabel)
        rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.RESERVATION); runCurrent()
        assertTrue(rig.vm.state.value.nextSeasonHint!!.drama.reserved)
        assertEquals("已预约第2季",rig.vm.state.value.notice?.message)
        assertEquals(PlayerEndPromptKind.FOLLOW,rig.vm.state.value.endPrompt?.kind)
        rig.vm.dismissEndPrompt(source,PlayerEndPromptKind.FOLLOW)
        assertNull(rig.vm.state.value.endPrompt)
        assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
        assertEquals(1,rig.reservationCalls)
        assertEquals(0,rig.followCalls)
        assertEquals(listOf(Triple(rig.accounts.value.context,"next",true)),rig.mutations)
    }

    @Test fun upcomingSuccessorTakesPriorityOverAConflictingPlayableFlag() = scenario { rig ->
        rig.login(); runCurrent(); rig.upcoming()
        rig.continuation = rig.continuation.copy(next = rig.continuation.next!!.copy(playable = true))
        completeSource(rig)
        assertEquals(1,rig.controllerPlays)
        assertEquals("current",rig.vm.state.value.drama?.seriesId)
        assertEquals(PlayerEndPromptKind.RESERVATION,rig.vm.state.value.endPrompt?.kind)
    }

    @Test fun guestMissingProfileAlreadyFollowedAndFinishedSeriesDoNotOfferFollow() = scenario { rig ->
        data class Case(val authenticated: Boolean,val profile: Boolean = true,val status: String? = "0",
                        val followed: Boolean = false,val following: Boolean = false,val local: Boolean = false)
        val cases = listOf(Case(false),Case(true,profile = false),Case(true,followed = true),
            Case(true,following = true),Case(true,local = true),Case(true,status = "1"),Case(true,status = null))
        for (case in cases) {
            if (case.authenticated) rig.login() else rig.accounts.value = AccountState(RequestContext("",0))
            if (!case.profile) rig.accounts.value = rig.accounts.value.copy(profile = null)
            runCurrent()
            rig.dramaStatus = case.status; rig.followed = case.followed; rig.followingUpdate = case.following
            rig.libraryState.value = LibraryState(rig.accounts.value.context,if (case.local)
                listOf(LibraryEntry(Drama("current","Title",followed = true))) else emptyList())
            runCurrent(); completeSource(rig)
            assertNull(case.toString(),rig.vm.state.value.endPrompt)
            assertEquals(case.toString(),PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
        }
        assertEquals(0,rig.followCalls)
    }

    @Test fun reservationRequiresLoginUpcomingIdAndAnUnreservedSuccessor() = scenario { rig ->
        data class Case(val authenticated: Boolean,val id: String? = "reservation",val reserved: Boolean = false)
        for (case in listOf(Case(false),Case(true,id = null),Case(true,id = ""),Case(true,reserved = true))) {
            if (case.authenticated) rig.login() else rig.accounts.value = AccountState(RequestContext("",0))
            runCurrent(); rig.upcoming(case.id,case.reserved); completeSource(rig)
            assertNull(case.toString(),rig.vm.state.value.endPrompt)
            assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
        }
        rig.login(); runCurrent()
        rig.continuation = rig.continuation.copy(next = SeriesSeason(Drama("next","Unavailable"),false,"第2季"))
        completeSource(rig)
        assertNull(rig.vm.state.value.endPrompt)
        assertEquals(0,rig.reservationCalls)
    }

    @Test fun unavailableNextSeasonKeepsItsExistingOperationFeedbackOnlyForTheToastLifetime() = scenario { rig ->
        rig.upcoming(); completeSource(rig)
        assertEquals("本季已播放完，第2季待上线。登录后可在“选集 → 系列剧”预约",rig.vm.state.value.notice?.message)
        advanceTimeBy(3_199); runCurrent(); assertNotNull(rig.vm.state.value.notice)
        advanceTimeBy(1); runCurrent(); assertNull(rig.vm.state.value.notice)
        rig.login(); runCurrent(); rig.upcoming(reserved = true); completeSource(rig)
        assertEquals("您已预约第2季，敬请期待",rig.vm.state.value.notice?.message)
        rig.upcoming(reservationId = null); completeSource(rig)
        assertEquals("本季已播放完，下一季待上线，尚未开放预约",rig.vm.state.value.notice?.message)
    }

    @Test fun followFailureStaysInThePromptAndAllowsRetryWithoutAdvancing() = scenario { rig ->
        rig.login(); runCurrent(); rig.dramaStatus = "0"
        val source = completeSource(rig)
        rig.followConfirmed = false
        rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.FOLLOW); runCurrent()
        assertNotNull(rig.vm.state.value.endPrompt?.failure)
        assertFalse(rig.vm.state.value.endPrompt!!.busy)
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        assertFalse(rig.vm.state.value.drama!!.followed)
        rig.followConfirmed = true
        rig.followFailure = AppFailure(FailureKind.NETWORK,"Offline",retryable = true)
        rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.FOLLOW); runCurrent()
        assertEquals(FailureKind.NETWORK,rig.vm.state.value.endPrompt?.failure?.kind)
        rig.followFailure = null
        rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.FOLLOW); runCurrent()
        assertEquals(3,rig.followCalls)
        assertNull(rig.vm.state.value.endPrompt)
        assertTrue(rig.vm.state.value.drama!!.followed)
        assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
    }

    @Test fun failedReservationCanRetryOrCancelAndContinueToRelated() = scenario { rig ->
        rig.login(); runCurrent(); rig.upcoming()
        val source = completeSource(rig)
        rig.reservationConfirmed = false
        rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.RESERVATION); runCurrent()
        assertNotNull(rig.vm.state.value.endPrompt?.failure)
        assertFalse(rig.vm.state.value.nextSeasonHint!!.drama.reserved)
        rig.reservationConfirmed = true
        rig.reservationFailure = AppFailure(FailureKind.NETWORK,"Offline",retryable = true)
        rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.RESERVATION); runCurrent()
        assertEquals(FailureKind.NETWORK,rig.vm.state.value.endPrompt?.failure?.kind)
        rig.vm.dismissEndPrompt(source,PlayerEndPromptKind.RESERVATION)
        assertNull(rig.vm.state.value.endPrompt)
        assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
        assertEquals(2,rig.reservationCalls)
        assertFalse(rig.vm.state.value.nextSeasonHint!!.drama.reserved)
    }

    @Test fun cancelingBusyReservationMakesItsLateResponseUnableToDismissTheFollowingPrompt() = scenario { rig ->
        rig.login(); runCurrent(); rig.dramaStatus = "0"; rig.upcoming()
        val source = completeSource(rig)
        rig.reservationGate = CompletableDeferred()
        rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.RESERVATION); runCurrent()
        rig.vm.dismissEndPrompt(source,PlayerEndPromptKind.RESERVATION)
        assertEquals(PlayerEndPromptKind.FOLLOW,rig.vm.state.value.endPrompt?.kind)
        rig.reservationGate!!.complete(Unit); runCurrent()
        rig.vm.dismissEndPrompt(source,PlayerEndPromptKind.RESERVATION)
        rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.RESERVATION)
        assertEquals(PlayerEndPromptKind.FOLLOW,rig.vm.state.value.endPrompt?.kind)
        assertFalse(rig.vm.state.value.nextSeasonHint!!.drama.reserved)
        assertEquals(1,rig.reservationCalls)
        rig.vm.back()
        assertEquals(PlayerPanel.END_RECOMMENDATIONS,rig.vm.state.value.panel)
        assertEquals(0,rig.followCalls)
    }

    @Test fun lateFollowResponseCannotMutateOrReopenAfterBackgroundPageAccountOrSourceChange() {
        for (change in listOf("background","page","account","source")) scenario { rig ->
            rig.login(); runCurrent(); rig.dramaStatus = "0"
            val source = completeSource(rig)
            rig.followGate = CompletableDeferred()
            rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.FOLLOW); runCurrent()
            when (change) {
                "background" -> { rig.vm.setForeground(false); rig.vm.setForeground(true) }
                "page" -> { rig.vm.setVisible(false); rig.vm.setVisible(true) }
                "account" -> rig.accounts.value = AccountState(RequestContext("other",2),profile = AccountProfile("other","Other"))
                "source" -> rig.vm.open(PlayIntent("replacement"))
            }
            runCurrent(); rig.followGate!!.complete(Unit); runCurrent()
            rig.vm.confirmEndPrompt(source,PlayerEndPromptKind.FOLLOW)
            rig.vm.dismissEndPrompt(source,PlayerEndPromptKind.FOLLOW)
            advanceTimeBy(31_000); runCurrent()
            assertNull(change,rig.vm.state.value.endPrompt)
            assertEquals(change,PlayerPanel.NONE,rig.vm.state.value.panel)
            assertFalse(change,rig.vm.state.value.drama?.followed == true)
            assertTrue(change,rig.navigation.isEmpty())
            assertEquals(change,1,rig.followCalls)
        }
    }

    @Test fun reservationRemainsAvailableInTheRecommendationFeedButFollowAndRelatedDoNot() = scenario { rig ->
        rig.login(); runCurrent(); rig.dramaStatus = "0"; rig.upcoming()
        rig.vm.selectRecommendation(Drama("current","Current"),7,true)
        runCurrent(); rig.ready(); runCurrent(); rig.vm.feedFocus(true)
        val source = rig.ended(); runCurrent()
        assertEquals(PlayerEndPromptKind.RESERVATION,rig.vm.state.value.endPrompt?.kind)
        rig.vm.dismissEndPrompt(source,PlayerEndPromptKind.RESERVATION)
        assertNull(rig.vm.state.value.endPrompt)
        assertEquals(PlayerPanel.NONE,rig.vm.state.value.panel)
        assertTrue(rig.vm.state.value.endRecommendations.isEmpty())
        assertEquals(0,rig.followCalls)
    }
}
