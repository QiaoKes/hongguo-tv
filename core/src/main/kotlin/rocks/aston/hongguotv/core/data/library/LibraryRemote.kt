package rocks.aston.hongguotv.core.data.library

import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.data.catalog.normalizeDrama
import rocks.aston.hongguotv.core.data.catalog.reservationDrama
import rocks.aston.hongguotv.core.data.storage.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*

/** Endpoint-owned signed adapters. Only complete validated snapshots may reconcile membership. */
class LibraryRemote(private val api: HongguoApi, private val credentials: CredentialProvider, private val now: () -> Long = System::currentTimeMillis) {
    internal suspend fun pull(context: RequestContext, local: List<LibraryEntry>): List<LibraryEntry> {
        val old = local.associateBy { it.drama.seriesId }; val result = linkedMapOf<String, LibraryEntry>()
        var offset = 0L; val seen = hashSetOf<String>()
        for (page in 0 until 200) {
            val data = get(context, "/reading/bookapi/read_history/list/v", mapOf("limit" to "0", "offset" to "$offset", "book_type" to "2", "full_field" to "false", "query_soft_deleted" to "false", "last_min_read_timestamp_ms" to "0", "is_first_load" to "${offset == 0L}")).data()
            val rows = data.requiredArray("data_list")
            unique(rows, seen)
            rows.forEach { raw ->
                val row = raw as? JsonObject ?: bad("云端历史条目无效"); val id = row.text("book_id_str"); checkId(id)
                if (row.wireBool("is_delete")) return@forEach
                val episode = row.number("vid_index").toInt(); val position = row.number("current_play_position"); val duration = row.number("duration"); val stamp = row.number("read_timestamp_ms")
                if (episode !in 1..10000 || position !in 0..86_400_000L || duration !in 0..86_400_000L || stamp <= 0) return@forEach
                var drama = Drama(id, row.text("book_name"), row.text("thumb_url"), episodeCount = row.number("episode_cnt").toInt(), seasonIndex = row.number("season_index").toInt().takeIf { it > 0 }, multiSeason = row.wireBool("is_multi_season"))
                val previous = old[id]
                if (previous != null) { if(drama.title.isEmpty()) drama = previous.drama; drama = drama.copy(seasonIndex = row.number("season_index").toInt().takeIf { it > 0 } ?: drama.seasonIndex ?: previous.drama.seasonIndex, multiSeason = drama.multiSeason || previous.drama.multiSeason) }
                val entry = LibraryEntry(drama, episode, row.text("vid"), position, if(duration == 0L && previous?.episode == episode) previous.durationMs else duration, lastPlayedAtMs = stamp)
                if (stamp > (result[id]?.lastPlayedAtMs ?: 0)) result[id] = entry
            }
            if (!data.requiredBool("has_more")) break
            if (rows.isEmpty() || page == 199) bad("云端历史分页未完整读取")
            offset = data.number("next_offset").takeIf { it > offset } ?: (offset + 500)
        }
        val favorites = get(context, "/reading/bookapi/bookshelf/video/list/v", mapOf("target_user_id" to context.ownerId)).data().requiredArray("video_shelf_info")
        favorites.forEachIndexed { index, raw ->
            val row = raw as? JsonObject ?: bad("云端收藏条目无效"); val id = row.text("series_id"); checkId(id)
            val value = result[id] ?: old[id] ?: LibraryEntry(Drama(id, "", metadataPending = true))
            val stamp = epoch(row.number("collect_time")).takeIf { it > 0 } ?: (now() - index)
            result[id] = value.copy(favoriteAtMs = stamp)
        }
        val missing = result.values.filter { it.drama.title.isEmpty() || it.drama.metadataPending }.map { it.drama.seriesId }
        missing.chunked(20).forEach { ids ->
            val metadata = try {
                val body = buildJsonObject { put("dr_scene", "preload"); put("series_id", ids.joinToString(",")); put("biz_param", buildJsonObject { put("detail_page_version", 0); put("disable_digg_stat", false); put("disable_video_relate_book", false); put("need_all_video_definition", false); put("need_mp4_align", false); put("source", 7); put("use_os_player", false); put("use_server_dns", false) }) }
                post(context, "/novel/player/multi_video_detail/preload/v1", body).data()
            } catch (cancel: CancellationException) { throw cancel } catch (_: AppException) { JsonObject(emptyMap()) } catch (_: NetworkException) { JsonObject(emptyMap()) }
            ids.forEach { id ->
                val raw = metadata.obj(id).obj("video_data"); val card = normalizeDrama(raw)?.takeIf { it.seriesId == id && raw.text("series_title").isNotEmpty() }
                val value = result.getValue(id)
                result[id] = value.copy(drama = card ?: value.drama.copy(title = value.drama.title.ifEmpty { "剧集信息暂未加载" }, metadataPending = true))
            }
        }
        result.keys.sorted().chunked(200).forEach { ids ->
            val payload = post(context, "/reading/bookapi/read_progress/get/v", buildJsonObject { put("book_ids", buildJsonObject { put("2", JsonArray(ids.map(::numericId))) }) })
            val rows = (payload["video_data"] as? JsonArray) ?: payload.data().requiredArray("video_data")
            rows.forEach { raw ->
                val row = raw as? JsonObject ?: return@forEach; val id = row.text("series_id"); val oldEntry = result[id] ?: return@forEach
                val index = row.number("vid_index").toInt(); val stamp = epoch(row.number("last_watch_time"))
                var value = oldEntry.copy(drama = oldEntry.drama.copy(episodeCount = maxOf(oldEntry.drama.episodeCount, row.number("episode_count").toInt())))
                if(index in 1..10000 && (value.episode == 0 || stamp > value.lastPlayedAtMs)) {
                    if(value.episode != index) value = value.copy(videoId = "", positionMs = 0, durationMs = 0, completed = false)
                    value = value.copy(episode = index, lastPlayedAtMs = maxOf(value.lastPlayedAtMs, stamp))
                }
                result[id] = value
            }
        }
        return result.values.toList()
    }

