package rocks.aston.hongguotv.core.data.library

import java.math.BigInteger
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.data.storage.*
import rocks.aston.hongguotv.core.model.*

/** Membership, progress, local exclusions and the durable outbox always share one commit. */
class LibraryStore(private val disk: AtomicJsonStore, private val current: () -> RequestContext, private val now: () -> Long = System::currentTimeMillis) {
    /** Validate the destination namespace before credentials switch; this never changes ownership. */
    suspend fun prepareOwner(ownerId: String) {
        val value = disk.read(libraryPath(ownerId)) { LibraryCodec.empty(ownerId) }
        LibraryCodec.validate(value, ownerId)
    }
    internal suspend fun read(context: RequestContext): JsonObject {
        requireCurrent(context, current)
        return disk.read(libraryPath(context.ownerId)) { LibraryCodec.empty(context.ownerId) }.also { LibraryCodec.validate(it, context.ownerId) }
    }
    internal suspend fun update(context: RequestContext, transform: (JsonObject) -> JsonObject): JsonObject =
        disk.update(libraryPath(context.ownerId), { LibraryCodec.empty(context.ownerId) }, validate = { LibraryCodec.validate(it, context.ownerId) }) {
            requireCurrent(context, current); LibraryCodec.validate(it, context.ownerId)
            transform(it).fields("owner_id" to JsonPrimitive(context.ownerId))
        }

    suspend fun entries(context: RequestContext): List<LibraryEntry> = LibraryCodec.entries(read(context))
    suspend fun saveProgress(context: RequestContext, progress: PlaybackProgress): JsonObject {
        validDrama(progress.drama)
        if (progress.episode !in 1..10000 || !validId(progress.videoId) || progress.videoId == "0" ||
            progress.positionMs !in 0..86_400_000L || progress.durationMs !in 0..86_400_000L || progress.playedAtMs <= 0) invalidLibrary("播放进度无效")
        return update(context) { before ->
            val entries = LibraryCodec.entries(before).toMutableList()
            val index = entries.indexOfFirst { it.drama.seriesId == progress.drama.seriesId }
            val old = entries.getOrNull(index) ?: LibraryEntry(progress.drama)
            val value = old.copy(drama = LibraryCodec.clean(progress.drama), episode = progress.episode, videoId = progress.videoId,
                positionMs = progress.positionMs, durationMs = progress.durationMs, completed = progress.completed, lastPlayedAtMs = progress.playedAtMs)
            if (index < 0) entries.add(value) else entries[index] = value
            var after = replaceEntries(before, entries)
            if (!context.isGuest) after = enqueue(after, "progress", value, false)
            after
        }
    }

    suspend fun favorite(context: RequestContext, drama: Drama, favorite: Boolean): JsonObject {
        validDrama(drama)
        return update(context) { before ->
            val entries = LibraryCodec.entries(before).toMutableList(); val index = entries.indexOfFirst { it.drama.seriesId == drama.seriesId }
            val value = (entries.getOrNull(index) ?: LibraryEntry(drama)).copy(drama = LibraryCodec.clean(drama), favoriteAtMs = if (favorite) now() else 0)
            if (index < 0) entries.add(value) else entries[index] = value
            var after = replaceEntries(before, entries)
            if (!context.isGuest) after = enqueue(after, "favorite", value, favorite)
            after
        }
    }

    /** Called only after authenticated upstream confirmation. No historical like is ever uploaded. */
    suspend fun confirmedLike(context: RequestContext, drama: Drama, videoId: String, episode: Int, liked: Boolean): JsonObject = update(context) { before ->
        validDrama(drama)
        if (!validId(videoId) || videoId == "0" || episode !in 1..10000) invalidLibrary("缺少当前播放集")
        val entries = LibraryCodec.entries(before).toMutableList(); val index = entries.indexOfFirst { it.drama.seriesId == drama.seriesId }
        val previous = entries.getOrNull(index) ?: LibraryEntry(drama)
        val videos = previous.likedVideos.filter { it.videoId != videoId }.toMutableList()
        if (liked) videos.add(LikedVideo(videoId, episode, now()))
        val value = previous.copy(drama = LibraryCodec.clean(drama), likedAtMs = videos.maxOfOrNull { it.likedAtMs } ?: 0, likedVideos = videos)
        if (index < 0) entries.add(value) else entries[index] = value
        val cloud = before.obj("cloud"); val hidden = cloud.obj("hidden").without("likes:${drama.seriesId}")
        replaceEntries(before, entries).fields("cloud" to cloud.fields("hidden" to hidden))
    }

