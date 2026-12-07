package rocks.aston.hongguotv.core.data.notifications

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.data.library.LibraryCodec
import rocks.aston.hongguotv.core.data.library.LibraryRemote
import rocks.aston.hongguotv.core.data.storage.*
import rocks.aston.hongguotv.core.model.*

/** Account-local discovered updates, bounded to the existing newest 200 items. */
class NotificationStore(private val disk: AtomicJsonStore, private val remote: LibraryRemote, private val current: () -> RequestContext, private val now: () -> Long = System::currentTimeMillis) {
    private val gate = Mutex()
    suspend fun inbox(context: RequestContext, refresh: Boolean): NotificationInbox = gate.withLock {
        fence(context)
        val previous = disk.read(path(context), ::empty).also(::validate)
        val popupSeen = popupSeen(context)
        if(!refresh) return@withLock payload(previous, popupSeen)
        val problems = mutableListOf<AppFailure>()
        suspend fun fetch(block: suspend () -> List<Drama>): List<Drama>? = try { block() } catch(cancel: CancellationException) { throw cancel } catch(error: AppException) { problems.add(error.failure); null } catch (_: Exception) { problems.add(AppFailure(FailureKind.NETWORK, "更新检查暂时失败", retryable = true)); null }
        val following = fetch { completeFollow(context) }
        val online = fetch { completeReservations(context, false) }
        val upcoming = fetch { completeReservations(context, true) }
        val saved = disk.update(path(context), ::empty, validate = ::validate) { before ->
            fence(context); validate(before)
            val first = before.number("last_check_at") == 0L; val items = before.array("items").toMutableList(); val cards = mutableMapOf<String, Drama>()
            var after = before
            fun append(item: JsonObject) { if(items.none { (it as? JsonObject)?.text("id") == item.text("id") }) items.add(item) }
            if(following != null) {
                val snapshots = buildJsonObject { following.distinctBy { it.seriesId }.forEach { drama ->
                    if(!validId(drama.seriesId) || drama.seriesId == "0") return@forEach
                    cards[drama.seriesId] = drama
                    val snapshot = buildJsonObject { put("title", drama.title); put("episode_count", drama.episodeCount); put("follow_update_time", drama.followUpdatedAtMs ?: 0) }
                    put(drama.seriesId, snapshot)
                    val old = before.obj("follow_snapshots")[drama.seriesId] as? JsonObject
                    if(!first && old != null && (old.number("episode_count") != drama.episodeCount.toLong() || old.number("follow_update_time") != (drama.followUpdatedAtMs ?: 0))) {
                        val message = if(drama.episodeCount > old.number("episode_count") && drama.episodeCount > 0) "《${drama.title}》更新到第${drama.episodeCount}集" else "《${drama.title}》有新内容"
                        append(buildJsonObject { put("id", "follow:${drama.seriesId}:${drama.episodeCount}:${drama.followUpdatedAtMs ?: 0}"); put("kind", "follow_update"); put("series_id", drama.seriesId); put("drama", LibraryCodec.encode(drama)); put("title", drama.title); put("episode", drama.episodeCount); put("message", message); put("created_at", now()); put("read", false) })
                    }
                } }
                after = after.fields("follow_snapshots" to snapshots)
            }
            if(online != null && upcoming != null) {
                val snapshots = buildJsonObject { (online + upcoming).forEach { drama ->
                    val id = drama.reservationId ?: return@forEach
                    cards.putIfAbsent(drama.seriesId, drama)
                    put(id, buildJsonObject { put("title", drama.title); put("series_id", drama.seriesId); put("upcoming", drama.upcoming); put("publish_at", drama.publishAtMs ?: 0) })
                    val old = before.obj("reservation_snapshots")[id] as? JsonObject
                    if(!first && old != null && old.flag("upcoming") && !drama.upcoming) append(buildJsonObject {
                        put("id", "reservation:$id"); put("kind", "reservation_online"); put("series_id", drama.seriesId); put("reservation_id", id); put("drama", LibraryCodec.encode(drama)); put("title", drama.title); put("message", "《${drama.title}》已上线，可以播放了"); put("created_at", now()); put("read", false)
                    })
                } }
                after = after.fields("reservation_snapshots" to snapshots)
            }
            val hydrated = items.takeLast(200).map { raw -> val item = raw as JsonObject; if(item["drama"] !is JsonObject) cards[item.text("series_id")]?.let { item.fields("drama" to LibraryCodec.encode(it)) } ?: item else item }
            after = after.fields("version" to JsonPrimitive(1), "items" to JsonArray(hydrated))
            if(problems.isEmpty()) after = after.fields("last_check_at" to JsonPrimitive(now()))
            after
        }
        payload(saved, popupSeen).copy(stale = problems.isNotEmpty(), failure = problems.firstOrNull())
    }