    internal suspend fun upload(context: RequestContext, op: JsonObject) {
        val id = op.text("series_id"); checkId(id); val entry = LibraryCodec.entry(op.obj("entry"))
        if(op.text("kind") == "favorite") {
            post(context, "/reading/bookapi/bookshelf/video/update/v", buildJsonObject {
                put("is_cancelled", false); put("shark_extra", buildJsonObject { put("enter_from", "0"); put("previous_page", "0"); put("page_list", "0"); put("is_active_behavior", "1"); put("inactive_type", "0") })
                put("update_bookshelf_video_list", JsonArray(listOf(buildJsonObject { put("book_id", id); put("book_type", 2); put("modify_time", now()); put("video_shelf_operate_type", if(op.flag("value")) 0 else 1) })))
            }); return
        }
        if(op.text("kind") != "progress" || entry.episode !in 1..10000 || !validId(entry.videoId) || entry.videoId == "0") bad("云端播放进度无效")
        val row = buildJsonObject {
            put("book_id", numericId(id)); put("book_type", 2); put("vid", numericId(entry.videoId)); put("vid_index", entry.episode); put("chapter_index", 0)
            put("current_play_position", entry.positionMs); put("player_accumulate_total_time", entry.positionMs); put("read_timestamp_ms", entry.lastPlayedAtMs); put("update_timestamp_ms", entry.lastPlayedAtMs)
            listOf("is_delete", "is_interactive_game", "is_listen_mode", "user_digg", "use_soft_delete", "meet_guide_comment_tag", "user_playlet_comment_flag").forEach { put(it, false) }
            put("is_multi_season", if(entry.drama.multiSeason) 1 else 0); put("season_index", entry.drama.seasonIndex ?: 0); put("duration", entry.durationMs); put("episode_cnt", entry.drama.episodeCount)
            listOf("digged_count", "origin_novel_book_id", "recent_reads", "retain_video_play_time", "series_play_cnt", "tone_id").forEach { put(it, 0) }
        }
        post(context, "/reading/bookapi/read_history/update/v", buildJsonObject { put("update_datas", JsonArray(listOf(row))) })
        post(context, "/reading/bookapi/read_progress/upload/v", buildJsonObject { put("books", JsonArray(listOf(buildJsonObject {
            put("book_id", id); put("book_type", 2); put("item_id", entry.videoId); put("vid_index", entry.episode); put("current_play_time", entry.positionMs); put("player_cumulative_total_duration", entry.positionMs); put("read_timestamp_ms", entry.lastPlayedAtMs)
            listOf("progress_type", "channel_id", "cur_channel_id", "page_index", "page_progress_rate", "paragraph_offset", "tone_id").forEach { put(it, 0) }
            listOf("check_timestamp", "is_listen_mode", "is_local_book", "listen_and_read").forEach { put(it, false) }
        }))) })
    }