    suspend fun remove(context: RequestContext, kind: LibraryKind, ids: Set<String>?): JsonObject {
        val key = kindKey(kind)
        if (ids != null && ids.any { !validId(it) || it == "0" }) invalidLibrary("剧集身份无效")
        return update(context) { before ->
            val entries = LibraryCodec.entries(before)
            var after = replaceEntries(before, entries.map { entry -> if (ids != null && entry.drama.seriesId !in ids) entry else when (kind) {
                LibraryKind.HISTORY -> entry.copy(episode = 0, videoId = "", positionMs = 0, durationMs = 0, completed = false, lastPlayedAtMs = 0)
                LibraryKind.FAVORITES -> entry.copy(favoriteAtMs = 0)
                LibraryKind.LIKES -> entry.copy(likedAtMs = 0, likedVideos = emptyList())
                else -> entry
            } })
            if (!context.isGuest) {
                val hidden = before.obj("cloud").obj("hidden").toMutableMap()
                entries.filter { ids == null || it.drama.seriesId in ids }.forEach { hidden["$key:${it.drama.seriesId}"] = JsonPrimitive(now()) }
                val trimmed = hidden.entries.sortedByDescending { (it.value as? JsonPrimitive)?.longOrNull ?: 0 }.take(2000).associate { it.toPair() }
                after = after.fields("cloud" to after.obj("cloud").fields("hidden" to JsonObject(trimmed)))
                // Preserve the existing distinction: clearing a shelf is a local exclusion;
                // removing individual favorites explicitly sends uncollect operations.
                if (kind == LibraryKind.FAVORITES && ids != null) entries.filter { it.drama.seriesId in ids }.forEach {
                    after = enqueue(after, "favorite", it.copy(favoriteAtMs = 0), false, clearHidden = false)
                }
            }
            after
        }
    }

    internal suspend fun mergeCloud(context: RequestContext, remote: List<LibraryEntry>): JsonObject = update(context) { before ->
        val cloud = before.obj("cloud"); val remoteById = remote.associateBy { it.drama.seriesId }
        val pending = cloud.array("pending").filter { raw ->
            val op = raw as? JsonObject ?: storageFailure(); val entry = LibraryCodec.entry(op.obj("entry"))
            !(op.text("kind") == "progress" && (remoteById[op.text("series_id")]?.lastPlayedAtMs ?: 0) > entry.lastPlayedAtMs && cloud.obj("hidden").number("history:${op.text("series_id")}") == 0L)
        }
        val pendingKeys = pending.map { (it as JsonObject).text("kind") + ":" + it.text("series_id") }.toSet()
        val entries = LibraryCodec.entries(before).associateBy { it.drama.seriesId }.toMutableMap()
        remote.forEach { r ->
            val id = r.drama.seriesId; var value = entries[id] ?: LibraryEntry(LibraryCodec.clean(r.drama))
            if ((value.drama.title.isEmpty() || value.drama.metadataPending) && !r.drama.metadataPending) value = value.copy(drama = LibraryCodec.clean(r.drama))
            if ("progress:$id" !in pendingKeys && cloud.obj("hidden").number("history:$id") == 0L && r.lastPlayedAtMs > value.lastPlayedAtMs)
                value = r.copy(drama = LibraryCodec.clean(r.drama), favoriteAtMs = value.favoriteAtMs, likedAtMs = value.likedAtMs, likedVideos = value.likedVideos)
            if ("favorite:$id" !in pendingKeys && cloud.obj("hidden").number("favorites:$id") == 0L) value = value.copy(favoriteAtMs = r.favoriteAtMs)
            entries[id] = value
        }
        entries.replaceAll { id, value -> if (id !in remoteById && "favorite:$id" !in pendingKeys) value.copy(favoriteAtMs = 0) else value }
        replaceEntries(before, entries.values.toList()).fields("cloud" to cloud.fields("pending" to JsonArray(pending)))
    }

    internal suspend fun mergeLikes(context: RequestContext, remote: List<LibraryEntry>, accept: () -> Boolean): JsonObject = update(context) { before ->
        if (!accept()) return@update before
        val entries = LibraryCodec.entries(before).associateBy { it.drama.seriesId }.mapValues { it.value.copy(likedAtMs = 0, likedVideos = emptyList()) }.toMutableMap()
        remote.forEach { r -> if (before.obj("cloud").obj("hidden").number("likes:${r.drama.seriesId}") == 0L) {
            val old = entries[r.drama.seriesId] ?: LibraryEntry(r.drama)
            entries[r.drama.seriesId] = old.copy(drama = if (old.drama.title.isEmpty() || old.drama.metadataPending) r.drama else old.drama, likedAtMs = r.likedAtMs, likedVideos = r.likedVideos)
        } }
        replaceEntries(before, entries.values.toList())
    }

    suspend fun guestHistoryAvailability(context: RequestContext): GuestHistoryAvailability {
        val guest = disk.read("library.json") { LibraryCodec.empty("") }.also { LibraryCodec.validate(it, "") }
        val source = guestEntries(guest)
        return GuestHistoryAvailability(source.size, if (context.isGuest) 0 else candidates(source, read(context)).size)
    }

