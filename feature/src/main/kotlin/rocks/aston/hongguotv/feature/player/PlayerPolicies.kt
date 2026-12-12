package rocks.aston.hongguotv.feature.player

import rocks.aston.hongguotv.core.model.*
import java.time.Instant
import java.time.ZoneId
import kotlin.math.min

internal object PlayerPolicies {
    fun adjacent(episodes: List<Episode>, current: Int, step: Int): Episode? =
        episodes.firstOrNull { it.index == current + step }?.takeUnless { it.locked && !it.lockedInferred }
    fun seek(position: Long, delta: Long, duration: Long): Long =
        (position + delta).coerceIn(0, duration.coerceAtLeast(0))
    fun prefetchThreshold(mode: PrefetchMode, direct: Boolean): Long = if (direct || mode == PrefetchMode.PARTIAL) 1_000 else 12_000
    fun genre(tags: List<String>): String = tags.firstOrNull { tag -> tag.isNotBlank() && tag !in setOf("__proto__", "constructor", "prototype", "unknown") &&
        !Regex("[\\x00-\\x1f\\x7f/\\\\<>:]").containsMatchIn(tag) && !Regex("^(真人剧?|短剧|漫剧|AI剧|AI短剧|real|comic|ai)$", RegexOption.IGNORE_CASE).matches(tag) }?.take(40).orEmpty()
    fun kind(drama: Drama): ContentKind = when {
        drama.tags.any { it.contains("AI", true) } -> ContentKind.AI
        drama.tags.any { it.contains("漫剧") } -> ContentKind.COMIC
        drama.contentType == "1004" -> ContentKind.REAL
        else -> ContentKind.UNKNOWN
    }
}

/** Eligible elapsed time follows a monotonic clock; local dates follow real zone rules, including DST. */
internal class WatchAccumulator(private val zone: () -> ZoneId = { ZoneId.systemDefault() }) {
    private data class Anchor(val source: String, val position: Long, val mono: Long, val wall: Long, val rate: Double, val drama: Drama)
    private var anchor: Anchor? = null
    fun reset() { anchor = null }
    fun tick(source: String, snapshot: PlaybackSnapshot, drama: Drama, eligible: Boolean, mono: Long, wall: Long): List<WatchSegment> {
        if (!eligible) { reset(); return emptyList() }
        val next = Anchor(source, snapshot.positionMs, mono, wall, snapshot.speed, drama)
        val old = anchor
        anchor = next
        if (old == null || old.source != source) return emptyList()
        val elapsed = mono - old.mono
        val advance = snapshot.positionMs - old.position
        if (elapsed !in 1..5_000 || advance < 0 || advance > elapsed * old.rate + 1_000) return emptyList()
        // MPV progress is sometimes rounded. Retain the old anchor until it actually advances.
        if (advance == 0L) { anchor = old; return emptyList() }
        var amount = min(elapsed, (advance / old.rate).toLong())
        if (wall <= old.wall || amount <= 0) return emptyList()
        val result = mutableListOf<WatchSegment>()
        var start = old.wall
        while (start < wall && amount > 0) {
            val local = Instant.ofEpochMilli(start).atZone(zone())
            val end = min(wall, local.toLocalDate().plusDays(1).atStartOfDay(zone()).toInstant().toEpochMilli())
            val part = if (end == wall) amount else (amount * (end - start) / (wall - start))
            if (part > 0) result += WatchSegment(local.toLocalDate().toString(), part, PlayerPolicies.kind(drama), PlayerPolicies.genre(drama.tags))
            amount -= part; start = end
        }
        return result
    }
}
