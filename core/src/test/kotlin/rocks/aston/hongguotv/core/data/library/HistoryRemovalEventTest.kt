package rocks.aston.hongguotv.core.data.library

import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.data.notifications.NotificationStore
import rocks.aston.hongguotv.core.data.statistics.WatchStatisticsStore
import rocks.aston.hongguotv.core.data.storage.AtomicJsonStore
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.HongguoApi

/** Explicit history deletion also invalidates the app's captured "continue watching" entry. */
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryRemovalEventTest {
    @Test fun removingHistoryEmitsItsOwnerAndIdsAfterTheFileHasChanged() = runTest {
        Fixture(this).use { fixture ->
            fixture.seed()
            val ids = setOf(fixture.first.seriesId)

            val receipt = fixture.repository.remove(fixture.owner, LibraryKind.HISTORY, ids)
            runCurrent()

            assertEquals(MutationAcknowledgement.LOCAL_COMMITTED, receipt.acknowledgement)
            assertEquals(listOf(HistoryRemoval(fixture.owner, ids)), fixture.events.map { it.removal })
            val atDelivery = fixture.events.single().persisted.associateBy { it.drama.seriesId }
            assertEquals(0L, atDelivery.getValue(fixture.first.seriesId).lastPlayedAtMs)
            assertTrue(atDelivery.getValue(fixture.second.seriesId).lastPlayedAtMs > 0)
            assertTrue(atDelivery.getValue(fixture.first.seriesId).favoriteAtMs > 0)
            assertTrue(atDelivery.getValue(fixture.first.seriesId).likedAtMs > 0)
            assertNull(fixture.repository.progress(fixture.owner, fixture.first.seriesId))
            assertNotNull(fixture.repository.progress(fixture.owner, fixture.second.seriesId))
            assertEquals(atDelivery.values.toSet(), fixture.reopen().toSet())
        }
    }

    @Test fun clearingHistoryEmitsAllSeriesWithoutDeletingFavoritesOrLikes() = runTest {
        Fixture(this).use { fixture ->
            fixture.seed()

            fixture.repository.clear(fixture.owner, LibraryKind.HISTORY)
            runCurrent()

            assertEquals(listOf(HistoryRemoval(fixture.owner, null)), fixture.events.map { it.removal })
            val persisted = fixture.events.single().persisted
            assertEquals(setOf(fixture.first.seriesId, fixture.second.seriesId), persisted.map { it.drama.seriesId }.toSet())
            assertTrue(persisted.all { it.lastPlayedAtMs == 0L && it.positionMs == 0L && it.videoId.isEmpty() })
            assertTrue(persisted.all { it.favoriteAtMs > 0 && it.likedAtMs > 0 })
            assertEquals(persisted.toSet(), fixture.reopen().toSet())
        }
    }

    @Test fun removingOrClearingFavoritesAndLikesNeverInvalidatesWatchHistory() = runTest {
        Fixture(this).use { fixture ->
            fixture.seed()
            val ids = setOf(fixture.first.seriesId)
            for (kind in listOf(LibraryKind.FAVORITES, LibraryKind.LIKES)) {
                fixture.repository.remove(fixture.owner, kind, ids)
                fixture.repository.clear(fixture.owner, kind)
            }
            runCurrent()

            assertTrue(fixture.events.isEmpty())
            val persisted = fixture.reopen()
            assertEquals(2, persisted.size)
            assertTrue(persisted.all { it.lastPlayedAtMs > 0 && it.positionMs > 0 })
            assertTrue(persisted.all { it.favoriteAtMs == 0L && it.likedAtMs == 0L })
        }
    }

    @Test fun staleOwnerCannotEmitOrDeleteThePreviousOwnersHistory() = runTest {
        Fixture(this).use { fixture ->
            fixture.seed()
            val captured = fixture.owner
            val before = fixture.fileBytes()
            fixture.owner = RequestContext("7123456789012345678", captured.accountRevision + 1)

            for (clear in listOf(false, true)) {
                try {
                    if (clear) fixture.repository.clear(captured, LibraryKind.HISTORY)
                    else fixture.repository.remove(captured, LibraryKind.HISTORY, setOf(fixture.first.seriesId))
                    fail("stale owner deletion was accepted")
                } catch (error: AppException) {
                    assertEquals(FailureKind.SESSION_CHANGED, error.failure.kind)
                }
            }
            runCurrent()

            assertTrue(fixture.events.isEmpty())
            assertArrayEquals(before, fixture.fileBytes())
            assertTrue(fixture.reopen(captured).all { it.lastPlayedAtMs > 0 })
        }
    }

    @Test fun failedAtomicReplacementDoesNotEmitOrAcknowledgeHistoryDeletion() = runTest {
        Fixture(this).use { fixture ->
            fixture.seed()
            val before = fixture.fileBytes()
            fixture.rejectWrites = true

            for (clear in listOf(false, true)) {
                try {
                    if (clear) fixture.repository.clear(fixture.owner, LibraryKind.HISTORY)
                    else fixture.repository.remove(fixture.owner, LibraryKind.HISTORY, setOf(fixture.first.seriesId))
                    fail("failed durable deletion was acknowledged")
                } catch (error: AppException) {
                    assertEquals(FailureKind.STORAGE, error.failure.kind)
                }
            }
            runCurrent()

            assertTrue(fixture.events.isEmpty())
            assertArrayEquals(before, fixture.fileBytes())
            assertTrue(fixture.reopen().all { it.lastPlayedAtMs > 0 })
            assertTrue(fixture.repository.state.value.entries.all { it.lastPlayedAtMs > 0 })
        }
    }

    private data class Observed(val removal: HistoryRemoval, val persisted: List<LibraryEntry>)

    private class Fixture(scope: TestScope) : AutoCloseable {
        private val root = Files.createTempDirectory("history-removal-events").toFile()
        private val dispatcher = StandardTestDispatcher(scope.testScheduler)
        private val now = 1_800_000_000_000L
        var owner = RequestContext("", 1)
        var rejectWrites = false
        val first = Drama("7351234567890123456", "删除的短剧", episodeCount = 10)
        val second = Drama("7351234567890123457", "保留的短剧", episodeCount = 10)
        private val disk = AtomicJsonStore(root, dispatcher, beforeReplace = {
            if (rejectWrites) throw IOException("fixture disk full before rename")
        })
        private val store = LibraryStore(disk, { owner }, { now })
        private val credentials = object : CredentialProvider {
            override suspend fun snapshot(context: RequestContext): CredentialSnapshot =
                error("Guest local deletion must not request network credentials")
            override suspend fun commitResponse(snapshot: CredentialSnapshot, cookies: Map<String, String?>, token: String?) =
                error("Guest local deletion must not commit network credentials")
        }
        private val remote = LibraryRemote(HongguoApi(), credentials)
        val repository = NativeLibraryRepository(store, remote, WatchStatisticsStore(disk, { owner }),
            NotificationStore(disk, remote, { owner }), { owner }, scope.backgroundScope, { now })
        val events = mutableListOf<Observed>()
        private val observer = scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) {
            repository.historyRemovals.collect { removal ->
                // Inspect the actual file immediately on delivery, before another scheduled disk task runs.
                val persisted = Json.parseToJsonElement(root.resolve("library.json").readText()) as JsonObject
                events += Observed(removal, LibraryCodec.entries(persisted))
            }
        }

        suspend fun seed() {
            repository.onOwnerChanged(owner)
            for ((index, drama) in listOf(first, second).withIndex()) {
                val videoId = (7_351_234_567_890_123_460L + index).toString()
                repository.saveProgress(owner, PlaybackProgress(drama, index + 1, videoId, 10_000, 120_000, false, now))
                repository.setFavorite(owner, drama, true)
                // Seed an existing server-confirmed like locally; the deletion cases never call the server.
                store.confirmedLike(owner, drama, videoId, index + 1, true)
            }
            repository.load(owner)
        }

        suspend fun reopen(context: RequestContext = owner): List<LibraryEntry> =
            LibraryStore(AtomicJsonStore(root, dispatcher), { context }).entries(context)

        fun fileBytes(): ByteArray = root.resolve("library.json").readBytes()

        override fun close() {
            observer.cancel()
            root.deleteRecursively()
        }
    }
}
