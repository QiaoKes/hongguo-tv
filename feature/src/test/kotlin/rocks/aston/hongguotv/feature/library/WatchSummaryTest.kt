package rocks.aston.hongguotv.feature.library

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import java.time.LocalDate

class WatchSummaryTest {
    private fun day(date: String, ms: Long) = WatchDay(date, ms, mapOf(ContentKind.REAL to ms), emptyMap())
    @Test fun calendarTotalsExcludeFutureAndMalformedDaysAndUseMonday() {
        val summary = summarizeWatch(listOf(day("2026-11-29", 1), day("2026-11-30", 2), day("2026-12-01", 3), day("2026-12-06", 4), day("2026-12-07", 100), day("bad", 500)), LocalDate.parse("2026-12-06"))
        assertEquals(4L, summary.todayMs)
        assertEquals(9L, summary.weekMs)
        assertEquals(7L, summary.monthMs)
        assertEquals(7, summary.recent.size)
        assertEquals("2026-11-30", summary.recent.first().day)
        assertEquals(0L, summary.recent[2].durationMs)
    }
    @Test fun isoMondayCrossesNewYearWithoutBackfillingHistory() {
        val summary = summarizeWatch(listOf(day("2025-12-29", 10), day("2026-01-01", 20)), LocalDate.parse("2026-01-01"))
        assertEquals(30L, summary.weekMs)
        assertEquals(20L, summary.monthMs)
        assertEquals(20L, summary.todayMs)
        assertEquals("2025-12-26", summary.recent.first().day)
    }
}