    suspend fun markRead(context: RequestContext, ids: Set<String>) {
        disk.update(path(context), ::empty, validate = ::validate) { before ->
            fence(context); validate(before)
            before.fields("items" to JsonArray(before.array("items").map { raw -> val item = raw as JsonObject; if(ids.isEmpty() || item.text("id") in ids) item.fields("read" to JsonPrimitive(true)) else item }))
        }
    }
    suspend fun markPopupsSeen(context: RequestContext, ids: Set<String>) {
        if(ids.any { it.isBlank() || it.length > 512 }) throw AppException(AppFailure(FailureKind.INVALID_INPUT, "提醒标识无效"))
        disk.update("web-preferences.json") { before ->
            fence(context)
            val key = "hongguo-notification-seen:${context.ownerId}"
            val previous = parseSeen(before.text(key)).toList()
            before.fields(key to JsonPrimitive(JsonArray((previous + ids).distinct().takeLast(220).map(::JsonPrimitive)).toString()))
        }
    }
    private suspend fun popupSeen(context: RequestContext): Set<String> {
        val saved = disk.read("web-preferences.json")
        return parseSeen(saved.text("hongguo-notification-seen:${context.ownerId}"))
    }
    private fun parseSeen(value: String): Set<String> = runCatching { (Json.parseToJsonElement(value) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.toSet().orEmpty() }.getOrDefault(emptySet())
    private suspend fun completeFollow(context: RequestContext): List<Drama> {
        val result = linkedMapOf<String, Drama>(); var cursor = ""; val seen = hashSetOf<String>()
        repeat(10) {
            val page = remote.followPage(context, cursor); page.items.forEach { result.putIfAbsent(it.seriesId, it) }
            if(!page.hasMore) return result.values.toList()
            val next = (page.nextCursor as? PageCursor.Opaque)?.value ?: incomplete()
            if(!seen.add(next)) incomplete(); cursor = next
        }
        incomplete()
    }
    private suspend fun completeReservations(context: RequestContext, upcoming: Boolean): List<Drama> {
        val result = linkedMapOf<String, Drama>(); var offset = 0L; var session: String? = null
        repeat(10) {
            val page = remote.reservationPage(context, upcoming, offset, session)
            page.items.forEach { it.reservationId?.let { id -> result.putIfAbsent(id, it) } }
            if(!page.hasMore) return result.values.toList()
            val cursor = page.nextCursor as? PageCursor.Subscription ?: incomplete(); if(cursor.offset <= offset) incomplete(); offset = cursor.offset; session = cursor.sessionId
        }
        incomplete()
    }
    private fun payload(data: JsonObject, seen: Set<String>): NotificationInbox {
        val items = data.array("items").takeLast(200).map { raw -> val row = raw as JsonObject; NotificationItem(row.text("id"), when(row.text("kind")) { "follow_update" -> NotificationKind.SERIES_UPDATE; "reservation_online" -> NotificationKind.RESERVATION; "system" -> NotificationKind.SYSTEM; else -> NotificationKind.UNKNOWN }, row.text("title"), row.text("message"), row.number("created_at"), row.flag("read"), row.text("series_id").ifEmpty { null }, row.text("reservation_id").ifEmpty { null }, (row["drama"] as? JsonObject)?.let(LibraryCodec::drama), (row["episode"] as? JsonPrimitive)?.intOrNull, row.text("id") in seen) }
        return NotificationInbox(items.sortedByDescending { it.createdAtMs }, items.count { !it.read }, data.number("last_check_at").takeIf { it > 0 })
    }
    private fun empty(): JsonObject = buildJsonObject { put("version", 1); put("follow_snapshots", JsonObject(emptyMap())); put("reservation_snapshots", JsonObject(emptyMap())); put("items", JsonArray(emptyList())); put("last_check_at", 0) }
    private fun validate(data: JsonObject) {
        if(data.number("version") !in 0..1 || (data["items"] != null && data["items"] != JsonNull && data["items"] !is JsonArray) || data.array("items").any { it !is JsonObject }) storageFailure("更新提醒记录无效")
        listOf("follow_snapshots", "reservation_snapshots").forEach { key ->
            if(data[key] != null && data[key] != JsonNull && data[key] !is JsonObject) storageFailure("更新提醒快照无效")
            if(data.obj(key).values.any { it !is JsonObject }) storageFailure("更新提醒快照无效")
        }
    }
    private fun path(context: RequestContext): String { if(context.isGuest || !validId(context.ownerId)) throw AppException(AppFailure(FailureKind.LOGIN_REQUIRED, "请先登录")); return "accounts/${context.ownerId}/notifications.json" }
    private fun fence(context: RequestContext) { if(context != current()) throw AppException(AppFailure(FailureKind.SESSION_CHANGED, "账号已切换")) }
    private fun incomplete(): Nothing = throw AppException(AppFailure(FailureKind.INVALID_DATA, "更新列表分页未完整读取"))
}
