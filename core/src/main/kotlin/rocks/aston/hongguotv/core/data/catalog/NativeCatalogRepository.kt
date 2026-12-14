package rocks.aston.hongguotv.core.data.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.HongguoApi

class NativeCatalogRepository(
    api:HongguoApi, credentials:CredentialProvider, currentContext:()->RequestContext,
    private val radarRepository: RadarRepository = RadarRepository(api),
    private val clock: () -> Long = System::currentTimeMillis,
) : CatalogRepository {
    private val remote=CatalogRequests(api,credentials,currentContext)
    private val discoveryMutex=Mutex()
    private data class DiscoveryCache(val context:RequestContext,val expiresAtMs:Long,val outcome:Result<SearchDiscovery>)
    private var discoveryCache:DiscoveryCache?=null

    override suspend fun categories(context:RequestContext,query:CategoryQuery,cursor:PageCursor?):CatalogPage = withContext(Dispatchers.Default) {
        val key=cursorKey(context,"category",query.path,query.filters.toSortedMap().toString());checkCursor(cursor,key)
        val page=cursor as? PageCursor.Category
        if(cursor!=null && page==null) input("分类游标无效")
        val names=categoryNames
        val selected=names.keys.associateWith { emptyList<String>() }.toMutableMap()
        val genre=when(query.path) { "comic_series","/category/comic-drama"->"comic_series";"ai_series","/category/ai-drama"->"ai_series";"comic","/category/comic"->"comic";else->"short_play" }
        selected["genre"]=listOf(genre)
        selected["sort"]=listOf(if(query.path.startsWith("/new/")) "online_time" else "hot_score")
        query.filters.forEach { (kind,value)->if(!validFilter(kind,value)) input("分类筛选参数无效");selected[kind]=if(value.isEmpty()) emptyList() else listOf(value) }
        val selectors=query.includeSelectors && page==null
        val body=buildJsonObject {
            put("filter_ids",page?.shownIds.orEmpty().joinToString(","));put("req_scene",if(genre=="short_play") "default" else genre)
            put("offset",page?.offset?:0);put("need_selector_panel",selectors);put("limit",15);put("session_id",page?.sessionId.orEmpty());put("req_type",if(selectors) "default" else "only_content");put("client_req_type",3)
            put("select_items",buildJsonObject { selected.forEach { (k,v)->put(k,JsonArray(v.map(::JsonPrimitive))) } })
        }
        val data=remote.category(context,body).data()
        val items=dramas(data["video_data"]);val offset=page?.offset?:0;val next=data.l("next_offset")?.takeIf { it!=0L }?:offset+items.size
        val continuation=if(data.b("has_more")&&next>offset) PageCursor.Category(key,next,data.s("session_id"),(page?.shownIds.orEmpty()+items.map(Drama::seriesId)).distinct().takeLast(1000)) else null
        return@withContext CatalogPage(Page(items,continuation),filters=if(selectors) parseCategoryFilters(data["selector_rows"]) else emptyList())
    }

    override suspend fun recommendations(context:RequestContext,channel:RecommendationChannel,cursor:PageCursor?):CatalogPage = withContext(Dispatchers.Default) {
        val key=cursorKey(context,"recommend",channel.wireId);checkCursor(cursor,key)
        val previous=cursor as? PageCursor.Recommendation
        if(cursor!=null && previous==null) input("推荐游标无效")
        val cell=previous?.cellId ?: if(channel==RecommendationChannel.RECOMMENDED) "7294257141911650341" else null
        val plan=previous?.planId ?: if(channel==RecommendationChannel.RECOMMENDED) "7294257258253254693" else null
        if(!cell.isNullOrBlank() && !plan.isNullOrBlank()) {
            val params=mapOf("bottom_tab_type" to "7","client_req_type" to "2","client_template" to "7","change_type" to "0","category_id" to "0","cell_sub_id" to "0","limit" to "0","need_personal_recommend" to "1","video_type_preferences_str" to "[]","cell_id" to cell,"plan_id" to plan,"tab_type" to channel.wireId,"offset" to (previous?.offset?:0).toString(),"session_id" to previous?.sessionId.orEmpty(),"filter_ids" to previous?.shownIds.orEmpty().joinToString(","))
            val data=remote.get(context,"/reading/bookapi/bookmall/cell/change/v",params).data()
            val items=feedDramas(data.o("cell_view")["cell_data"])
            val offset=data.l("next_offset")?:0;val more=data.b("has_more")&&offset>(previous?.offset?:0)
            val next=if(more) PageCursor.Recommendation(key,offset,data.s("session_id"),cell,plan,(previous?.shownIds.orEmpty()+items.map(Drama::seriesId)).distinct().takeLast(1000)) else null
            return@withContext CatalogPage(Page(items,next))
        }
        val params=mapOf("bottom_tab_type" to "7","landing_bottom_tab_type" to "7","need_personal_recommend" to "1","device_level" to "3","screen_width_px" to "1078","is_horizontal_screen" to "false","disable_digg_stat" to "false","auth_aweme" to "true","auth_backward" to "true","has_video_cache" to "false","last_tab_type" to "0","last_tab_index" to "0","tab_index" to "0","req_rank_category_id" to "0","video_type_preferences_str" to "[]","tab_type" to channel.wireId,"offset" to "0","session_id" to "","client_req_type" to "1")
        val data=remote.get(context,"/reading/bookapi/bookmall/tab/v",params).data()
        val tab=data.a("tab_item").map(JsonElement::obj).firstOrNull { it.s("tab_type")==channel.wireId }?:invalid("推荐响应缺少频道")
        val cells=tab.a("cell_data").map(JsonElement::obj)
        val target=cells.firstOrNull { first(it.s("cell_id_str"),it.s("cell_id")).id() && (channel!=RecommendationChannel.FOLLOWING||it.i("show_type")==648) }
        val items=feedDramas(if(channel==RecommendationChannel.FOLLOWING) JsonArray(listOfNotNull(target)) else tab["cell_data"])
        val cellId=target?.let { first(it.s("cell_id_str"),it.s("cell_id")) };val planId=tab.s("bookstore_id")
        val more=if(channel==RecommendationChannel.FOLLOWING) target?.b("has_more")==true else tab.b("bottom_unlimited")
        val next=if(more&&cellId?.id()==true&&planId.id()) PageCursor.Recommendation(key,if(channel==RecommendationChannel.FOLLOWING) target?.l("next_offset")?:0 else 0,tab.s("session_id"),cellId,planId,items.map(Drama::seriesId)) else null
        return@withContext CatalogPage(Page(items,next))
    }

    override suspend fun search(context:RequestContext,query:String,cursor:PageCursor?):CatalogPage = withContext(Dispatchers.Default) {
        val text=query.trim();if(text.isEmpty()||text.codePointCount(0,text.length)>80) input("搜索关键词无效")
        val key=cursorKey(context,"search",text);checkCursor(cursor,key)
        if(cursor is PageCursor.SearchWeb) return@withContext webSearch(context,text,cursor.consumedPages+1,key)
        val page=cursor as? PageCursor.SearchApp
        if(cursor!=null&&page==null) input("搜索游标无效")
        try {
            val payload=remote.get(context,"/reading/bookapi/search/tab/v",mapOf("bookshelf_search_plan" to "4","use_correct" to "true","user_is_login" to "0","query" to text,"count" to "20","offset" to (page?.offset?:0).toString(),"tab_type" to "11","search_id" to page?.searchId.orEmpty(),"passback" to page?.passback.orEmpty()))
            val tabs=payload.o("data")["search_tabs"]?:payload["search_tabs"]
            val tab=tabs.arr().map(JsonElement::obj).firstOrNull { it.s("tab_type")=="11" }?:invalid("搜索响应缺少短剧列表")
            val items=searchDramas(tab)
            val offset=tab.l("next_offset")?:0
            val next=if(tab.b("has_more")&&offset>(page?.offset?:0)) PageCursor.SearchApp(key,offset,tab.s("search_id"),tab.s("passback")) else null
            return@withContext CatalogPage(Page(items,next))
        } catch(e:CancellationException) { throw e } catch(e:Exception) {
            remote.fence(context)
            if(cursor!=null || (e is AppException && e.failure.kind==FailureKind.SESSION_CHANGED)) throw e
            return@withContext webSearch(context,text,1,key)
        }
    }
    private suspend fun webSearch(context:RequestContext,query:String,page:Int,key:String):CatalogPage {
        if(page !in 1..100001) input("搜索页码无效")
        val params=mutableMapOf("query" to query);if(page>1) params["page"]=page.toString()
        val payload=remote.webSearch(context,params)
        if(payload["searchList"] !is JsonArray || (payload["hasMore"] as? JsonPrimitive)?.booleanOrNull==null || payload.i("pageNum")!=page || payload.i("totalPages")<0) invalid("官网搜索分页信息无效")
        val rows=payload.a("searchList");val items=rows.mapNotNull { normalizeDrama(it.obj()["video_data"]) }.filter { it.seriesId.id() }.distinctBy(Drama::seriesId)
        val more=payload.b("hasMore")&&rows.isNotEmpty()&&(payload.i("totalPages")==0||page<payload.i("totalPages"))
        return CatalogPage(Page(items,if(more) PageCursor.SearchWeb(key,page) else null))
    }

    override suspend fun suggestions(context:RequestContext,query:String):List<SearchSuggestion> = withContext(Dispatchers.Default) {
        val text=query.trim();if(text.isEmpty()) return@withContext emptyList();if(text.codePointCount(0,text.length)>100) input("搜索关键词过长")
        val result=remote.web(context,"/incent_resource/suggestion",mapOf("app_id" to "8662","query" to text,"count" to "10"))
        return@withContext result.a("suggest_list").mapNotNull { raw->
            val row=raw.obj();val name=first(row.s("name"),strings(row["display_words"]).firstOrNull().orEmpty());if(name.isEmpty()) return@mapNotNull null
            val kind=row.s("word_type");val video=row.o("video_data");val drama=normalizeDrama(video)?.let { if(it.title=="未命名短剧") it.copy(title=name) else it }
            val description=(video.a("category_list").take(3).map { it.obj().s("name") }+listOf(video.o("hot_score_data").s("text"),if(video.i("episode_cnt")>0) "全${video.i("episode_cnt")}集" else "")).filter(String::isNotEmpty).joinToString(" · ")
            SearchSuggestion(row.s("keyword"),name,when { kind=="short_play_actor"->SuggestionKind.ACTOR;drama!=null->SuggestionKind.DRAMA;else->SuggestionKind.KEYWORD },row.s("keyword").takeIf { kind=="short_play_actor" },description.ifEmpty { null },drama)
        }
    }

    override suspend fun searchDiscovery(context:RequestContext):SearchDiscovery=catalogDeadline(6000) {
        // Holding the cancellable mutex also shares a completed result with concurrent visitors.
        // A canceled waiter never owns the fetch or alters its cache entry.
        discoveryMutex.withLock {
            currentCoroutineContext().ensureActive();remote.fence(context)
            discoveryCache?.takeIf { it.context==context&&clock()<it.expiresAtMs }?.let { return@withLock it.outcome.getOrThrow() }
            try {
                val outcome:Result<SearchDiscovery> = try {
                    val payload=remote.publicAccount(context,installCookie=true) { api,session->
                        api.get(session,"/reading/bookapi/plan/v1/",mapOf("user_is_login" to "0","bookstore_tab" to "16","bookstore_tab_type" to "16","scene" to "10","limit" to "0","tab_name" to "feed","from" to "search_input_page","query_history_removed" to "false","offset" to "0","search_middle_page_version" to "4","search_source" to "1","new_search_middle_page" to "true","hot_word_exchange" to "false")).payload
                    }
                    Result.success(parseSearchDiscovery(payload))
                } catch(e:CancellationException) { throw e } catch(e:Exception) {
                    currentCoroutineContext().ensureActive();remote.fence(context)
                    Result.failure(e)
                }
                currentCoroutineContext().ensureActive();remote.fence(context)
                val result=outcome.getOrNull()
                val ttl=if(result!=null&&(result.guesses.isNotEmpty()||result.boards.isNotEmpty())) 600000L else 60000L
                // Refresh failures replace expired data; the old cache never served stale results.
                discoveryCache=DiscoveryCache(context,clock()+ttl,outcome)
                outcome.getOrThrow()
            } catch(e:CancellationException) {
                discoveryCache=null
                throw e
            }
        }
    }

    override suspend fun ranks(context:RequestContext,query:RankQuery,cursor:PageCursor?):CatalogPage = withContext(Dispatchers.Default) {
        val key=cursorKey(context,"rank",query.toString());checkCursor(cursor,key);val page=cursor as? PageCursor.Rank
        if(cursor!=null&&page==null) input("榜单游标无效")
        val params=mapOf("tab_type" to if((page?.offset?:0)==0L) "26" else "18","client_req_type" to "2","client_template" to "2","background_selected_items" to selectionJson(query.backgroundSelections),"category_id" to "0","limit" to "20","cell_sub_id" to "0","gender" to "2","cell_id" to "7470092475068071998","selected_items" to (query.rankId?:"all"),"sub_selected_items" to (query.subRankId?:"ranklist_hot_play_sc"),"panel_selected_items" to selectionJson(query.panelSelections),"offset" to (page?.offset?:0).toString(),"session_id" to page?.sessionId.orEmpty(),"filter_ids" to page?.nextCursor.orEmpty(),"unlimited_selector_change_type" to "0")
        val data=remote.get(context,"/reading/bookapi/bookmall/cell/change/v",params).data();val cell=data.o("cell_view")
        val items=mutableListOf<Drama>()
        cell.a("cell_data").forEach { raw->val block=raw.obj();val video=block["video_data"];val rows=if(video is JsonObject) listOf(video) else video.arr()
            rows.forEach { row->normalizeDrama(row)?.takeIf { it.seriesId.id() }?.let { drama->val heat=row.obj().o("rec_text_item").s("RecommendText");items+=drama.copy(heat=heat.ifEmpty { drama.heat },score=if(heat.endsWith("分")) heat.removeSuffix("分").takeIf { it.toDoubleOrNull()!=null }?:drama.score else drama.score) } }
            block.a("ugc_user_data").forEach { actorRaw->val actor=actorRaw.obj();val base=actor.o("user_info").o("base_info");val id=base.s("actor_id_str");if(id.id()) items+=Drama("actor-$id",base.s("user_name"),base.s("user_avatar"),intro=actor.s("intro"),actorId=id,tags=tags(actor["sub_title_list"]),heat=actor.o("rec_text_item").s("RecommendText")) }
        }
        val info=if(data.containsKey("next_offset")) data else cell;val offset=info.l("next_offset")?:0
        val next=if(info.b("has_more")&&offset>(page?.offset?:0)) PageCursor.Rank(key,offset,info.s("session_id"),(page?.nextCursor.orEmpty().split(",")+items.map(Drama::seriesId)).filter(String::isNotEmpty).distinct().takeLast(1000).joinToString(",")) else null
        return@withContext CatalogPage(Page(items.distinctBy(Drama::seriesId),next),ranks=parseRankOptions(cell.o("cell_selector")))
    }

    override suspend fun newSeries(context:RequestContext,query:NewSeriesQuery,cursor:PageCursor?):CatalogPage = withContext(Dispatchers.Default) {
        val key=cursorKey(context,"new",query.gender.name);checkCursor(cursor,key);val page=cursor as? PageCursor.NewSeries
        if(cursor!=null&&page==null) input("新剧游标无效")
        val data=remote.get(context,"/reading/bookapi/bookmall/cell/change/v1/",mapOf("change_type" to "1","selected_items" to "firstonlinetime_new","client_req_type" to "1","cell_id" to "7431550523368554558","limit" to "20","offset" to (page?.offset?:0).toString(),"cell_gender" to query.gender.wireValue,"session_id" to page?.sessionId.orEmpty())).data()
        val offset=data.l("next_offset")?:0;val next=if(data.b("has_more")&&offset>(page?.offset?:0)) PageCursor.NewSeries(key,offset,data.s("session_id")) else null
        return@withContext CatalogPage(Page(dramas(data.o("cell_view")["video_data"]),next))
    }

    override suspend fun calendar(context:RequestContext,query:CalendarQuery,cursor:PageCursor?):CatalogPage = withContext(Dispatchers.Default) {
        query.date?.let { if(!Regex("[0-9]{8}").matches(it)) input("追剧日历日期无效") }
        val key=cursorKey(context,"calendar",query.date.orEmpty(),query.gender.name);checkCursor(cursor,key);val page=cursor as? PageCursor.Subscription
        if(cursor!=null&&page==null) input("日历游标无效")
        val params=mutableMapOf("offset" to (page?.offset?:0).toString(),"session_id" to page?.sessionId.orEmpty(),"tab_type" to "5","tab_style" to "2","active_panel" to "6","gender_type" to "2","need_calendar_schema" to "true")
        query.date?.let { params["target_date"]=it };page?.subscribeOffset?.let { params["subscribe_offset"]=it.toString() }
        val data=remote.get(context,"/reading/user/subscribe/list/v1/",params).data();val location=data.o("calendar_loc_info");val offset=data.l("next_offset")?:0;val subscribe=location.l("subscribe_offset")
        val advances=offset>(page?.offset?:0)||(subscribe!=null&&(page?.subscribeOffset==null||subscribe>page.subscribeOffset))
        val next=if((data.b("has_more")||location.b("down_has_more"))&&advances) PageCursor.Subscription(key,offset,data.s("session_id"),subscribe) else null
        val schema=data.o("calendar_schema")
        return@withContext CatalogPage(Page(data.a("subscribe_items").mapNotNull(::reservationDrama),next),calendar=schema.takeIf { it.isNotEmpty() }?.let { CalendarSchema(strings(it["date_list"]),it.s("default_date").ifEmpty { null },it.s("current_date").ifEmpty { null }) },onlineTotal=data.l("online_total_count")?.takeIf { it>=0 },offlineTotal=data.l("offline_total_count")?.takeIf { it>=0 })
    }
    override suspend fun radar(context:RequestContext,forceRefresh:Boolean):RadarSnapshot=remote.guarded(context) { radarRepository.snapshot(forceRefresh) }
    override suspend fun cachedRadar(context: RequestContext) = remote.guarded(context) { radarRepository.cached() }
    override suspend fun radarCover(context: RequestContext, seriesId: String): String? = withContext(Dispatchers.IO) {
        requireId(seriesId)
        radarThumbnail(remote.html(context, "/detail", mapOf("series_id" to seriesId)), seriesId)
    }
}

