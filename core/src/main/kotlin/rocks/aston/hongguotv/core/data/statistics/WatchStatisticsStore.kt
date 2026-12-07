package rocks.aston.hongguotv.core.data.statistics

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.data.storage.*
import rocks.aston.hongguotv.core.model.*

class WatchStatisticsStore(
    private val disk: AtomicJsonStore,
    private val current: () -> RequestContext,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    fun observe(context: RequestContext): Flow<WatchStatistics> = disk.changes.filter { it.relativePath == path(context.ownerId) }.map { read(context) }.onStart { emit(read(context)) }

    suspend fun read(context: RequestContext): WatchStatistics {
        fence(context)
        return decode(context, disk.read(path(context.ownerId), ::empty).also(::validate))
    }

    suspend fun record(context: RequestContext, batch: WatchBatch) {
        val today = LocalDate.now(clock.withZone(zone))
        if (!Regex("[a-zA-Z0-9_-]{8,96}").matches(batch.id) || batch.segments.size !in 1..128 || batch.segments.sumOf { it.durationMs } > 120_000) invalid()
        batch.segments.forEach { segment ->
            val date = date(segment.day) ?: invalid()
            if (date < today.minusDays(7) || date > today || segment.durationMs !in 1..60_000 || segment.kind !in setOf(ContentKind.REAL, ContentKind.COMIC, ContentKind.AI, ContentKind.UNKNOWN) || !validGenre(segment.genre)) invalid()
        }
        disk.update(path(context.ownerId), ::empty, AtomicJsonStore.Durability.ATOMIC, ::validate) { before ->
            fence(context); validate(before)
            if (batch.revision != before.text("revision")) throw AppException(AppFailure(FailureKind.SESSION_CHANGED, "观看统计已重置，请重新计时", code = "STATISTICS_RESET"))
            if (before.array("batches").any { (it as? JsonPrimitive)?.content == batch.id }) return@update before
            val days = prune(before.obj("days"), today).toMutableMap()
            var since = before.text("since")
            batch.segments.forEach { segment ->
                val day = days[segment.day] as? JsonObject ?: buildJsonObject { put("ms", 0); put("types", JsonObject(emptyMap())); put("genres", JsonObject(emptyMap())) }
                val ms = minOf(segment.durationMs, 86_400_000 - day.number("ms"))
                if (ms > 0) {
                    val type = wireKind(segment.kind); val genres = day.obj("genres"); var genre = segment.genre.ifEmpty { "unknown" }
                    if (genre !in genres && genres.size >= 15) genre = "unknown"
                    days[segment.day] = day.fields("ms" to JsonPrimitive(day.number("ms") + ms),
                        "types" to day.obj("types").fields(type to JsonPrimitive(day.obj("types").number(type) + ms)),
                        "genres" to genres.fields(genre to JsonPrimitive(genres.number(genre) + ms)))
                    if (since.isEmpty() || segment.day < since) since = segment.day
                }
            }
            val cutoff = today.minusDays(365).toString(); if (since.isNotEmpty() && since < cutoff) since = cutoff
            before.fields("since" to JsonPrimitive(since), "days" to JsonObject(days), "batches" to JsonArray((before.array("batches") + JsonPrimitive(batch.id)).takeLast(64)))
        }
    }

    suspend fun reset(context: RequestContext): WatchStatistics {
        val revision = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        val value = disk.update(path(context.ownerId), ::empty, validate = ::validate) {
            fence(context)
            empty().fields("since" to JsonPrimitive(LocalDate.now(clock.withZone(zone)).toString()), "reset_at" to JsonPrimitive(clock.millis()), "revision" to JsonPrimitive(revision))
        }
        return decode(context, value)
    }

    private fun decode(context: RequestContext, data: JsonObject): WatchStatistics {
        val days = prune(data.obj("days"), LocalDate.now(clock.withZone(zone))).entries.sortedBy { it.key }.map { (day, raw) ->
            val row = raw as JsonObject
            WatchDay(day, row.number("ms"), row.obj("types").mapKeys { kind(it.key) }.mapValues { (it.value as JsonPrimitive).long },
                row.obj("genres").mapValues { (it.value as JsonPrimitive).long })
        }
        val since = date(data.text("since"))?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: 0L
        return WatchStatistics(context, data.text("revision"), since, data["reset_at"]?.let { data.number("reset_at") }, days)
    }
    private fun prune(days: JsonObject, today: LocalDate): JsonObject = JsonObject(days.filterKeys { day -> date(day)?.let { it >= today.minusDays(365) } == true })
    private fun validate(data: JsonObject) {
        if (data.number("version") != 1L || data["days"] !is JsonObject || (data["batches"] != null && data["batches"] !is JsonArray)) storageFailure("观看统计不可用")
        data.obj("days").forEach { (day, raw) ->
            val row = raw as? JsonObject ?: storageFailure("观看统计格式无效")
            if (date(day) == null || row.number("ms") !in 0..86_400_000) storageFailure("观看统计格式无效")
            listOf("types", "genres").forEach { field ->
                if (row[field] != null && row[field] != JsonNull && row[field] !is JsonObject) storageFailure("观看统计格式无效")
                row.obj(field).values.forEach { if ((it as? JsonPrimitive)?.longOrNull?.let { ms -> ms in 0..86_400_000 } != true) storageFailure("观看统计格式无效") }
            }
        }
    }
    private fun empty(): JsonObject = buildJsonObject { put("version", 1); put("since", ""); put("revision", ""); put("days", JsonObject(emptyMap())); put("batches", JsonArray(emptyList())) }
    private fun path(owner: String): String = "watch-statistics/" + MessageDigest.getInstance("SHA-256").digest(owner.toByteArray()).take(16).joinToString("") { "%02x".format(it.toInt() and 255) } + ".json"
    private fun fence(context: RequestContext) { if (context != current()) throw AppException(AppFailure(FailureKind.SESSION_CHANGED, "账号已切换")) }
    private fun date(value: String): LocalDate? = runCatching { LocalDate.parse(value).takeIf { it.toString() == value } }.getOrNull()
    private fun validGenre(value: String): Boolean = value.codePointCount(0, value.length) <= 40 && value.trim() == value && value !in setOf("__proto__", "constructor", "prototype") && value.none { it.isISOControl() || it in "/\\<>:" }
    private fun invalid(): Nothing = throw AppException(AppFailure(FailureKind.INVALID_INPUT, "观看统计数据无效"))
    private fun wireKind(kind: ContentKind) = when (kind) { ContentKind.REAL -> "real"; ContentKind.COMIC -> "comic"; ContentKind.AI -> "ai"; else -> "unknown" }
    private fun kind(value: String) = when (value) { "real" -> ContentKind.REAL; "comic" -> ContentKind.COMIC; "ai" -> ContentKind.AI; else -> ContentKind.UNKNOWN }
}
