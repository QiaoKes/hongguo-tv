package rocks.aston.hongguotv.core.data.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.HongguoApi
import rocks.aston.hongguotv.core.rules.AnonymousRuleTransport
import rocks.aston.hongguotv.core.rules.NativePlaybackProviders

internal fun mobilePreloadClient(api: HongguoApi): (suspend (JsonObject) -> JsonObject)? =
    if (api.apiBase == CatalogRequests.PASSPORT_API)
        NativePlaybackProviders(AnonymousRuleTransport())::mobileDirectory else null

internal suspend fun CatalogRequests.mobilePreload(
    context: RequestContext,
    id: String,
    fetch: (suspend (JsonObject) -> JsonObject)?,
): JsonObject? {
    if (fetch == null) return null
    return try {
        guarded(context) { withTimeoutOrNull(8_000) { fetch(preloadBody(id)) } }
    } catch (e: AppException) {
        fence(context)
        if (e.failure.kind !in setOf(FailureKind.NETWORK, FailureKind.TIMEOUT, FailureKind.HTTP) &&
            e.failure.code != "DIRECTORY_EMPTY") throw e
        null
    }
}

class NativeSeriesRepository internal constructor(
    api: HongguoApi,
    credentials: CredentialProvider,
    currentContext: () -> RequestContext,
    private val mobileDirectory: (suspend (JsonObject) -> JsonObject)?,
) : SeriesRepository {
    constructor(api: HongguoApi, credentials: CredentialProvider, currentContext: () -> RequestContext) :
        this(api, credentials, currentContext, mobilePreloadClient(api))

    private val remote=CatalogRequests(api,credentials,currentContext)
    private val relationshipSession=api.oneShotSession()
    override suspend fun detail(context:RequestContext,seriesId:String,contentType:String):SeriesDetail = withContext(Dispatchers.Default) {
        requireId(seriesId,"短剧 ID")
        if(contentType=="1003") return@withContext parseAlbum(remote.post(context,"/novel/player/album_detail/v1/",albumBody(seriesId)),seriesId)
        catalogDeadline(20000) {
            var web:SeriesDetail?=null
            try { web=withTimeout(6000) { parseWebDetail(remote.html(context,"/detail",mapOf("series_id" to seriesId)),seriesId) } }
            catch(e:CancellationException) { if(e !is kotlinx.coroutines.TimeoutCancellationException) throw e;currentCoroutineContext().ensureActive() }
            catch(e:AppException) { remote.fence(context);if(e.failure.code=="DETAIL_IDENTITY") throw e }
            if(web!=null&&completeDirectory(web.drama)) return@catalogDeadline web
            val directory=directory(context,seriesId)
            if(web==null) directory else {
                val original=web.drama;val app=directory.drama
                val merged=original.copy(videoId=app.videoId,videoIds=app.videoIds,episodes=app.episodes,episodeCount=app.episodeCount,accessibleEpisodeCount=app.accessibleEpisodeCount,
                    title=original.title.takeUnless { it=="未命名短剧" }?:app.title,cover=original.cover.ifEmpty { app.cover },coverFallback=original.coverFallback?:app.coverFallback,
                    intro=original.intro.ifEmpty { app.intro },tags=original.tags.ifEmpty { app.tags },contentType=app.contentType,videoCategoryType=original.videoCategoryType?:app.videoCategoryType)
                web.copy(drama=merged,episodes=app.episodes,actors=web.actors.ifEmpty { directory.actors })
            }
        }
    }

    private suspend fun directory(context: RequestContext, id: String): SeriesDetail {
        val payload = remote.mobilePreload(context, id, mobileDirectory)
        return if (payload != null) parseDirectory(payload, id) else legacyDirectory(context, id)
    }

    private suspend fun legacyDirectory(context: RequestContext, id: String): SeriesDetail = try {
        publicDirectory(context, id)
    } catch (e: AppException) {
        if (e.failure.code != "EMPTY_RESPONSE" || e.failure.httpStatus != 200 || e.failure.responseBytes != 0L) throw e
        parseDirectory(remote.post(context, "/novel/player/multi_video_detail/preload/v1", preloadBody(id)), id)
    }

    private suspend fun publicDirectory(context:RequestContext,id:String):SeriesDetail=remote.oneShot(context) { api,session->
        // Fixtures remain on their injected origin; public installations retain the bounded hedge.
        suspend fun fetch(host: String): SeriesDetail {
            val response = api.withApiBase(host).postJson(session, "/novel/player/multi_video_detail/preload/v1", preloadBody(id))
            return parseDirectory(response.payload, id)
        }
        if (api.apiBase != CatalogRequests.CATALOG_API) fetch(api.apiBase)
        else fetchDirectoryWithBackup(::fetch)
    }

    private data class SeasonCatalog(
        val items: List<SeriesSeason>,
        val source: SeasonContinuationSource,
        val complete: Boolean,
    )

    override suspend fun seasons(context: RequestContext, seriesId: String): List<SeriesSeason> {
        requireId(seriesId, "短剧 ID")
        return seasonCatalog(context, seriesId).items
    }

    private suspend fun seasonCatalog(context: RequestContext, seriesId: String): SeasonCatalog {
        try {
            val payload = remote.get(context, "/reading/bookapi/plan/v", seasonQuery(seriesId, "single_col_same_ip_series"))
            val items = parseSeasons(payload)
            if (items.isNotEmpty()) return SeasonCatalog(items, SeasonContinuationSource.PRIMARY_SELECTOR, true)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            remote.fence(context)
        }
        return catalogDeadline(12000) { relatedCatalog(context, seriesId) }
    }

    private suspend fun relatedCatalog(context: RequestContext, id: String): SeasonCatalog {
        val rows = relatedSeasons(context, id)
        if (rows.isEmpty()) return SeasonCatalog(emptyList(), SeasonContinuationSource.NO_RELATION, false)
        val back = relatedSeasons(context, rows.first().drama.seriesId)
        val current = back.firstOrNull { it.drama.seriesId == id } ?: invalid("相关作品未双向确认当前季")
        if (rows.any { it.drama.seasonIndex == current.drama.seasonIndex }) invalid("相关作品季关系存在冲突")
        for (row in rows) {
            if (row.drama.seasonIndex != (current.drama.seasonIndex ?: 0) + 1 ||
                row.drama.seriesId == rows.first().drama.seriesId || !row.playable) continue
            val reciprocal = relatedSeasons(context, row.drama.seriesId)
            if (reciprocal.none { it.drama.seriesId == id && it.drama.seasonIndex == current.drama.seasonIndex }) {
                invalid("相关作品未双向确认下一季")
            }
        }
        return SeasonCatalog((rows + current).sortedBy { it.drama.seasonIndex }, SeasonContinuationSource.RELATED_RELATION, false)
    }

    private suspend fun relatedSeasons(context: RequestContext, id: String): List<SeriesSeason> =
        remote.publicAccount(context, installCookie = false) { api, session ->
            val hosts = if (api.apiBase == CatalogRequests.PASSPORT_API) listOf(
                "https://api5-normal-sinfonlinec.fqnovel.com",
                "https://api5-normal-hl.fqnovel.com",
                "https://api5-normal-lf.fqnovel.com",
            ) else listOf(api.apiBase)
            var failure: Throwable? = null
            for (host in hosts) {
                try {
                    return@publicAccount withTimeout(4000) {
                        val response = api.withApiBase(host).get(session, "/reading/bookapi/plan/v:version/", relatedQuery(id), version = "7.2.2.32")
                        parseRelatedSeasons(response.payload, id)
                    }
                } catch (error: CancellationException) {
                    if (error !is kotlinx.coroutines.TimeoutCancellationException) throw error
                    currentCoroutineContext().ensureActive()
                    failure = AppException(AppFailure(FailureKind.TIMEOUT, "读取相关作品超时，请重试", retryable = true))
                } catch (error: Exception) {
                    failure = error
                }
            }
            throw failure ?: AppException(AppFailure(FailureKind.INVALID_DATA, "相关作品未确认请求成功"))
        }

    /** Keeps the original relationship endpoint semantics for callers that explicitly request it. */
    override suspend fun nextSeason(context: RequestContext, seriesId: String): SeriesSeason? {
        requireId(seriesId, "短剧 ID")
        return catalogDeadline(20000) { relationship(context, seriesId).next }
    }

    private data class Relationship(val currentSeason: Int?, val next: SeriesSeason?)

    private suspend fun relationship(context: RequestContext, id: String): Relationship {
        suspend fun rows(series: String): List<SeriesSeason> = remote.guarded(context) {
            val payload = remote.catalogApi().get(relationshipSession, "/reading/bookapi/plan/v", seasonQuery(series, "series_short_play_info")).payload
            parseAutomaticSeasons(payload)
        }
        val options = rows(id)
        var current = options.firstOrNull { it.drama.seriesId == id }?.drama?.seasonIndex
        val sibling = options.filter { it.drama.seriesId != id && it.playable }
            .minByOrNull { it.drama.seasonIndex ?: Int.MAX_VALUE }
        if (sibling == null) return Relationship(current, null)
        if (current == null || current <= 0) {
            current = rows(sibling.drama.seriesId).firstOrNull { it.drama.seriesId == id }?.drama?.seasonIndex
        }
        val number = current?.takeIf { it > 0 } ?: invalid("官方季关系未确认当前季，已停止自动跨季")
        val next = options.filter { it.drama.seriesId != id && it.playable && (it.drama.seasonIndex ?: 0) > number }
            .minByOrNull { it.drama.seasonIndex ?: Int.MAX_VALUE }
        return Relationship(number, next)
    }

    override suspend fun continuation(context: RequestContext, seriesId: String): SeasonContinuation {
        requireId(seriesId, "短剧 ID")
        return catalogDeadline(20000) {
            val catalog = seasonCatalog(context, seriesId)
            if (catalog.items.isEmpty() && catalog.source == SeasonContinuationSource.NO_RELATION) {
                return@catalogDeadline SeasonContinuation(null, null, SeasonContinuationSource.NO_RELATION, false, false)
            }
            if (catalog.items.isEmpty()) invalid("系列剧响应无效")
            val currentRows = catalog.items.filter { it.drama.seriesId == seriesId }
            if (currentRows.size > 1) invalid("系列季号不一致")
            val current = currentRows.singleOrNull()
            val currentNumber = current?.drama?.seasonIndex?.takeIf { it > 0 }
                ?: relationship(context, seriesId).currentSeason?.takeIf { it > 0 }
                ?: invalid("下一季数据无效")
            val successors = catalog.items.filter { it.drama.seasonIndex == currentNumber + 1 }
            if (successors.size > 1) invalid("下一季关系存在冲突")
            val successor = successors.singleOrNull()
            if (successor == null && catalog.items.any { (it.drama.seasonIndex ?: 0) > currentNumber + 1 }) {
                invalid("系列剧季列表不完整")
            }
            if (successor == null && current?.drama?.seasonIndex?.let { it > 0 } != true) {
                invalid("系列剧季列表不完整")
            }
            if (successor != null && successor.playable &&
                (successor.drama.seriesId == seriesId || successor.drama.videoId?.id() != true || successor.drama.episodeCount <= 0)) {
                invalid("下一季数据无效")
            }
            SeasonContinuation(currentNumber, successor, catalog.source, catalog.complete,
                catalog.source == SeasonContinuationSource.PRIMARY_SELECTOR && successor == null)
        }
    }
}

