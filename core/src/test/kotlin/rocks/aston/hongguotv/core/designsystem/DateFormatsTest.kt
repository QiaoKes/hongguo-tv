package rocks.aston.hongguotv.core.designsystem

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class DateFormatsTest {
    @Test fun datesKeepTheSameNumericOrderAndUnpaddedMonthAndDayAcrossLocales() {
        val original = Locale.getDefault()
        try {
            listOf(Locale.US, Locale.SIMPLIFIED_CHINESE, Locale.JAPAN, Locale.forLanguageTag("ar-EG")).forEach { locale ->
                Locale.setDefault(locale)
                assertEquals("2026/1/6", DateFormats.date(LocalDate.of(2026, 1, 6)))
                assertEquals("1/6", DateFormats.monthDay(LocalDate.of(2026, 1, 6)))
                assertEquals("2026/1/6 03:04", DateFormats.dateTime(Instant.parse("2026-01-06T03:04:05Z").toEpochMilli(), ZoneId.of("UTC")))
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test fun defaultDeviceZoneIsResolvedAgainAfterTheZoneChanges() {
        val original = TimeZone.getDefault()
        val timestamp = Instant.parse("2026-01-06T00:05:09Z").toEpochMilli()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            assertEquals("2026/1/5", DateFormats.date(timestamp))
            assertEquals("2026/1/5 16:05", DateFormats.dateTime(timestamp))
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
            assertEquals("2026/1/6", DateFormats.date(timestamp))
            assertEquals("2026/1/6 08:05", DateFormats.dateTime(timestamp))
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test fun explicitPublicationZoneKeepsBeijingTimeRegardlessOfTheDeviceZone() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val timestamp = Instant.parse("2026-01-06T23:05:09Z").toEpochMilli()
            assertEquals("2026/1/7 07:05", DateFormats.dateTime(timestamp, ZoneId.of("Asia/Shanghai")))
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test fun calendarYearAndClockPrecisionRemainCorrectAtDateBoundaries() {
        assertEquals("2021/1/1", DateFormats.date(LocalDate.of(2021, 1, 1)))
        assertEquals("2026/10/16", DateFormats.date(LocalDate.of(2026, 10, 16)))
        assertEquals("10/16", DateFormats.monthDay(LocalDate.of(2026, 10, 16)))
        val timestamp = Instant.parse("2026-10-16T03:04:05Z").toEpochMilli()
        assertEquals("2026/10/16 03:04", DateFormats.dateTime(timestamp, ZoneId.of("UTC")))
        assertEquals("2026/10/16 03:04:05", DateFormats.dateTime(timestamp, ZoneId.of("UTC"), includeSeconds = true))
    }
}
