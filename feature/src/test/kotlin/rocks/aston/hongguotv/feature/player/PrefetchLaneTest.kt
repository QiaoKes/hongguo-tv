package rocks.aston.hongguotv.feature.player

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

@OptIn(ExperimentalCoroutinesApi::class)
class PrefetchLaneTest {
    @Test fun firstBlocksTransferWhileFullDownloadIsPending() = runTest {
        val lane = PrefetchLane(backgroundScope, Repository {
            if (it.readingMode == ReadingMode.SEQUENTIAL) awaitCancellation()
            Lease(it.videoId)
        }, { _, _ -> }, {}, { testScheduler.currentTime })
        lane.warmEpisodes(request("next"), request("previous"), true)
        lane.offer(request("next", ReadingMode.SEQUENTIAL), PrefetchLane.Priority.EPISODE)
        runCurrent()
        for (id in listOf("next", "previous")) {
            val lease = lane.claim(request(id, ReadingMode.AUTO))
            assertEquals(id, lease?.media?.videoId)
            lease?.close()
        }
        assertEquals(0L, testScheduler.currentTime)
        lane.clearAndJoin()
    }
    @Test fun focusedEpisodeTakesPriorityAndFeedResumes() = runTest {
        val requests = mutableListOf<String>()
        val lane = PrefetchLane(backgroundScope, Repository {
            requests += it.videoId
            if (requests.size == 1) awaitCancellation()
            Lease(it.videoId)
        }, { _, _ -> }, {}, { testScheduler.currentTime })
        lane.offer(request("feed"), PrefetchLane.Priority.RECOMMENDATION)
        runCurrent()
        lane.focus(request("selected"))
        runCurrent()
        assertEquals(listOf("feed","selected","feed"), requests)
        lane.focus(null)
        val selected = lane.claim(request("selected", ReadingMode.AUTO))
        assertNotNull(selected)
        selected?.close()
        lane.clearEpisode()
        assertTrue(lane.hasReadyCandidate(request("feed")))
        lane.clear()
    }
    private class Lease(val key: String): MediaLease {
        var closed = false
        override val media = PreparedMedia(key,"s",key,"http://127.0.0.1/media/$key","720P",listOf("720P"),"h264",1280,720,60_000,null,MediaDiagnostics())
        override fun close() { closed = true }
    }
    private class Repository(private val work: suspend (MediaRequest)->MediaLease): MediaRepository {
        override val cacheState = MutableStateFlow(MediaCacheState(0,0,0))
        override suspend fun prepare(request: MediaRequest) = work(request)
        override suspend fun prefetch(request: MediaRequest) = work(request)
        override suspend fun clearCache() {}
        override suspend fun close() {}
    }
    private fun request(video: String,mode: ReadingMode = ReadingMode.RANGE,owner: String = "a") = MediaRequest(RequestContext(owner,1),"s",video,readingMode = mode,purpose = MediaPurpose.PREFETCH)

    @Test fun clearingAnImmediateCacheHitReleasesItsLease() = runTest {
        val lease = Lease("hit")
        val lane = PrefetchLane(backgroundScope + UnconfinedTestDispatcher(testScheduler),
            Repository { lease }, { _, _ -> }, {}, { testScheduler.currentTime })
        lane.offer(request("hit"), PrefetchLane.Priority.RECOMMENDATION)
        lane.clear()
        assertTrue(lease.closed)
    }

    @Test fun replacingBeforeFirstDispatchReleasesTheLane() = runTest {
        val started = mutableListOf<String>()
        val lane = PrefetchLane(backgroundScope, Repository {
            started += it.videoId
            Lease(it.videoId)
        }, { _, _ -> }, {}, { testScheduler.currentTime })
        lane.offer(request("old"), PrefetchLane.Priority.RECOMMENDATION)
        lane.offer(request("new"), PrefetchLane.Priority.RECOMMENDATION)
        runCurrent()
        assertEquals(listOf("new"), started)
        lane.clear()
    }