private fun selectionJson(values:Map<String,String>):String {
    val selected=values.values.filter(String::isNotEmpty).distinct()
    if(selected.size>1) input("榜单一次只能选择一个筛选项")
    return selected.singleOrNull().orEmpty()
}
private val categoryNames=linkedMapOf("genre" to "体裁","category_dim_theme" to "主题","category_dim_role" to "设定","category_dim_epoch" to "背景","sort" to "推荐","gender" to "受众","creation_status" to "状态","online_time" to "时间")
private fun validFilter(kind:String,value:String):Boolean {
    if(kind !in categoryNames) return false
    if(value.isEmpty()) return true
    return when(kind) { "genre"->value in setOf("short_play","comic_series","ai_series");"category_dim_theme","category_dim_role","category_dim_epoch"->Regex("cate_[0-9]{1,8}").matches(value);"sort"->value in setOf("hot_score","online_time","hot_collect");"gender"->value in setOf("0","1");"online_time"->value in setOf("days_7","days_14","days_30","days_90");"creation_status"->value in setOf("creation_status_0","creation_status_1");else->false }
}
internal fun parseCategoryFilters(value:JsonElement?):List<FilterRow> {
    val rows=value.arr().mapNotNull { raw->val row=raw.obj();val type=row.s("type");val label=categoryNames[type]?:return@mapNotNull null
        val options=row.a("items").mapNotNull { val option=it.obj();val id=option.s("selector_item_id");val text=option.s("show_name");if(id.isEmpty()||text.isEmpty()||!validFilter(type,id)) null else FilterOption(id,text,option.b("is_selected")) }.distinctBy(FilterOption::id)
        if(options.isEmpty()) null else FilterRow(type,label,options)
    }.toMutableList()
    val status=FilterRow("creation_status","状态",listOf(FilterOption("creation_status_0","已完结"),FilterOption("creation_status_1","连载中")))
    val index=rows.indexOfFirst { it.type=="creation_status" };if(index>=0) rows[index]=status else rows.add(rows.indexOfFirst { it.type=="online_time" }.takeIf { it>=0 }?:rows.size,status)
    return rows
}
internal fun feedDramas(value:JsonElement?):List<Drama> {
    val out=mutableListOf<Drama>()
    fun append(raw:JsonElement?,parent:JsonObject) { val video=raw.obj();if(parent.b("disable_play")) return;val drama=normalizeDrama(video)?:return;if(!drama.seriesId.id()||drama.episodeCount<1) return;out+=drama.copy(videoId=video.s("first_vid").ifEmpty { drama.videoId },rankBadge=rankBadge(parent)?:drama.rankBadge) }
    fun visit(raw:JsonElement?,depth:Int) { if(depth>12) return;when(raw) { is JsonArray->raw.forEach { visit(it,depth+1) };is JsonObject->{append(raw["video_detail"],raw);raw.a("video_data").forEach { append(it.obj()["video_detail"],it.obj()) };visit(raw["cell_data"],depth+1) };else->Unit } }
    visit(value,0);return out.distinctBy(Drama::seriesId)
}
internal fun searchDramas(value:JsonElement?):List<Drama> {
    val out=mutableListOf<Drama>()
    fun visit(raw:JsonElement?,depth:Int) { if(depth>5) return;when(raw) { is JsonArray->raw.forEach { visit(it,depth+1) };is JsonObject->{if(raw["video_data"] is JsonArray) out+=dramas(raw["video_data"]) else normalizeDrama(raw)?.takeIf { it.seriesId.id()&&it.episodeCount>0 }?.let(out::add);listOf("cell_data","data","items").forEach { visit(raw[it],depth+1) };raw.s("lynx_data").takeIf { it.length in 1..2097152 }?.let { runCatching { catalogJson.parseToJsonElement(it) }.getOrNull()?.let { decoded->visit(decoded,depth+1) } } };else->Unit } }
    visit(value,0);return out.distinctBy(Drama::seriesId)
}
internal fun parseRankOptions(selector:JsonObject):List<RankOption> = selector.o("outer_row").a("items").mapNotNull { raw->val row=raw.obj();val id=row.s("selector_item_id");val label=row.s("show_name");if(label.isEmpty()) return@mapNotNull null
    fun filters(key:String,background:Boolean)=row.o(key).a("inner_rows").map { rawFilter->val filter=rawFilter.obj();FilterRow(filter.s("type"),filter.s("row_name"),filter.a("items").map { val item=it.obj();FilterOption(item.s("selector_item_id"),if(background) first(item.s("outer_text"),item.s("show_name")) else item.s("show_name"),item.b("is_selected")) }.filter { it.label.isNotEmpty() }) }
    RankOption(id,label,row.b("is_selected"),parseRankOptions(row.o("sub_cell_selector")),filters("panel_selector",false),filters("background_selector",true))
}
internal fun parseSearchDiscovery(payload:JsonObject):SearchDiscovery {
    if(payload.s("code")!="0") invalid("云端未确认热门搜索请求成功")
    payload.success();var guesses=emptyList<SearchHotItem>();val boards=linkedMapOf<String,MutableList<SearchHotItem>>()
    fun items(raw:JsonElement?,board:String,limit:Int):List<SearchHotItem> = raw.arr().mapIndexedNotNull { index,element->val row=element.obj();val title=row.s("title").trim();if(title.isBlank()||title.codePointCount(0,title.length)>80) return@mapIndexedNotNull null;val id=first(row.s("series_id_str"),row.s("series_id"));val type=row.s("content_type");if(type !in setOf("","1","7","1004")||(board=="mixed"&&type.isEmpty())) return@mapIndexedNotNull null
        if(!id.id()) { if(board.isNotEmpty()) null else SearchHotItem(Drama("query:$title",title),query=title) } else SearchHotItem(normalizeDrama(row)!!.copy(title=title,contentType=type.ifEmpty { if(board=="comic") "1004" else "1" }),index+1,first(row.s("card_tips"),row.s("rec_text")).ifEmpty { null })
    }.distinctBy { it.query?:it.drama.seriesId }.take(limit)
    fun visit(value:JsonElement?,depth:Int) { if(depth>8) return;when(value) { is JsonArray->value.take(128).forEach { visit(it,depth+1) };is JsonObject->{val name=value.s("cell_name");if(name=="猜你想搜"&&guesses.isEmpty()) { guesses=items(value["video_data"],"",4);if(guesses.isEmpty()) guesses=items(JsonArray(value.a("search_tag_data").map { buildJsonObject { put("title",it.obj().s("tag_title")) } }),"",4) };val board=when(name) { "短剧热搜榜"->"short";"漫剧热搜榜"->"comic";else->null };if(board!=null&&boards[board].isNullOrEmpty()) boards[board]=items(value["video_data"],board,6).toMutableList();if(name=="热搜榜") items(value["video_data"],"mixed",6).forEach { item->val target=boards.getOrPut(if(item.drama.contentType=="1004") "comic" else "short") { mutableListOf() };if(target.size<6&&target.none { it.drama.seriesId==item.drama.seriesId }) target+=item };visit(value["lynx_data"],depth+1);visit(value["cell_data"],depth+1) };is JsonPrimitive->value.content.takeIf { it.length<=2097152 }?.let { runCatching { catalogJson.parseToJsonElement(it) }.getOrNull()?.takeIf { it !is JsonPrimitive }?.let { visit(it,depth+1) } };else->Unit } }
    visit(payload["data"],0);return SearchDiscovery(guesses,listOf("short","comic").mapNotNull { id->boards[id]?.takeIf { it.isNotEmpty() }?.let { SearchHotBoard(id,it) } })
}
