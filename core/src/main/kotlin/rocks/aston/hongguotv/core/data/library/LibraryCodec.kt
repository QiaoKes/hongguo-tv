package rocks.aston.hongguotv.core.data.library

import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.data.storage.*
import rocks.aston.hongguotv.core.data.catalog.coverFallback
import rocks.aston.hongguotv.core.model.*

/** Existing version-one disk schema: positions are seconds; domain values are milliseconds. */
internal object LibraryCodec {
    fun empty(owner: String): JsonObject = buildJsonObject {
        put("version", 1); put("owner_id", owner); put("entries", JsonArray(emptyList()))
    }

    fun validate(value: JsonObject, owner: String) {
        if (value.number("version") != 1L || (value["entries"] !is JsonArray && value["entries"] != JsonNull) ||
            (value.text("owner_id").isNotEmpty() && value.text("owner_id") != owner)) storageFailure("本地记录身份或版本无效")
        value.array("entries").forEach { entry ->
            val row = entry as? JsonObject ?: storageFailure("本地记录格式无效")
            if (row["drama"] !is JsonObject) storageFailure("本地剧集记录无效")
            for (field in listOf("episode", "last_played_at", "favorite_at", "liked_at")) {
                if (row[field] != null && (row[field] as? JsonPrimitive)?.longOrNull == null) storageFailure("本地记录时间或集数无效")
            }
            if (row["liked_videos"] != null && row["liked_videos"] != JsonNull && row["liked_videos"] !is JsonArray) storageFailure("本地点赞记录无效")
            row.array("liked_videos").forEach { raw ->
                val video = raw as? JsonObject ?: storageFailure("本地点赞记录无效")
                if (!validId(video.text("video_id")) || (video["liked_at"] as? JsonPrimitive)?.longOrNull == null) storageFailure("本地点赞记录无效")
            }
            for (field in listOf("position", "duration")) {
                val number = (row[field] as? JsonPrimitive)?.doubleOrNull
                // Old cloud sync persisted series durations beyond one day, in seconds.
                if (row[field] != null && (number == null || !number.isFinite() || number < 0 || field == "position" && number > 86400)) storageFailure("本地播放进度无效")
            }
        }
        val cloud = value["cloud"]
        if (cloud != null && cloud != JsonNull && cloud !is JsonObject) storageFailure("本地同步记录无效")
        if (cloud is JsonObject) {
            if (cloud["pending"] != null && cloud["pending"] != JsonNull && cloud["pending"] !is JsonArray) storageFailure("本地同步队列无效")
            cloud.array("pending").forEach { raw ->
                val op = raw as? JsonObject ?: storageFailure("本地同步队列无效")
                if (op.text("kind") !in setOf("progress", "favorite") || !validId(op.text("series_id")) || op["entry"] !is JsonObject || !Regex("[0-9]{1,20}").matches(op.text("sequence"))) storageFailure("本地同步队列无效")
                validate(empty(owner).fields("entries" to JsonArray(listOf(op.obj("entry")))), owner)
            }
            listOf("hidden", "guest_history").forEach { key ->
                if (cloud[key] != null && cloud[key] != JsonNull && cloud[key] !is JsonObject) storageFailure("本地同步标记无效")
                cloud.obj(key).values.forEach { if ((it as? JsonPrimitive)?.longOrNull == null) storageFailure("本地同步标记无效") }
            }
        }
    }

    fun entries(value: JsonObject): List<LibraryEntry> = value.array("entries").map { entry(it as JsonObject) }
    fun entry(row: JsonObject) = LibraryEntry(
        drama(row.obj("drama")), row.number("episode").toInt(), row.text("video_id"),
        row.legacyMilliseconds("position"), row.legacyMilliseconds("duration"),
        row.flag("completed"), row.number("last_played_at"), row.number("favorite_at"), row.number("liked_at"),
        row.array("liked_videos").mapNotNull { (it as? JsonObject)?.let { v -> LikedVideo(v.text("video_id"), v.number("episode").toInt(), v.number("liked_at")) } },
    )

    fun encode(value: LibraryEntry, previous: JsonObject = JsonObject(emptyMap())): JsonObject = previous.fields(
        "drama" to encode(value.drama, previous.obj("drama")), "episode" to JsonPrimitive(value.episode),
        "video_id" to JsonPrimitive(value.videoId), "position" to JsonPrimitive(value.positionMs / 1000.0),
        "duration" to JsonPrimitive(value.durationMs / 1000.0), "completed" to JsonPrimitive(value.completed),
        "last_played_at" to JsonPrimitive(value.lastPlayedAtMs), "favorite_at" to JsonPrimitive(value.favoriteAtMs),
        "liked_at" to JsonPrimitive(value.likedAtMs), "liked_videos" to JsonArray(value.likedVideos.map { v -> buildJsonObject {
            put("video_id", v.videoId); put("episode", v.episode); put("liked_at", v.likedAtMs)
        } }),
    )