    @Test fun recommendationPreemptsButWaitsForCanceledLowLaneToSettle() = runTest {
        val calls = mutableListOf<String>(); val gate = CompletableDeferred<Unit>(); var first = true
        val repo = Repository { request ->
            calls += request.videoId
            if (request.videoId == "low" && first) { first = false; try { awaitCancellation() } finally { withContext(NonCancellable) { delay(100) } } }
            else { if (request.videoId == "high") gate.await(); Lease(request.videoId) }
        }
        val lane = PrefetchLane(backgroundScope,repo,{ _,_ -> },{}, { testScheduler.currentTime })
        lane.offer(request("low"),PrefetchLane.Priority.EPISODE); runCurrent()
        lane.offer(request("high"),PrefetchLane.Priority.RECOMMENDATION); runCurrent()
        assertEquals(listOf("low"),calls)
        advanceTimeBy(100); runCurrent(); assertEquals(listOf("low","high"),calls)
        gate.complete(Unit); runCurrent(); assertEquals(listOf("low","high","low"),calls)
        lane.clear(); runCurrent()
    }
    @Test fun readyEpisodeCannotReplaceReadyRecommendationDemuxCandidate() = runTest {
        val prepared = mutableListOf<String>()
        val lane = PrefetchLane(backgroundScope,Repository { Lease(it.videoId) },{ _,lease -> prepared += lease.media.videoId },{}, { testScheduler.currentTime })
        lane.offer(request("recommended"),PrefetchLane.Priority.RECOMMENDATION); runCurrent()
        lane.offer(request("episode"),PrefetchLane.Priority.EPISODE); runCurrent()
        assertEquals(listOf("recommended"),prepared)
        // Both media preparations remain available for an exact foreground handoff.
        val adopted = lane.claim(request("episode")); assertNotNull(adopted); adopted?.close()
        lane.clear(); runCurrent()
    }
    @Test fun androidDoesNotRetryAFailedCandidateOnLaterEligibleTicks() = runTest {
        val calls = mutableListOf<String>()
        val repo = Repository { request ->
            calls += request.videoId
            if (request.videoId == "high") throw AppException(AppFailure(FailureKind.NETWORK,"transient",retryable = true))
            Lease(request.videoId)
        }
        val lane = PrefetchLane(backgroundScope,repo,{ _,_ -> },{}, { testScheduler.currentTime })
        lane.offer(request("high"),PrefetchLane.Priority.RECOMMENDATION); runCurrent()
        lane.offer(request("low"),PrefetchLane.Priority.EPISODE); runCurrent()
        repeat(3) { advanceTimeBy(3_000); lane.offer(request("high"),PrefetchLane.Priority.RECOMMENDATION); runCurrent() }
        assertEquals(listOf("high","low"),calls)
        lane.clear(); runCurrent()
    }
    @Test fun unfinishedFullPrefetchYieldsImmediatelyWithoutWaitingForCancellationCleanup() = runTest {
        val calls = mutableListOf<MediaPurpose>(); var cancellationStarted = false; var cleanupFinished = false
        val foregroundLease = Lease("foreground")
        val repo = Repository { request ->
            calls += request.purpose
            if (request.purpose == MediaPurpose.PREFETCH) {
                try { awaitCancellation() }
                finally { cancellationStarted = true; withContext(NonCancellable) { delay(500); cleanupFinished = true } }
            } else foregroundLease
        }
        val lane = PrefetchLane(backgroundScope,repo,{ _,_ -> },{}, { testScheduler.currentTime })
        lane.offer(request("next",ReadingMode.SEQUENTIAL),PrefetchLane.Priority.EPISODE); runCurrent()
        val foregroundRequest = request("next",ReadingMode.AUTO).copy(purpose = MediaPurpose.PLAYBACK)
        val foreground = async { lane.claim(foregroundRequest) ?: repo.prepare(foregroundRequest) }; runCurrent()
        assertTrue(foreground.isCompleted); assertSame(foregroundLease,foreground.await())
        assertEquals(0L,testScheduler.currentTime); assertTrue(cancellationStarted); assertFalse(cleanupFinished)
        assertEquals(listOf(MediaPurpose.PREFETCH,MediaPurpose.PLAYBACK),calls)
        advanceTimeBy(500); runCurrent(); assertTrue(cleanupFinished)
        foregroundLease.close(); lane.clear()
    }
    @Test fun completedFullPrefetchTransfersToForegroundWithoutAnotherPreparation() = runTest {
        val produced = Lease("next"); var calls = 0
        val lane = PrefetchLane(backgroundScope,Repository { calls++; produced },{ _,_ -> },{}, { testScheduler.currentTime })
        lane.offer(request("next",ReadingMode.SEQUENTIAL),PrefetchLane.Priority.EPISODE); runCurrent()
        assertSame(produced,lane.claim(request("next",ReadingMode.AUTO).copy(purpose = MediaPurpose.PLAYBACK)))
        lane.clear(); assertEquals(1,calls); assertFalse(produced.closed); produced.close()
    }
    @Test fun rangeHandoffWaitsAtMostTwelveHundredMsAndKeepsSharedWorkAlive() = runTest {
        val produced = Lease("next"); val gate = CompletableDeferred<Unit>(); var canceled = false
        val repo = Repository { try { gate.await(); produced } catch (error: CancellationException) { canceled = true; throw error } }
        val lane = PrefetchLane(backgroundScope,repo,{ _,_ -> },{}, { testScheduler.currentTime })
        lane.offer(request("next"),PrefetchLane.Priority.EPISODE); runCurrent()
        val claim = async { lane.claim(request("next",ReadingMode.AUTO).copy(purpose = MediaPurpose.PLAYBACK)) }; runCurrent()
        advanceTimeBy(1_199); runCurrent(); assertFalse(claim.isCompleted)
        advanceTimeBy(1); runCurrent(); assertTrue(claim.isCompleted); assertNull(claim.await()); assertFalse(canceled)
        gate.complete(Unit); runCurrent(); assertFalse(produced.closed)
        lane.clear(); assertTrue(produced.closed)
    }
    @Test fun rangeReadyWithinTheBudgetTransfersItsLease() = runTest {
        val produced = Lease("next"); val gate = CompletableDeferred<Unit>()
        val lane = PrefetchLane(backgroundScope,Repository { gate.await(); produced },{ _,_ -> },{}, { testScheduler.currentTime })
        lane.offer(request("next"),PrefetchLane.Priority.EPISODE); runCurrent()
        val claim = async { lane.claim(request("next",ReadingMode.AUTO).copy(purpose = MediaPurpose.PLAYBACK)) }; runCurrent()
        advanceTimeBy(800); gate.complete(Unit); runCurrent()
        assertSame(produced,claim.await()); lane.clear(); assertFalse(produced.closed); produced.close()
    }
    @Test fun canceledClaimClosesItsOwnLeaseAndDoesNotLeakLane() = runTest {
        val gate = CompletableDeferred<Unit>(); val produced = Lease("next")
        val repo = Repository { gate.await(); produced }
        val lane = PrefetchLane(backgroundScope,repo,{ _,_ -> },{}, { testScheduler.currentTime })
        lane.offer(request("next"),PrefetchLane.Priority.EPISODE); runCurrent()
        val claim = launch { lane.claim(request("next")) }; runCurrent()
        claim.cancel(); runCurrent(); gate.complete(Unit); runCurrent()
        assertTrue(claim.isCancelled)
        lane.clear(); runCurrent()
    }
    @Test fun accountAndQualityIdentityCannotConsumeDifferentCandidate() = runTest {
        val lease = Lease("one"); val repo = Repository { lease }
        val lane = PrefetchLane(backgroundScope,repo,{ _,_ -> },{}, { testScheduler.currentTime })
        lane.offer(request("one"),PrefetchLane.Priority.EPISODE); runCurrent()
        assertNull(lane.claim(request("one",owner = "b")))
        assertNull(lane.claim(request("one").copy(quality = "1080P")))
        assertSame(lease,lane.claim(request("one")))
        lane.clear(); assertFalse(lease.closed); lease.close()
    }
}