    internal suspend fun likes(context: RequestContext): List<LibraryEntry> {
        var offset = 0L; val seen = hashSetOf<String>(); val values = linkedMapOf<String, LibraryEntry>()
        for(page in 0 until 1000) {
            val data = get(context, "/reading/ugc/action/mget/v", mapOf("object_type_list" to "6,15,10", "action_type" to "3", "offset" to "$offset", "count" to "100")).data()
            val rows = data.requiredArray("mixed_data_list", nullable = true); val more = data.requiredBool("has_more"); unique(rows, seen)
            rows.forEachIndexed { index, raw ->
                val row = raw as? JsonObject ?: bad("点赞条目格式无效"); val video = row["video_data"] as? JsonObject ?: return@forEachIndexed
                val id = video.text("series_id"); val vid = video.text("vid"); checkId(id); checkId(vid)
                val detail = video.obj("video_detail"); val identity = detail.text("series_id_str").ifEmpty { detail.text("series_id") }
                if(identity.isNotEmpty() && identity != id) bad("点赞详情身份不一致")
                val card = normalizeDrama(detail.fields("series_id_str" to JsonPrimitive(id))) ?: Drama(id, "剧集信息暂未加载", metadataPending = true)
                val titlePresent = detail.text("series_title").ifEmpty { detail.text("title") }.isNotEmpty()
                val drama = card.copy(title = if(titlePresent) card.title else "剧集信息暂未加载", metadataPending = !titlePresent, cover = card.cover.ifEmpty { video.text("cover") }, episodeCount = maxOf(card.episodeCount, video.number("episode_cnt").toInt()))
                val old = values[id] ?: LibraryEntry(drama); val stamp = video.number("user_digg_timestamp_ms").takeIf { it > 0 } ?: (now() - page * 100 - index)
                if(old.likedVideos.none { it.videoId == vid }) values[id] = old.copy(likedVideos = old.likedVideos + LikedVideo(vid, video.number("vid_index").toInt(), stamp), likedAtMs = maxOf(old.likedAtMs, stamp))
            }
            if(!more) return values.values.toList()
            if(rows.isEmpty()) bad("点赞分页未完整读取")
            offset = data.number("next_offset").takeIf { it > offset } ?: offset + 100
        }
        bad("点赞分页未完整读取")
    }

    internal suspend fun setLike(context: RequestContext, series: String, vid: String, liked: Boolean) {
        checkId(series); checkId(vid)
        val snapshot = credentials.snapshot(context)
        val response = api.postJson(snapshot.asPassportSession(), "/novel/articleapi/do_action/v1/", buildJsonObject {
            put("action_category", 1); put("action_reason_remark", "like_click"); put("action_type", if(liked) 3 else 4); put("object_id", vid); put("object_type", 6)
            put("business_param", buildJsonObject { put("book_id", 0); put("has_aigc_content", false); put("modify_count", 0); put("shark_param", shark()); put("video_id", series) })
        })
        credentials.commitResponse(snapshot, response)
        if(response.payload.text("code") !in setOf("0", "101045", "101046") || response.payload.obj("data").text("error_code").let { it.isNotEmpty() && it !in setOf("0", "101045", "101046") }) bad("红果未确认点赞操作")
    }

    suspend fun followPage(context: RequestContext, cursor: String = ""): Page<Drama> {
        val data = get(context, "/reading/user/subscribe/list/v1/", mapOf("cursor" to cursor, "count" to "20", "tab_type" to "14")).data()
        val raw = listOf("mix_data", "follow_update_list", "subscribe_items").firstNotNullOfOrNull { data[it] as? JsonArray } ?: bad("追更响应缺少列表")
        val items = raw.mapNotNull { value ->
            var row = (value as? JsonObject)?.let { it["video_data"] as? JsonObject ?: it } ?: return@mapNotNull null
            if(row["common"] is JsonObject) {
                val expand = row.obj("expand"); val combined = row.obj("common").toMutableMap().apply { putAll(expand); putAll(expand.obj("extra")); putAll(expand.obj("update_info")) }
                val fallback = row.text("video_id").ifEmpty { row.text("video_id_str") }; if(combined["series_id"] == null && combined["series_id_str"] == null) combined["series_id"] = JsonPrimitive(fallback)
                row = JsonObject(combined)
            }
            normalizeDrama(row)?.takeIf { validId(it.seriesId) && it.seriesId != "0" }?.copy(followingUpdate = true, followed = true)
        }
        val next = data.text("cursor").ifEmpty { data.text("next_cursor") }.ifEmpty { data.obj("follow_list_info").text("cursor") }.ifEmpty { data.obj("comment_list_info").text("cursor") }
        val more = data.wireBool("has_more") || data.obj("follow_list_info").wireBool("has_more") || data.obj("comment_list_info").wireBool("has_more")
        if(more && (next.isEmpty() || next == cursor)) bad("追更分页游标未前进")
        return Page(items, if(more) PageCursor.Opaque("follow:${context.ownerId}", "follow", next) else null)
    }