class NativeActorRepository(api:HongguoApi,credentials:CredentialProvider,currentContext:()->RequestContext):ActorRepository {
    private val remote=CatalogRequests(api,credentials,currentContext)
    override suspend fun works(context:RequestContext,actorId:String,cursor:PageCursor?):ActorWorks {
        requireId(actorId,"演员 ID");if(cursor!=null) input("演员作品没有下一页")
        val root=routerData(remote.html(context,"/character/$actorId"))
        val page=root.obj().o("loaderData").o("character_(id)/page")
        val user=page["userInfo"] as? JsonObject?:invalid("演员作品响应缺少用户资料")
        if(first(user.s("actor_id"),user.s("actor_id_str"),user.s("person_id"))!=actorId) invalid("演员作品身份不一致")
        return ActorWorks(Actor(actorId,first(user.s("user_name"),user.s("name"),"未知演员"),first(user.s("user_avatar"),user.s("avatar")).ifEmpty { null },first(user.s("description"),user.s("intro")).ifEmpty { null }),Page(dramas(page["videoList"])))
    }
}

internal fun preloadBody(id:String)=buildJsonObject { put("dr_scene","preload");put("series_id",id);put("biz_param",buildJsonObject { put("detail_page_version",0);put("disable_digg_stat",false);put("disable_video_relate_book",false);put("need_all_video_definition",false);put("need_mp4_align",false);put("source",7);put("use_os_player",false);put("use_server_dns",false) }) }
internal fun albumBody(id:String)=buildJsonObject { put("album_id",id);put("series_ids",JsonArray(emptyList()));put("need_video_detail_info",true);put("biz_param",buildJsonObject { put("video_platform",3) }) }
internal suspend fun <T> fetchDirectoryWithBackup(fetch: suspend (String) -> T): T = coroutineScope {
    fun request(host: String) = async {
        try { Result.success(fetch(host)) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { Result.failure<T>(e) }
    }
    val primary = request(CatalogRequests.CATALOG_API)
    val early = withTimeoutOrNull(350) { primary.await() }
    if (early != null && early.isSuccess) return@coroutineScope early.getOrThrow()
    val backup = request("https://api3-normal-sinfonlineb.fqnovel.com")
    select {
        primary.onAwait { result ->
            if (result.isSuccess) backup.cancel()
            result.getOrElse { backup.await().getOrThrow() }
        }
        backup.onAwait { result ->
            if (result.isSuccess) primary.cancel()
            result.getOrElse { primary.await().getOrThrow() }
        }
    }
}

internal fun completeDirectory(drama:Drama):Boolean = drama.episodeCount in 0..10000&&drama.videoIds.size==drama.episodeCount&&drama.videoIds.all(String::id)&&drama.videoIds.distinct().size==drama.videoIds.size
internal fun parseDirectory(payload:JsonObject,id:String):SeriesDetail {
    if(payload.s("code")!="0") invalid("云端未确认目录请求成功")
    val entry=payload.data().o(id);val video=entry["video_data"] as? JsonObject?:invalid("目录响应缺少剧集")
    if(first(video.s("series_id_str"),video.s("series_id"))!=id || listOf("series_id","series_id_str").any { video.s(it).isNotBlank()&&video.s(it)!=id }) invalid("目录剧集身份不一致")
    val drama=normalizeDrama(video)?:invalid("目录剧集信息无效")
    val count=video.i("episode_cnt");val rows=video["video_list"] as? JsonArray?:invalid("目录缺少视频列表")
    if(drama.contentType=="1003"||count !in 1..10000||rows.size!=count||entry.b("has_more")||video.b("has_more")) invalid("目录尚不完整")
    val episodes=rows.mapIndexed { index,element->val row=element as? JsonObject?:invalid("目录条目无效");val vid=row.s("vid")
        if(!vid.id()||row.i("vid_index")!=index+1||listOf("series_id","series_id_str").any { row.s(it).isNotBlank()&&row.s(it)!=id }) invalid("目录视频身份或序号不一致")
        Episode(index+1,vid,"第${index+1}集",row.b("disable_play"))
    }
    if(episodes.map(Episode::videoId).distinct().size!=count) invalid("目录包含重复视频")
    return SeriesDetail(drama.copy(videoId=episodes.first().videoId,videoIds=episodes.map(Episode::videoId),episodes=episodes,episodeCount=count,accessibleEpisodeCount=count),episodes,actors=actors(video))
}
internal fun parseAlbum(payload:JsonObject,id:String):SeriesDetail {
    if(payload.s("code")!="0") invalid("云端未确认合集请求成功")
    val data=payload.data();val album=data["album_data"] as? JsonObject?:invalid("合集响应缺少目录")
    val drama=normalizeAlbum(album,buildJsonObject { put("content_type","1003") })?:invalid("合集信息无效")
    if(drama.seriesId!=id) invalid("合集身份不一致")
    val rows=album["video_detail_list"] as? JsonArray?:invalid("合集缺少视频列表")
    if(rows.size !in 1..2000||data.b("has_more")||album.b("has_more")||(drama.episodeCount>0&&drama.episodeCount!=rows.size)) invalid("合集目录尚不完整")
    val episodes=rows.mapIndexed { index,raw->val row=raw as? JsonObject?:invalid("合集视频无效");val vid=first(row.s("series_id_str"),row.s("series_id"))
        if(!vid.id()||row.s("content_type")!="1001") invalid("合集上传身份或类型不一致")
        Episode(index+1,vid,first(row.s("series_title"),"第${index+1}集"),playbackSeriesId=vid,contentType="1001")
    }
    if(episodes.map(Episode::videoId).distinct().size!=rows.size) invalid("合集包含重复视频")
    return SeriesDetail(drama.copy(episodeCount=episodes.size,accessibleEpisodeCount=episodes.size,videoId=episodes.first().videoId,videoIds=episodes.map(Episode::videoId),episodes=episodes),episodes)
}
internal fun parseWebDetail(html:String,id:String):SeriesDetail {
    val root=routerData(html);val value=root.find("seriesDetail") as? JsonObject?:invalid("详情缺少剧集信息")
    var drama=normalizeDrama(value)?:invalid("详情信息无效")
    if(drama.seriesId!=id) throw AppException(AppFailure(FailureKind.INVALID_DATA,"详情剧集身份不一致",code="DETAIL_IDENTITY"))
    val accessible=drama.accessibleEpisodeCount?.takeIf { it in 1..drama.videoIds.size }?:drama.videoIds.size
    val episodes=drama.videoIds.mapIndexed { index,vid->Episode(index+1,vid,"第${index+1}集",index>=accessible,index>=accessible) }
    drama=drama.copy(episodeCount=drama.episodeCount.takeIf { it>0 }?:episodes.size,accessibleEpisodeCount=accessible,episodes=episodes)
    val page=root.find("detail_page")?:root
    val reviews=(page.find("reviews")?:page.find("review_list")).arr().mapNotNull { raw->var row=raw.obj();if(row["review"] is JsonObject) row=row.o("review");val text=first(row.s("content"),row.s("text"),row.o("common").o("content").s("text"));if(text.isEmpty()) null else SeriesReview(first(row.s("review_id"),row.s("comment_id"),row.s("id")),first(row.s("user_name"),row.s("username"),row.s("name")),text,first(row.s("avatar"),row.s("user_avatar")).ifEmpty { null },row.i("rating").takeIf { it>0 },row.l("digg_count")?:row.l("like_count"),row.l("reply_count"),timestamp(row.l("create_time")?:row.l("create_timestamp"))) }
    fun related(source:JsonElement)=listOf("related_list","videoList","related","detail_page_more_related","related_video","rawRelatedVideo").flatMap { source.find(it).arr() }.mapNotNull { raw->normalizeDrama(raw.obj()["model"]?:raw) }.filter { it.seriesId!=id }.distinctBy(Drama::seriesId)
    val related=related(page).ifEmpty { related(deferredRecommendations(html)) }
    return SeriesDetail(drama,episodes,actors(value).ifEmpty { actors(page.obj()) },reviews,related)
}
private fun deferredRecommendations(html:String):JsonElement {
    // Read only the known mergeLoaderData data attributes; never execute remote scripts.
    val tags=Regex("<script\\b[^>]*>",setOf(RegexOption.IGNORE_CASE)).findAll(html)
    for(tag in tags) {
        val attrs=Regex("([\\w-]+)\\s*=\\s*(['\"])(.*?)\\2",RegexOption.DOT_MATCHES_ALL).findAll(tag.value).associate { it.groupValues[1] to it.groupValues[3].replace("&quot;","\"").replace("&#34;","\"").replace("&#39;","'").replace("&amp;","&").replace("&lt;","<").replace("&gt;",">") }
        if(attrs["data-fn-name"]!="mergeLoaderData") continue
        val args=runCatching { catalogJson.parseToJsonElement(attrs["data-fn-args"].orEmpty()).arr() }.getOrNull()?:continue
        if(args.firstOrNull().text()!="detail_page") continue
        for(entry in args.getOrNull(1).arr()) { val row=entry.obj();if(row.s("key")=="recommendations"&&row.s("routerDataFnName")=="p") return runCatching { catalogJson.parseToJsonElement(row.a("routerDataFnArgs").firstOrNull().text()) }.getOrDefault(emptyObject) }
    }
    return emptyObject
}
internal fun actors(value:JsonObject):List<Actor> = listOf("celebrities","celebrity_list","actors","actor_list").firstNotNullOfOrNull { value[it] as? JsonArray }.orEmpty().mapNotNull { raw->var row=raw.obj();if(row["user_info"] is JsonObject) { row=row.o("user_info");if(row["base_info"] is JsonObject) row=row.o("base_info") };val name=first(row.s("nickname"),row.s("user_name"),row.s("celebrity_name"),row.s("actor_name"),row.s("name"));if(name.isEmpty()) null else Actor(first(row.s("celebrity_id"),row.s("actor_id"),row.s("actor_id_str"),row.s("person_id")),name,first(row.s("user_avatar"),row.s("avatar"),row.s("avatar_url"),row.s("cover_url")).ifEmpty { null }) }.distinctBy { it.id.ifEmpty { it.name } }
private fun seasonQuery(id:String,from:String)=mapOf("scene" to "10","from" to from,"offset" to "0","limit" to "0","total_chapter_num" to "0","current_chapter_num" to "0","post_id" to "0","is_horizontal_screen" to "false","bookstore_tab" to "0","bookstore_tab_type" to "0","book_id" to id,"filter_ids" to id)
internal fun relatedQuery(id:String)=mapOf(
    "scene" to "10", "from" to "detail_page_more_related", "book_id" to id,
    "new_search_middle_page" to "false", "bookstore_tab_type" to "0", "query_history_removed" to "false",
    "user_is_login" to "0", "bookstore_tab" to "0", "search_middle_page_version" to "0", "pad_column_detail" to "0",
    "hot_word_exchange" to "false", "device_level" to "3", "limit" to "0", "offset" to "0",
    "is_horizontal_screen" to "false", "reader_single_col_from_ip_strategy" to "false",
    "version_code" to "72232", "manifest_version_code" to "72232", "update_version_code" to "72232",
    "pv_player" to "72232", "version_name" to "7.2.2.32", "host_abi" to "arm64-v8a",
    "dragon_device_type" to "phone", "compliance_status" to "0", "need_personal_recommend" to "1",
    "player_so_load" to "1", "is_android_pad_screen" to "0",
)
private val seasonLabel=Regex("^第([1-9][0-9]*)季$")
internal fun parseSeasons(payload: JsonObject): List<SeriesSeason> {
    if (payload.s("code") != "0") invalid("云端未确认季信息请求成功")
    val blocks = payload["data"] as? JsonArray ?: invalid("季信息缺少列表")
    val result = mutableListOf<SeriesSeason>()
    val seen = mutableSetOf<String>()
    for (raw in blocks) {
        val block = raw as? JsonObject ?: invalid("季信息区块无效")
        if (block["video_data"] == null || block["video_data"] == JsonNull) continue
        val rows = block["video_data"] as? JsonArray ?: invalid("季信息列表无效")
        for (element in rows) {
            val row = element as? JsonObject ?: invalid("季信息条目无效")
            var drama = normalizeDrama(row) ?: continue
            if (!drama.seriesId.id() || row.s("title").isBlank() || !seen.add(drama.seriesId)) continue
            var label = tags(row["secondary_info_list"]).firstOrNull { it.startsWith("第") && it.endsWith("季") }.orEmpty()
            val number = seasonLabel.matchEntire(label)?.groupValues?.get(1)?.toIntOrNull() ?: drama.seasonIndex
            if (label.isEmpty() && number != null && number > 0) label = "第${number}季"
            val subscribe = row["subscribe_item"] as? JsonObject
            val upcoming = subscribe != null || drama.videoId?.id() != true || drama.episodeCount <= 0
            drama = drama.copy(seasonIndex = number, multiSeason = true, upcoming = upcoming,
                videoId = if (upcoming) null else drama.videoId,
                reservationId = drama.seriesId.takeIf { subscribe?.s("item_id")?.id() == true },
                reserved = subscribe?.b("is_subscribed") == true)
            val texts = tags(row["sub_title_list"])
            result += SeriesSeason(drama, !upcoming && !row.b("disable_play"), label,
                (if (upcoming) texts else texts.take(1)).joinToString(" · "))
        }
    }
    return result
}

internal fun parseAutomaticSeasons(payload:JsonObject):List<SeriesSeason> {
    if(payload.s("code")!="0") invalid("官方季关系响应缺少成功状态")
    val blocks=payload["data"] as? JsonArray?:invalid("官方季关系响应缺少列表")
    val result=mutableListOf<SeriesSeason>();val ids=mutableMapOf<String,Int>();val numbers=mutableMapOf<Int,String>()
    for(raw in blocks) {
        val block=raw as? JsonObject?:invalid("官方季关系区块无效")
        if(block["video_data"]==null||block["video_data"]==JsonNull) continue
        val rows=block["video_data"] as? JsonArray?:invalid("官方季关系剧集列表无效")
        for(element in rows) {
            val row=element as? JsonObject?:invalid("官方季关系条目无效")
            var drama=normalizeDrama(row)?:continue;val number=drama.seasonIndex?:continue
            if(!drama.seriesId.id()||number<=0) continue
            val existing=ids[drama.seriesId]
            if(existing!=null) { if(existing!=number) invalid("官方季关系存在重复季号冲突");continue }
            if(numbers[number]!=null&&numbers[number]!=drama.seriesId) invalid("官方季关系存在重复季号冲突")
            ids[drama.seriesId]=number;numbers[number]=drama.seriesId
            val sub=row["subscribe_item"] as? JsonObject;val upcoming=drama.contentType=="1007"||sub!=null||drama.videoId?.id()!=true||drama.episodeCount<=0
            drama=drama.copy(multiSeason=true,upcoming=upcoming,videoId=if(upcoming) null else drama.videoId,reservationId=drama.seriesId.takeIf { sub?.s("item_id")?.id()==true },reserved=sub?.b("is_subscribed")==true)
            result+=SeriesSeason(drama,!upcoming&&!row.b("disable_play"),"第${number}季")
        }
    }
    return result.sortedBy { it.drama.seasonIndex }
}
internal fun parseRelatedSeasons(payload:JsonObject,id:String):List<SeriesSeason> {
    if(payload.s("code")!="0") invalid("相关作品未确认请求成功")
    payload.success();val blocks=payload["data"] as? JsonArray?:invalid("相关作品缺少列表");val out=mutableListOf<SeriesSeason>();val ids=mutableSetOf<String>();val seasons=mutableSetOf<Int>()
    for(raw in blocks) { val block=raw as? JsonObject?:invalid("相关作品区块无效");if(block.i("show_type")!=547&&block.s("cell_name")!="相关作品") continue
        val rows=block["video_data"] as? JsonArray?:invalid("相关作品列表无效")
        for(element in rows) { val row=element as? JsonObject?:invalid("相关作品条目无效");val label=row.o("tag_info").s("text");val number=seasonLabel.matchEntire(label)?.groupValues?.get(1)?.toIntOrNull()?:continue
            var drama=normalizeDrama(row)?:invalid("相关作品信息无效");if(!drama.seriesId.id()||number !in 1..999||drama.contentType !in setOf("1004","1007")) invalid("相关作品季信息无效")
            if(drama.seriesId==id) continue
            val titleSeason=titleSeason(drama.title)
            if((drama.seasonIndex!=null&&drama.seasonIndex!=number)||(titleSeason!=null&&titleSeason!=number)||!ids.add(drama.seriesId)||!seasons.add(number)) invalid("相关作品季关系存在冲突")
            val sub=row["subscribe_item"] as? JsonObject;val upcoming=drama.contentType=="1007"||sub!=null
            drama=drama.copy(seasonIndex=number,multiSeason=true,upcoming=upcoming,videoId=if(upcoming) null else drama.videoId,reservationId=drama.seriesId.takeIf { sub?.s("item_id")?.id()==true },reserved=sub?.b("is_subscribed")==true)
            out+=SeriesSeason(drama,!upcoming&&!row.b("disable_play")&&drama.episodeCount>0&&drama.videoId?.id()==true,label)
        }
    }
    return out.sortedBy { it.drama.seasonIndex }
}
private fun titleSeason(title:String):Int? {
    val suffix=Regex("第([0-9零〇一二两三四五六七八九十百]+)季\\s*(?:完结篇|完結篇)?$").find(title)?.groupValues?.get(1)?:return null
    suffix.toIntOrNull()?.let { return it }
    var sum=0;var digit=0
    for(c in suffix) when(c) { '十'->{sum+=(if(digit==0) 1 else digit)*10;digit=0};'百'->{sum+=(if(digit==0) 1 else digit)*100;digit=0};else->digit=when(c) { '零','〇'->0;'一'->1;'二','两'->2;'三'->3;'四'->4;'五'->5;'六'->6;'七'->7;'八'->8;'九'->9;else->return null } }
    return (sum+digit).takeIf { it>0 }
}
