package rocks.aston.hongguotv.feature.player

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import java.time.Instant
import java.time.ZoneId

class PlayerPoliciesTest {
    @Test fun adjacentNeverSkipsAnExplicitLockButAllowsInferredGate() {
        val list = listOf(Episode(1,"1"),Episode(2,"2",locked = true),Episode(3,"3"))
        assertNull(PlayerPolicies.adjacent(list,1,1))
        assertEquals("2",PlayerPolicies.adjacent(list.map { if (it.index == 2) it.copy(lockedInferred = true) else it },1,1)?.videoId)
        assertNull(PlayerPolicies.adjacent(list,1,-1))
    }
    @Test fun seeksClampAndPrefetchPreservesDirectAndRangeThresholds() {
        assertEquals(0L,PlayerPolicies.seek(1_000,-10_000,30_000))
        assertEquals(30_000L,PlayerPolicies.seek(29_000,10_000,30_000))
        assertEquals(12_000L,PlayerPolicies.prefetchThreshold(PrefetchMode.FULL,false))
        assertEquals(1_000L,PlayerPolicies.prefetchThreshold(PrefetchMode.FULL,true))
        assertEquals(1_000L,PlayerPolicies.prefetchThreshold(PrefetchMode.PARTIAL,false))
    }
    @Test fun watchRejectsSeekPauseAndSuspendedClock() {
        val collector = WatchAccumulator { ZoneId.of("UTC") }
        val drama = Drama("123","Title",tags = listOf("真人剧","爱情"))
        fun sample(pos: Long,mono: Long,eligible: Boolean = true) = collector.tick("source",PlaybackSnapshot(null,positionMs = pos,speed = 2.0),drama,eligible,mono,1_000_000+mono)
        assertTrue(sample(0,0).isEmpty())
        assertEquals(1_000L,sample(2_000,1_000).sumOf { it.durationMs })
        assertTrue(sample(20_000,2_000).isEmpty()) // seek
        assertTrue(sample(22_000,3_000,false).isEmpty()) // pause
        assertTrue(sample(24_000,4_000).isEmpty()) // new anchor
        assertTrue(sample(40_000,12_000).isEmpty()) // suspension
        assertEquals("爱情",PlayerPolicies.genre(drama.tags))
    }
    @Test fun localMidnightSplitUsesActualDstCalendar() {
        val collector = WatchAccumulator { ZoneId.of("America/New_York") }
        val wall = Instant.parse("2026-03-09T03:59:59Z").toEpochMilli() // 23:59:59 EDT, after DST switch
        val drama = Drama("123","Title")
        collector.tick("source",PlaybackSnapshot(null,positionMs = 0),drama,true,0,wall)
        val segments = collector.tick("source",PlaybackSnapshot(null,positionMs = 2_000),drama,true,2_000,wall+2_000)
        assertEquals(listOf("2026-03-08","2026-03-09"),segments.map { it.day })
        assertEquals(listOf(1_000L,1_000L),segments.map { it.durationMs })
    }
    @Test fun roundedProgressAccumulatesOnlyOnceItAdvances() {
        val collector = WatchAccumulator { ZoneId.of("UTC") }
        val drama = Drama("1","t")
        collector.tick("a",PlaybackSnapshot(null,positionMs = 0),drama,true,0,100_000)
        assertTrue(collector.tick("a",PlaybackSnapshot(null,positionMs = 0),drama,true,400,100_400).isEmpty())
        assertEquals(1_000L,collector.tick("a",PlaybackSnapshot(null,positionMs = 1_000),drama,true,1_000,101_000).sumOf { it.durationMs })
        assertTrue(collector.tick("b",PlaybackSnapshot(null,positionMs = 2_000),drama,true,2_000,102_000).isEmpty())
    }
}