    suspend fun importGuestHistory(context: RequestContext): GuestHistoryImport {
        if (context.isGuest) loginRequired()
        val guest = disk.read("library.json") { LibraryCodec.empty("") }.also { LibraryCodec.validate(it, "") }
        var imported = 0; var remaining = 0
        update(context) { before ->
            var after = before
            candidates(guestEntries(guest), before).forEach { source ->
                val pending = after.obj("cloud").array("pending")
                val canReplace = pending.any { (it as? JsonObject)?.let { op -> op.text("kind") == "progress" && op.text("series_id") == source.drama.seriesId } == true }
                if (pending.size >= 2000 && !canReplace) remaining++ else {
                    val entries = LibraryCodec.entries(after).associateBy { it.drama.seriesId }.toMutableMap()
                    val old = entries[source.drama.seriesId]
                    val value = source.copy(favoriteAtMs = old?.favoriteAtMs ?: 0, likedAtMs = old?.likedAtMs ?: 0, likedVideos = old?.likedVideos.orEmpty())
                    entries[source.drama.seriesId] = value
                    after = enqueue(replaceEntries(after, entries.values.toList()), "progress", value, false)
                    val cloud = after.obj("cloud")
                    after = after.fields("cloud" to cloud.fields("guest_history" to cloud.obj("guest_history").fields(source.drama.seriesId to JsonPrimitive(source.lastPlayedAtMs))))
                    imported++
                }
            }
            if (imported == 0 && remaining > 0) invalidLibrary("待同步记录已满，请先完成同步，再合并登录前记录")
            after
        }
        return GuestHistoryImport(imported, remaining)
    }

    private fun candidates(source: List<LibraryEntry>, account: JsonObject): List<LibraryEntry> {
        val latest = LibraryCodec.entries(account).groupBy { it.drama.seriesId }.mapValues { it.value.maxOf { e -> e.lastPlayedAtMs } }
        val cloud = account.obj("cloud")
        return source.filter { it.lastPlayedAtMs > (latest[it.drama.seriesId] ?: 0) && it.lastPlayedAtMs > cloud.obj("guest_history").number(it.drama.seriesId) && it.lastPlayedAtMs > cloud.obj("hidden").number("history:${it.drama.seriesId}") }
    }
    private fun guestEntries(data: JsonObject): List<LibraryEntry> = LibraryCodec.entries(data).filter { e ->
        validId(e.drama.seriesId) && e.drama.seriesId != "0" && e.drama.title.isNotEmpty() && validId(e.videoId) && e.videoId != "0" && e.episode in 1..10000 && e.lastPlayedAtMs > 0 && e.positionMs in 0..86_400_000L && e.durationMs in 0..86_400_000L
    }.groupBy { it.drama.seriesId }.map { it.value.maxBy { e -> e.lastPlayedAtMs } }.sortedBy { it.drama.seriesId }

    private fun enqueue(data: JsonObject, kind: String, entry: LibraryEntry, value: Boolean, clearHidden: Boolean = true): JsonObject {
        val cloud = data.obj("cloud"); val sequence = try { BigInteger(cloud.text("sequence", "0")).add(BigInteger.ONE) } catch (_: NumberFormatException) { storageFailure("本地同步序号无效") }
        if (sequence.signum() <= 0 || sequence.bitLength() > 64) storageFailure("本地同步序号无效")
        val op = buildJsonObject { put("sequence", JsonPrimitive(sequence.toString().toBigDecimal())); put("kind", kind); put("series_id", entry.drama.seriesId); put("value", value); put("entry", LibraryCodec.encode(entry)) }
        val pending = cloud.array("pending").toMutableList()
        val index = pending.indexOfFirst { (it as? JsonObject)?.let { p -> p.text("kind") == kind && p.text("series_id") == entry.drama.seriesId } == true }
        if (index >= 0) pending[index] = op else { if (pending.size >= 2000) invalidLibrary("待同步记录过多，请先恢复网络并同步"); pending.add(op) }
        val hidden = if (clearHidden) cloud.obj("hidden").without((if (kind == "progress") "history:" else "favorites:") + entry.drama.seriesId) else cloud.obj("hidden")
        return data.fields("cloud" to cloud.fields("sequence" to JsonPrimitive(sequence.toString().toBigDecimal()), "pending" to JsonArray(pending), "hidden" to hidden))
    }

    private fun replaceEntries(data: JsonObject, values: List<LibraryEntry>): JsonObject {
        val old = data.array("entries").mapNotNull { it as? JsonObject }.associateBy { it.obj("drama").text("series_id") }
        return data.fields("entries" to JsonArray(values.filter { it.lastPlayedAtMs > 0 || it.favoriteAtMs > 0 || it.likedAtMs > 0 }.map { LibraryCodec.encode(it, old[it.drama.seriesId] ?: JsonObject(emptyMap())) }))
    }
    private fun validDrama(drama: Drama) { if (!validId(drama.seriesId) || drama.seriesId == "0" || drama.title.isEmpty()) invalidLibrary("短剧信息无效") }
    private fun kindKey(kind: LibraryKind) = when (kind) { LibraryKind.HISTORY -> "history"; LibraryKind.FAVORITES -> "favorites"; LibraryKind.LIKES -> "likes"; else -> invalidLibrary("记录类型无效") }
}

internal fun loginRequired(): Nothing = throw AppException(AppFailure(FailureKind.LOGIN_REQUIRED, "请先登录"))
