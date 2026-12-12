package rocks.aston.hongguotv.core.data.statistics

import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.data.storage.AtomicJsonStore
import rocks.aston.hongguotv.core.model.*

class WatchStatisticsStoreTest {
    @Test fun batchDedupeResetFenceAndLocalCalendarAreCompatible() = runTest {
        val root = Files.createTempDirectory("watch-statistics").toFile()
        try {
            val context = RequestContext("", 1); val zone = ZoneId.of("America/Los_Angeles")
            val clock = Clock.fixed(Instant.parse("2026-12-07T01:30:00Z"), zone)
            val store = WatchStatisticsStore(AtomicJsonStore(root), { context }, clock, zone)
            val batch = WatchBatch("batch_12345", "", listOf(WatchSegment("2026-12-06", 60000, ContentKind.REAL, "都市")))
            store.record(context, batch); store.record(context, batch)
            assertEquals(60000L, store.read(context).days.single().durationMs)
            val reset = store.reset(context); assertEquals(32, reset.revision.length); assertTrue(reset.days.isEmpty())
            try { store.record(context, batch); fail("old revision must be rejected") } catch(error: AppException) { assertEquals("STATISTICS_RESET", error.failure.code) }
            store.record(context, batch.copy(id = "batch_54321", revision = reset.revision))
            assertEquals(60000L, store.read(context).days.single().durationMs)
        } finally { root.deleteRecursively() }
    }
}
