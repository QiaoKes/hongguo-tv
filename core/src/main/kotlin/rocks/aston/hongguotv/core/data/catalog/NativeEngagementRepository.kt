package rocks.aston.hongguotv.core.data.catalog

import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.HongguoApi

class NativeEngagementRepository internal constructor(
    api: HongguoApi,
    credentials: CredentialProvider,
    currentContext: () -> RequestContext,
    private val mobileDirectory: (suspend (JsonObject) -> JsonObject)?,
) : EngagementRepository {
    constructor(api: HongguoApi, credentials: CredentialProvider, currentContext: () -> RequestContext) :
        this(api, credentials, currentContext, mobilePreloadClient(api))


    private val remote=CatalogRequests(api,credentials,currentContext)
    override suspend fun engagement(context:RequestContext,seriesId:String,videoId:String):Engagement {
        requireId(seriesId,"短剧 ID");requireId(videoId,"视频 ID")
        return readEngagement(context,seriesId,videoId)
    }
    private suspend fun readEngagement(context:RequestContext,seriesId:String,videoId:String):Engagement {
        val video=engagementVideo(context,seriesId)
        val out=if(video.s("content_type")=="1003") {
            if(!matchesSeries(video,seriesId)) invalid("合集统计身份不一致")
            val album=parseAlbum(remote.post(context,"/novel/player/album_detail/v1/",albumBody(seriesId)),seriesId)
            if(album.episodes.none { it.videoId==videoId }) invalid("当前视频不在合集目录中")
            val upload=engagementVideo(context,videoId)
            if(upload.s("content_type")!="1001") invalid("合集上传类型不一致")
            val episode=parseEngagement(upload,videoId,videoId)
            episode.copy(seriesId=seriesId,favorites=count(video["followed_cnt"]),metadata=EngagementMetadata("1003",video.s("video_category_type").ifEmpty { null },dramaTags(video)),rankBadge=rankBadge(video))
        } else parseEngagement(video,seriesId,videoId)
        if (out.likes == null && out.favorites == null && out.comments == null) {
            throw AppException(AppFailure(FailureKind.INVALID_DATA, "统计响应为空", code = "ENGAGEMENT_COUNTS_EMPTY"))
        }
        if(out.comments!=null) return out
        return try { val discussion=discussions(context,DiscussionQuery(if(video.s("content_type")=="1003") videoId else seriesId,videoId,DiscussionKind.COMMENT));out.copy(comments=discussion.total) }
        catch(e:CancellationException) { throw e } catch(_:Exception) { remote.fence(context);out }
    }
    private suspend fun engagementVideo(context: RequestContext, id: String): JsonObject {
        return try {
            remote.post(context, "/novel/player/multi_video_detail/preload/v1", preloadBody(id))
                .data().o(id).o("video_data")
        } catch (error: AppException) {
            if (!error.canFallbackEngagementDirectory()) throw error
            remote.fence(context)
            val mobile = remote.mobilePreload(context, id, mobileDirectory)
                ?: throw error
            mobile.data().o(id).o("video_data")
        }
    }

    private fun AppException.canFallbackEngagementDirectory(): Boolean {
        val failure = failure
        if (failure.kind != FailureKind.INVALID_DATA) return false
        val code = failure.code.orEmpty()
        return code.isEmpty() || code == "DIRECTORY_EMPTY" || code == "DIRECTORY_JSON" || code == "ENGAGEMENT_COUNTS_EMPTY" ||
            (code == "EMPTY_RESPONSE" && failure.httpStatus == 200 && failure.responseBytes == 0L)
    }

    override suspend fun discussions(context:RequestContext,query:DiscussionQuery,cursor:PageCursor?):DiscussionPage {
        requireId(query.seriesId,"短剧 ID");requireId(query.videoId,"视频 ID")
        val key=cursorKey(context,"discussion",query.toString());checkCursor(cursor,key)
        val previous=cursor as? PageCursor.Opaque
        if(cursor!=null&&previous==null) input("评论游标无效")
        val value=previous?.value?:"0";if(value.length>4000) input("评论游标过长")
        val data:JsonObject
        if(query.kind==DiscussionKind.REPLY) {
            val parent=query.parentId.orEmpty();requireId(parent,"评论 ID")
            val body=buildJsonObject { put("comment_source",504);put("server_channel",18);put("comment_id",parent);put("comment_type",4);put("group_id",query.videoId);put("group_type",30);put("business_param",buildJsonObject { put("need_count",true);put("book_id",query.seriesId) });put("count",10);put("cursor",value);put("aid",8662);put("compliance_status",0) }
            data=remote.post(context,"/novel/commentapi/reply/list/$parent/v1/",body).data()
        } else {
            val business=buildJsonObject { put("need_count",true);put("book_id",query.seriesId);put("req_type",0) }
            val params=mutableMapOf("comment_source" to "4","server_channel" to "18","group_id" to query.videoId,"group_type" to "30","comment_type" to "4","sort" to "1","need_count" to "true","book_id" to query.seriesId,"req_type" to "0","business_param" to business.toString(),"count" to "20","cursor" to value,"aid" to "8662","compliance_status" to "0")
            if(query.kind==DiscussionKind.DANMAKU) {
                val start=query.windowStartMs?:0;val end=query.windowEndMs;val duration=query.durationMs?:600000
                if(start !in 0..86400000||duration !in 1..86400000||(end!=null&&(end<start||end>86400000))) input("弹幕时间窗口无效")
                params.putAll(mapOf("comment_source" to "601","server_channel" to "1000","comment_type" to "20","start_offset_time" to start.toString(),"playlet_item_duration" to duration.toString(),"need_danmaku_guide_type" to "24","count" to "90","cursor" to "0"))
            }
            data=remote.get(context,"/novel/commentapi/comment/list/${query.videoId}/v1/",params).data()
        }
        return parseDiscussion(data,query.kind,context.ownerId,key,value)
    }

    override suspend fun publish(context:RequestContext,publication:DiscussionPublication):DiscussionItem {
        login(context);requireId(publication.seriesId,"短剧 ID");requireId(publication.videoId,"视频 ID")
        val text=publication.text.trim();val limit=if(publication.kind==DiscussionKind.DANMAKU) 100 else 500
        if(text.isEmpty()||text.codePointCount(0,text.length)>limit) input("内容为空或超过字数限制")
        val offset=publication.offsetMs?:0;if(offset !in 0..86400000) input("弹幕时间无效")
        if(publication.kind==DiscussionKind.REPLY) requireId(publication.parentId.orEmpty(),"评论 ID")
        val shark=buildJsonObject { sharkBase().forEach { (k,v)->put(k,v) };if(publication.kind==DiscussionKind.DANMAKU) { put("type","short_play");put("aid","8662") } }
        val business=buildJsonObject {
            put("ignore_urge_rule",false);put("book_id",publication.seriesId);put("shark_param",shark);put("offset",if(publication.kind==DiscussionKind.DANMAKU) offset else 0)
            if(publication.kind!=DiscussionKind.DANMAKU) { put("text_feature",emptyObject);put("has_aigc_content",false);put("log_extra",emptyObject) }
            if(publication.kind==DiscussionKind.COMMENT) put("preset_text_id","")
        }
        val body=buildJsonObject { put("commit_source",when(publication.kind) { DiscussionKind.COMMENT->3;DiscussionKind.REPLY->9;DiscussionKind.DANMAKU->1500 });put("group_id",publication.videoId);put("group_type",30);put("data_type",if(publication.kind==DiscussionKind.DANMAKU) 20 else 4);put("text",text);put("business_param",business);put("aid",8662);if(publication.kind==DiscussionKind.REPLY) put("reply_to_comment_id",publication.parentId.orEmpty()) }
        // Publishing is dispatched once. An ambiguous result is exposed, never retried.
        val data=remote.post(context,if(publication.kind==DiscussionKind.REPLY) "/novel/commentapi/reply/add/v1/" else "/novel/commentapi/comment/add/v1/",body).data()
        val row=if(publication.kind==DiscussionKind.REPLY) data.o("reply") else data.o("comment_info")
        val id=row.s(if(publication.kind==DiscussionKind.REPLY) "reply_id" else "comment_id")
        if(!id.id()) invalid("服务未返回发布结果，请刷新查看，避免重复发送")
        return DiscussionItem(id,text,"",createdAtMs=System.currentTimeMillis(),offsetMs=offset,own=true)
    }
    override suspend fun setDiscussionLike(context:RequestContext,itemId:String,liked:Boolean):MutationReceipt {
        login(context);requireId(itemId,"评论 ID")
        return confirmed(context,"/novel/commentapi/comment/do_action/v1/",buildJsonObject { put("object_id",itemId);put("object_type",8);put("action_type",if(liked) 8 else 9);put("comment_type",4);put("business_param",buildJsonObject { put("shark_param",sharkBase()) }) })
    }
    override suspend fun deleteDiscussion(context:RequestContext,itemId:String):MutationReceipt {
        login(context);requireId(itemId,"评论 ID")
        return confirmed(context,"/novel/commentapi/comment/del/v1/",buildJsonObject { put("comment_id",itemId);put("service_id",4);put("data_type",4) })
    }
    private suspend fun confirmed(context:RequestContext,path:String,body:JsonObject):MutationReceipt {
        // Writes need an explicit success code; the shared read envelope permits its absence.
        val response=remote.post(context,path,body)
        val data=response.o("data")
        val error=if(data.containsKey("error_code")) data.s("error_code") else response.s("error_code")
        if(response.s("code")!="0"||(error.isNotEmpty()&&error!="0")) invalid("服务未确认操作成功，请刷新查看")
        return MutationReceipt(context,MutationAcknowledgement.SERVER_CONFIRMED)
    }
    private fun login(context:RequestContext) { remote.fence(context);if(context.isGuest) throw AppException(AppFailure(FailureKind.LOGIN_REQUIRED,"请先登录")) }
}
private fun sharkBase()=buildJsonObject { put("enter_from","MainFragmentActivity");put("previous_page","");put("page_list","MainFragmentActivity") }
internal fun count(value:JsonElement?):Long? = value.text().toLongOrNull()?.takeIf { it in 0..9007199254740991L }
private fun matchesSeries(video:JsonObject,id:String):Boolean=first(video.s("series_id_str"),video.s("series_id"))==id&&listOf("series_id","series_id_str").all { video.s(it).isEmpty()||video.s(it)==id }
internal fun parseEngagement(video:JsonObject,seriesId:String,videoId:String):Engagement {
    if(!matchesSeries(video,seriesId)) invalid("短剧统计身份不一致")
    val row=video.a("video_list").map(JsonElement::obj).firstOrNull { it.s("vid")==videoId }?:invalid("当前集不在短剧统计目录中")
    if(listOf("series_id","series_id_str").any { row.s(it).isNotEmpty()&&row.s(it)!=seriesId }) invalid("集统计身份不一致")
    val type=video.s("content_type");val category=video.s("video_category_type");val tags=dramaTags(video)
    val cover=row.s("episode_cover").takeIf { runCatching { val u=URI(it);u.scheme=="https"&&!u.host.isNullOrBlank() }.getOrDefault(false) }
    return Engagement(seriesId,videoId,count(row["digged_count"]),count(video["followed_cnt"]),count(row["comment_count"]),cover,if(type.isNotEmpty()||category.isNotEmpty()||tags.isNotEmpty()) EngagementMetadata(type,category.ifEmpty { null },tags) else null,rankBadge(video))
}
internal fun parseDiscussion(data:JsonObject,kind:DiscussionKind,uid:String,key:String,previous:String):DiscussionPage {
    val replies=kind==DiscussionKind.REPLY;val info=data[if(replies) "comment_list_info" else "common_list_info"] as? JsonObject?:invalid("评论响应缺少分页信息")
    val total=count(info["total"])?:invalid("评论响应缺少有效总数")
    val rows=data[if(replies) "reply_list" else "data_list"] as? JsonArray?:invalid("评论列表格式无效")
    val items=rows.mapNotNull { raw->var row=raw.obj();if(row[if(replies) "reply" else "comment"] is JsonObject) row=row.o(if(replies) "reply" else "comment");discussionItem(row,replies,uid) }
    val next=info.s("cursor");val cursor=if(info.b("has_more")&&next.isNotEmpty()&&next!=previous) PageCursor.Opaque(key,if(replies) "replies" else "comments",next) else null
    val end=if(kind==DiscussionKind.DANMAKU) runCatching { catalogJson.parseToJsonElement(next).obj().l("end_offset_time") }.getOrNull() else null
    return DiscussionPage(Page(items,cursor,total=total),total,end)
}
internal fun discussionItem(row:JsonObject,reply:Boolean,uid:String):DiscussionItem? {
    val common=if(row["common"] is JsonObject) row.o("common") else row.o("Common");val user=common.o("user_info");val base=user.o("base_info");val id=row.s(if(reply) "reply_id" else "comment_id");val text=common.o("content").s("text")
    if(id.isEmpty()||text.isEmpty()) return null
    return DiscussionItem(id,text,base.s("user_name"),first(base.s("expand_user_avatar"),base.s("user_avatar")),timestamp(common.l("create_timestamp"))?:0,count(row.o("stat")["digg_count"])?:0,count(row.o("stat")["reply_count"])?:0,row.o("expand").l("offset_time"),row.o("user_action").b("user_digg"),uid.isNotEmpty()&&uid==first(base.s("user_id"),user.s("user_id")))
}
