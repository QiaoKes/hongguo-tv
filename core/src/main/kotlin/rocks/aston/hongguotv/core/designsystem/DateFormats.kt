package rocks.aston.hongguotv.core.designsystem

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Shared numeric dates; the device zone is resolved per call so zone changes take effect. */
object DateFormats {
    private val fullDate = DateTimeFormatter.ofPattern("yyyy/M/d", Locale.ROOT)
    private val dateAndTime = DateTimeFormatter.ofPattern("yyyy/M/d HH:mm", Locale.ROOT)
    private val dateAndTimeWithSeconds = DateTimeFormatter.ofPattern("yyyy/M/d HH:mm:ss", Locale.ROOT)
    private val compactDate = DateTimeFormatter.ofPattern("M/d", Locale.ROOT)

    fun date(date: LocalDate): String = fullDate.format(date)

    fun date(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
        date(Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalDate())

    fun dateTime(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault(), includeSeconds: Boolean = false): String =
        (if (includeSeconds) dateAndTimeWithSeconds else dateAndTime).format(Instant.ofEpochMilli(epochMs).atZone(zoneId))

    fun monthDay(date: LocalDate): String = compactDate.format(date)
}
