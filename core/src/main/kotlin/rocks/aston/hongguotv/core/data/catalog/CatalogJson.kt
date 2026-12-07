package rocks.aston.hongguotv.core.data.catalog

import java.net.URI
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.model.*

internal val catalogJson = Json { ignoreUnknownKeys = true }
internal val emptyObject = JsonObject(emptyMap())
internal fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: emptyObject
internal fun JsonElement?.arr(): List<JsonElement> = (this as? JsonArray)?.toList().orEmpty()
internal fun JsonElement?.text(): String = (this as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.s(key: String): String = get(key).text()
internal fun JsonObject.l(key: String): Long? = get(key)?.text()?.toLongOrNull()
internal fun JsonObject.i(key: String): Int = l(key)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt() ?: 0
internal fun JsonObject.b(key: String): Boolean = s(key) in setOf("true", "1")
internal fun JsonObject.o(key: String): JsonObject = get(key).obj()
internal fun JsonObject.a(key: String): List<JsonElement> = get(key).arr()
internal fun first(vararg values: String): String = values.firstOrNull { it.isNotBlank() }.orEmpty()
internal fun String.id(): Boolean = isNotEmpty() && length <= 32 && all { it in '0'..'9' } && any { it != '0' }
internal fun invalid(message: String): Nothing = throw AppException(AppFailure(FailureKind.INVALID_DATA, message))
internal fun input(message: String): Nothing = throw AppException(AppFailure(FailureKind.INVALID_INPUT, message))
internal fun requireId(id: String, label: String = "ID") { if (!id.id()) input("$label 无效") }
internal fun JsonObject.success(): JsonObject {
    if (s("code").isNotEmpty() && s("code") != "0") {
        val code = s("code")
        val kind = if (code in setOf("1009", "1006", "2001")) FailureKind.LOGIN_REQUIRED else FailureKind.BUSINESS
        throw AppException(AppFailure(kind, "服务未确认请求成功", code = code.takeIf { it.length<=64&&it.all { c->c.isLetterOrDigit()||c in "_-" } }))
    }
    return this
}
internal fun JsonObject.data(): JsonObject = success()["data"] as? JsonObject ?: invalid("响应缺少 data")
internal fun strings(value: JsonElement?): List<String> = value.arr().map(JsonElement::text).filter(String::isNotBlank)
internal fun tags(value: JsonElement?): List<String> = value.arr().map { it.obj().s("content") }.filter(String::isNotBlank)
internal fun timestamp(value: Long?): Long? = value?.takeIf { it > 0 }?.let { if (it < 100_000_000_000L) it * 1000 else it }

internal fun rankBadge(value: JsonObject): String? = value.a("rec_tags").map(JsonElement::obj).firstNotNullOfOrNull {
    val text = it.s("content").trim()
    text.takeIf { _ -> it.s("rec_type") == "9" && text.contains('榜') && text.codePointCount(0, text.length) <= 80 && text.none { c -> c.isISOControl() || c in "<>/\\" } }
}

internal fun dramaTags(value: JsonObject): List<String> {
    strings(value["tags"]).takeIf(List<String>::isNotEmpty)?.let { return it }
    val encoded = value.s("category_schema")
    if (encoded.length > 65536) return emptyList()
    return runCatching { catalogJson.parseToJsonElement(encoded).arr().map { it.obj().s("name").trim() }.filter { it.isNotEmpty() && it.codePointCount(0,it.length) <= 40 }.distinct().take(8) }.getOrDefault(emptyList())
}

internal fun coverFallback(cover: String): String? = runCatching {
    val uri = URI(cover); val path = uri.path.orEmpty(); val host = uri.host.orEmpty().lowercase()
    if (!path.endsWith(".heic", true) || !(host.endsWith(".fqnovelpic.com") || host.endsWith(".byteimg.com")) || !path.startsWith("/novel-pic/") || !path.contains('~')) null
    else "https://p3-novel.byteimg.com${path.substringBefore('~')}~tplv-shrink:640:0.image"
}.getOrNull()

internal fun normalizeDrama(raw: JsonElement?): Drama? {
    var value = raw as? JsonObject ?: return null
    (value["video_data"] as? JsonObject)?.let { value = it }
    val type = first(value.s("content_type"), value.s("contentType"))
    if (type == "1003") return normalizeAlbum(value.o("album_info"), value)
    val id = first(value.s("series_id_str"),value.s("series_id"),value.s("seriesId"),value.s("book_id"),value.s("id"))
    if (id.isBlank()) return null
    val cover = first(value.s("series_cover"), value.s("cover"), value.s("cover_url"))
    val vids = strings(value["vid_list"]).ifEmpty { strings(value["episodeVids"]) }
    val episodeInfo = value.o("series_episode_info")
    return Drama(
        seriesId=id, title=first(value.s("series_title"),value.s("series_name"),value.s("title"),"未命名短剧"),
        cover=cover,coverFallback=coverFallback(cover),intro=first(value.s("series_intro"),value.s("video_desc"),value.s("description")),
        score=first(value.s("score"),value.s("rating"),value.s("scoreText")).removePrefix("评分").trim().ifEmpty { null },
        playCount=value.l("play_cnt"),episodeCount=listOf(value.i("episode_cnt"),value.i("episode_total_cnt"),vids.size,episodeInfo.i("episode_cnt"),episodeInfo.i("episode_total_cnt")).firstOrNull { it>0 }?:0,
        accessibleEpisodeCount=value.i("accessible_episode_cnt").takeIf { it>0 },videoId=first(value.s("vid"),value.s("video_id"),vids.firstOrNull().orEmpty()).ifEmpty { null },
        videoIds=vids,tags=dramaTags(value),rank=value.i("rank").takeIf { it>0 },rankBadge=rankBadge(value),
        heat=value.s("heatText").ifEmpty { null },favoriteText=value.s("favoriteText").ifEmpty { null },likeText=value.s("likeText").ifEmpty { null },statusTags=strings(value["statusTags"]),
        seasonIndex=value.i("season_index").takeIf { it>0 },multiSeason=value.b("is_multi_season"),contentType=type.ifEmpty { "1004" },
        videoCategoryType=first(value.s("video_category_type"),value.s("videoCategoryType")).ifEmpty { null },
        followingUpdate=value.b("followingUpdate")||value.b("following_update"),followed=value.b("followed")||value.b("is_subscribed")||value.b("has_subscribed"),
        followCount=(value.l("followCount")?:value.l("follow_count")),updateFrequency=first(value.s("show_update_frequency"),value.s("showUpdateFrequency")).ifEmpty { null },
        followUpdatedAtMs=timestamp(value.l("follow_update_time_stamp")?:value.l("follow_update_time")),latestWatchedEpisode=listOf(value.i("latest_watched_index"),value.i("latest_watched_vid_index")).firstOrNull { it>0 },
        hasWatchedLatest=value.b("has_watched_latest_episode"),seriesStatus=first(value.s("series_status"),value.s("status"),episodeInfo.s("series_status"),episodeInfo.s("status")).ifEmpty { null },
        playable=when(value.s("playable")) { "true", "1" -> true; "false", "0" -> false; else -> null },
        upcoming=value.b("upcoming"),
    )
}

internal fun normalizeAlbum(album: JsonObject, card: JsonObject): Drama? {
    if (album.isEmpty() && (first(card.s("content_type"),card.s("contentType")) != "1003" || card.containsKey("album_info"))) return null
    val id=first(album.s("album_id_str"),album.s("album_id"),card.s("album_id_str"),card.s("album_id"),card.s("series_id_str"),card.s("series_id"))
    if (!id.id()) return null
    for (key in listOf("album_id_str","album_id")) if (album.s(key).isNotBlank() && album.s(key)!=id) return null
    for (key in listOf("series_id_str","series_id","album_id_str","album_id")) if (card.s(key).isNotBlank() && card.s(key)!=id) return null
    val cover=first(album.s("cover"),card.s("series_cover"),card.s("cover"))
    return Drama(id,first(album.s("title"),card.s("series_title"),card.s("title"),"未命名合集"),cover,coverFallback(cover),first(album.s("intro"),card.s("series_intro")),episodeCount=maxOf(album.i("video_count"),album.i("episode_cnt"),card.i("episode_cnt")),tags=dramaTags(album).ifEmpty { dramaTags(card) },contentType="1003",seriesStatus=album.s("series_status").ifEmpty { null },
        playable=when(first(album.s("playable"),card.s("playable"))) { "true", "1" -> true; "false", "0" -> false; else -> null },
        upcoming=first(album.s("upcoming"),card.s("upcoming")) in setOf("true", "1"))
}

internal fun dramas(value: JsonElement?): List<Drama> = value.arr().mapNotNull(::normalizeDrama).filter { it.seriesId.id() }.distinctBy(Drama::seriesId)

internal fun reservationDrama(raw: JsonElement?): Drama? {
    val value=raw as? JsonObject ?: return null
    val id=value.s("item_id")
    val drama=normalizeDrama(value["subscribe_data"]) ?: if(id.id()) Drama(id,value.s("name"),value.s("cover"),intro=value.s("item_desc")) else return null
    if(drama.title.isBlank()) return null
    return drama.copy(reservationId=id.takeIf(String::id),upcoming=!value.b("is_online"),reserved=value.b("has_subscribed"),
        publishAtMs=timestamp(value.l("schedule_publish_time")?.takeIf { it>0 }?:value.l("expected_publish_time")),
        publishText=first(value.s("sub_info"),value.s("expected_rec_text")).ifEmpty { null },
        tags=strings(value["categories"]).ifEmpty { tags(value["sub_title_list"]) },coverFallback=coverFallback(drama.cover))
}

/** Extract a balanced JSON value without interpreting page JavaScript. */
internal fun routerData(html: String): JsonElement {
    val marker=html.indexOf("_ROUTER_DATA")
    if (marker<0) invalid("页面缺少 _ROUTER_DATA")
    val start=(marker+12 until html.length).firstOrNull { html[it]=='{' || html[it]=='[' } ?: invalid("页面数据起点无效")
    var depth=0;var quoted=false;var escaped=false
    for (i in start until html.length) {
        val c=html[i]
        if (quoted) { if (escaped) escaped=false else if(c=='\\') escaped=true else if(c=='"') quoted=false }
        else when(c) { '"'->quoted=true;'{','['->depth++;'}',']'->{depth--;if(depth==0) return runCatching { catalogJson.parseToJsonElement(html.substring(start,i+1)) }.getOrElse { invalid("页面 JSON 无效") }} }
    }
    invalid("页面 JSON 未闭合")
}
internal fun JsonElement.find(key: String, depth: Int=0): JsonElement? {
    if (depth>24) return null
    if(this is JsonObject) { get(key)?.let { return it }; values.forEach { it.find(key,depth+1)?.let { found->return found } } }
    if(this is JsonArray) forEach { it.find(key,depth+1)?.let { found->return found } }
    return null
}