    fun drama(row: JsonObject): Drama = Drama(
        seriesId = row.text("series_id"), title = row.text("title"), cover = row.text("cover"), coverFallback = coverFallback(row.text("cover")) ?: row.text("cover_fallback").ifEmpty { null },
        intro = row.text("intro"), score = row.text("score").ifEmpty { null }, playCount = row.optionalLong("play_count"),
        episodeCount = row.number("episode_count").toInt(), accessibleEpisodeCount = row.optionalLong("accessible_episode_cnt")?.toInt(),
        tags = row.array("tags").mapNotNull { (it as? JsonPrimitive)?.content }, rank = row.optionalLong("rank")?.toInt(),
        rankBadge = row.text("rank_badge").ifEmpty { null }, heat = row.text("heat").ifEmpty { null },
        favoriteText = row.text("favorite_text").ifEmpty { null }, likeText = row.text("like_text").ifEmpty { null },
        statusTags = row.array("status_tags").mapNotNull { (it as? JsonPrimitive)?.content }, seasonIndex = row.optionalLong("season_index")?.toInt(),
        multiSeason = row.flag("is_multi_season"), reservationId = row.text("reservation_id").ifEmpty { null }, upcoming = row.flag("upcoming"),
        reserved = row.flag("reserved"), publishAtMs = row.optionalLong("publish_time"), publishText = row.text("publish_text").ifEmpty { null },
        actorId = row.text("actor_id").ifEmpty { null }, metadataPending = row.flag("metadata_pending"), contentType = row.text("content_type", "1004"),
        videoCategoryType = row.text("video_category_type").ifEmpty { null }, followingUpdate = row.flag("following_update"), followed = row.flag("followed"),
        followCount = row.optionalLong("follow_count"), updateFrequency = row.text("show_update_frequency").ifEmpty { null },
        followUpdatedAtMs = row.optionalLong("follow_update_time"), latestWatchedEpisode = row.optionalLong("latest_watched_episode")?.toInt(),
        hasWatchedLatest = row.flag("has_watched_latest_episode"), seriesStatus = row.text("series_status").ifEmpty { null },
        playable = (row["playable"] as? JsonPrimitive)?.booleanOrNull,
    )

    fun clean(value: Drama): Drama = value.copy(videoId = null, videoIds = emptyList(), episodes = emptyList(), coverFallback = coverFallback(value.cover) ?: value.coverFallback,
        intro = value.intro.codePoints().limit(1000).toArray().let { String(it, 0, it.size) }, tags = value.tags.take(8))

    fun encode(value: Drama, previous: JsonObject = JsonObject(emptyMap())): JsonObject {
        val v = clean(value)
        return buildJsonObject {
            previous.filterKeys { it !in setOf("vid", "vid_list", "episodes") }.forEach { (k, x) -> put(k, x) }
            put("series_id", v.seriesId); put("title", v.title); put("cover", v.cover); put("intro", v.intro)
            v.coverFallback?.let { put("cover_fallback", it) }; v.score?.let { put("score", it) }; v.playCount?.let { put("play_count", it) }
            put("episode_count", v.episodeCount); v.accessibleEpisodeCount?.let { put("accessible_episode_cnt", it) }
            put("tags", JsonArray(v.tags.map(::JsonPrimitive))); v.rank?.let { put("rank", it) }; v.rankBadge?.let { put("rank_badge", it) }
            v.heat?.let { put("heat", it) }; v.favoriteText?.let { put("favorite_text", it) }; v.likeText?.let { put("like_text", it) }
            put("status_tags", JsonArray(v.statusTags.map(::JsonPrimitive))); v.seasonIndex?.let { put("season_index", it) }; put("is_multi_season", v.multiSeason)
            v.reservationId?.let { put("reservation_id", it) }; put("upcoming", v.upcoming); put("reserved", v.reserved)
            v.publishAtMs?.let { put("publish_time", it) }; v.publishText?.let { put("publish_text", it) }; v.actorId?.let { put("actor_id", it) }
            put("metadata_pending", v.metadataPending); put("content_type", v.contentType); v.videoCategoryType?.let { put("video_category_type", it) }
            put("following_update", v.followingUpdate); put("followed", v.followed); v.followCount?.let { put("follow_count", it) }
            v.updateFrequency?.let { put("show_update_frequency", it) }; v.followUpdatedAtMs?.let { put("follow_update_time", it) }
            v.latestWatchedEpisode?.let { put("latest_watched_episode", it) }; put("has_watched_latest_episode", v.hasWatchedLatest)
            v.seriesStatus?.let { put("series_status", it) }
            v.playable?.let { put("playable", it) }
        }
    }
}

internal fun JsonObject.optionalLong(name: String): Long? = (get(name) as? JsonPrimitive)?.longOrNull
private fun JsonObject.legacyMilliseconds(name: String): Long = (get(name) as? JsonPrimitive)?.content?.let {
    try { BigDecimal(it).multiply(BigDecimal(1000)).setScale(0, RoundingMode.HALF_UP).longValueExact() }
    catch (_: NumberFormatException) { storageFailure("本地播放进度无效") }
    catch (_: ArithmeticException) { storageFailure("本地播放进度无效") }
} ?: 0L
internal fun invalidLibrary(message: String): Nothing = throw AppException(AppFailure(FailureKind.INVALID_INPUT, message))
internal fun requireCurrent(context: RequestContext, current: () -> RequestContext) {
    if (context != current()) throw AppException(AppFailure(FailureKind.SESSION_CHANGED, "账号已切换，请重新打开页面"))
}
internal fun libraryPath(owner: String): String {
    if (owner.isEmpty()) return "library.json"
    if (!validId(owner) || owner == "0") invalidLibrary("账号身份无效")
    return "accounts/$owner/library.json"
}