    suspend fun reservationPage(context: RequestContext, upcoming: Boolean, offset: Long = 0, session: String? = null): Page<Drama> {
        val query = mutableMapOf("offset" to "$offset", "subscribe_offset" to "0", "tab_type" to "13", "subscribe_order_type" to "0", "swipe_type" to "0", "need_calendar_schema" to "false", "limit" to "20", "is_online" to "${!upcoming}")
        session?.takeIf { it.isNotEmpty() }?.let { query["session_id"] = it }
        val data = get(context, "/reading/user/subscribe/list/v1/", query).data(); val rows = data.requiredArray("subscribe_items")
        val items = rows.mapNotNull(::reservationDrama).map { it.copy(reserved = true) }; val more = data.requiredBool("has_more")
        // Empty pages can still advance the server's snapshot. Only populated pages
        // have the official client's fallback stride when next_offset is omitted.
        val next = data.number("next_offset").takeIf { it > offset }
            ?: if(rows.isNotEmpty() && offset <= Long.MAX_VALUE - 20) offset + 20 else offset
        if(more && next <= offset) bad("预约分页游标未前进")
        return Page(items, if(more) PageCursor.Subscription("reservation:${context.ownerId}:$upcoming", next, data.text("session_id").ifEmpty { null }, 0) else null)
    }

    suspend fun setFollow(context: RequestContext, drama: Drama, followed: Boolean): FollowState {
        checkId(drama.seriesId)
        post(context, "/reading/user/subscribe/delete/v", buildJsonObject { put("series_id", drama.seriesId); put("book_id", drama.seriesId); put("book_type", 2); put("op_type", if(followed) 1 else 2) })
        return FollowState(drama.seriesId, followed, drama.followCount)
    }
    suspend fun setReservation(context: RequestContext, drama: Drama, reserved: Boolean): ReservationState {
        val id = drama.reservationId ?: invalidLibrary("预约项目身份缺失"); checkId(id)
        post(context, "/reading/bookapi/search/uncover_subscribe/v", buildJsonObject { put("item_id", numericId(id)); put("item_type", 1); put("op_type", if(reserved) 1 else 2); put("shark_param", buildJsonObject { put("enter_from", "BulletActivity"); put("previous_page", "MainFragmentActivity"); put("page_list", "MainFragmentActivity,BulletActivity") }); put("wish_list_all_del", 0) }, gzip = true)
        return ReservationState(drama.seriesId, id, reserved)
    }
    internal suspend fun get(context: RequestContext, path: String, query: Map<String, String>): JsonObject = call(context) { api.get(it, path, query) }
    internal suspend fun post(context: RequestContext, path: String, body: JsonObject, gzip: Boolean = false): JsonObject = call(context) { if(gzip) api.postGzipJson(it, path, body) else api.postJson(it, path, body) }
    private suspend fun call(context: RequestContext, action: suspend (PassportSession) -> WireResponse): JsonObject {
        if(context.isGuest) loginRequired()
        val snapshot = credentials.snapshot(context); val response = action(snapshot.asPassportSession()); credentials.commitResponse(snapshot, response)
        val p = response.payload
        if(p.text("code") != "0") throw AppException(AppFailure(if(p.text("code") in setOf("10007", "10008", "1030", "1061")) FailureKind.LOGIN_REQUIRED else FailureKind.BUSINESS, "红果未确认请求成功", code = p.text("code").takeIf { Regex("[0-9]{1,10}").matches(it) }))
        ApiEnvelope.requireSuccess(p)
        return p
    }
    private fun JsonObject.data(): JsonObject = get("data") as? JsonObject ?: bad("云端响应缺少 data")
    private fun JsonObject.requiredArray(name: String, nullable: Boolean = false): JsonArray = (get(name) as? JsonArray) ?: if(nullable && containsKey(name) && get(name) == JsonNull) JsonArray(emptyList()) else bad("云端响应缺少完整列表")
    private fun JsonObject.requiredBool(name: String): Boolean { if(text(name) !in setOf("true", "false", "0", "1")) bad("云端分页状态无效"); return wireBool(name) }
    private fun JsonObject.wireBool(name: String): Boolean = text(name) in setOf("true", "1")
    private fun unique(rows: JsonArray, seen: MutableSet<String>) { if(rows.isNotEmpty() && !seen.add(MessageDigest.getInstance("SHA-256").digest(rows.toString().toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) })) bad("云端返回重复分页，请重试") }
    private fun checkId(id: String) { if(!validId(id) || id == "0") bad("云端项目身份无效") }
    private fun numericId(id: String): JsonPrimitive { checkId(id); return JsonPrimitive(id.toBigDecimal()) }
    private fun epoch(value: Long): Long = if(value in 1..99_999_999_999L) value * 1000 else value
    private fun shark(): JsonObject = buildJsonObject { put("enter_from", "MainFragmentActivity"); put("previous_page", ""); put("page_list", "MainFragmentActivity") }
    private fun bad(message: String): Nothing = throw AppException(AppFailure(FailureKind.INVALID_DATA, message))
}
