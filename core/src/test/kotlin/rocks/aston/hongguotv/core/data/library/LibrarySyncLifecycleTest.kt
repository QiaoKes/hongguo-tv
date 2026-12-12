package rocks.aston.hongguotv.core.data.library

import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.data.notifications.NotificationStore
import rocks.aston.hongguotv.core.data.statistics.WatchStatisticsStore
import rocks.aston.hongguotv.core.data.storage.AtomicJsonStore
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.HongguoApi

/** All timed work uses one scheduler; these cases do not wait for disk or HTTP workers. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibrarySyncLifecycleTest {
    private val context = RequestContext("7123456789012345678", 1)

    @Test fun ownSyncDeadlinePublishesTimeoutAndPeriodicLoopRetriesNextCycle() = runTest {
        val root = Files.createTempDirectory("library-sync-deadline").toFile()
        var attempts = 0
        val credentials = object : CredentialProvider {
            override suspend fun snapshot(context: RequestContext): CredentialSnapshot {
                attempts++
                if(attempts == 1) awaitCancellation()
                // A distinctive second failure proves the timer started a fresh attempt.
                throw AppException(AppFailure(FailureKind.NETWORK, "重试探针", code = "SECOND_ATTEMPT", retryable = true))
            }
            override suspend fun commitResponse(snapshot: CredentialSnapshot, cookies: Map<String, String?>, token: String?) = Unit
        }
        try {
            val disk = AtomicJsonStore(root, dispatcher = StandardTestDispatcher(testScheduler))
            val store = LibraryStore(disk, { context }); val remote = LibraryRemote(HongguoApi(), credentials)
            val repository = NativeLibraryRepository(store, remote, WatchStatisticsStore(disk, { context }), NotificationStore(disk, remote, { context }), { context }, backgroundScope)
            repository.onOwnerChanged(context)
            runCurrent()
            assertEquals(1, attempts)
            assertEquals(SyncPhase.PULLING, repository.state.value.sync.phase)

            advanceTimeBy(180_000); runCurrent()
            val timedOut = repository.state.value.sync
            assertEquals(SyncPhase.FAILED, timedOut.phase)
            assertEquals(SyncFailureStage.PULL, timedOut.failureStage)
            assertEquals(FailureKind.TIMEOUT, timedOut.failure?.kind)
            assertTrue(timedOut.failure!!.retryable)
            assertEquals(1, attempts)

            advanceTimeBy(90_000); runCurrent()
            assertEquals(2, attempts)
            assertEquals("SECOND_ATTEMPT", repository.state.value.sync.failure?.code)
        } finally { root.deleteRecursively() }
    }

    @Test fun callerDeadlineStillCancelsSyncWithoutBecomingItsOwnTimeoutFailure() = runTest {
        val root = Files.createTempDirectory("library-sync-parent-deadline").toFile()
        var attempts = 0
        val credentials = object : CredentialProvider {
            override suspend fun snapshot(context: RequestContext): CredentialSnapshot { attempts++; awaitCancellation() }
            override suspend fun commitResponse(snapshot: CredentialSnapshot, cookies: Map<String, String?>, token: String?) = Unit
        }
        try {
            val disk = AtomicJsonStore(root, dispatcher = StandardTestDispatcher(testScheduler))
            val store = LibraryStore(disk, { context }); val remote = LibraryRemote(HongguoApi(), credentials)
            val repository = NativeLibraryRepository(store, remote, WatchStatisticsStore(disk, { context }), NotificationStore(disk, remote, { context }), { context }, backgroundScope)
            val request = async { withTimeout(1000) { repository.synchronize(context) } }
            runCurrent()
            assertEquals(1, attempts)
            advanceTimeBy(1000); runCurrent()
            try { request.await(); fail("caller deadline was swallowed") } catch (_: TimeoutCancellationException) { }
            assertTrue(request.isCancelled)
            assertNull(repository.state.value.sync.failure)
        } finally { root.deleteRecursively() }
    }
}
