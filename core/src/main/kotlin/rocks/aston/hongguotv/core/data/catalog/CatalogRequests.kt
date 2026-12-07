package rocks.aston.hongguotv.core.data.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*

internal class CatalogRequests(
    val api: HongguoApi,
    private val credentials: CredentialProvider,
    private val currentContext: () -> RequestContext,
) {
    fun fence(context: RequestContext) {
        if(currentContext()!=context) throw AppException(AppFailure(FailureKind.SESSION_CHANGED,"账号已切换，请重试"))
    }
    suspend fun <T> guarded(context: RequestContext, block:suspend ()->T):T {
        fence(context)
        val result=try { block() } catch(e:CancellationException) { throw e } catch(e:NetworkException) {
            fence(context)
            val kind=when(e.kind) {
                NetworkFailure.INPUT->FailureKind.INVALID_INPUT;NetworkFailure.HTTP->FailureKind.HTTP;NetworkFailure.TIMEOUT->FailureKind.TIMEOUT
                NetworkFailure.TLS->FailureKind.TLS;NetworkFailure.CONNECTION->FailureKind.NETWORK;NetworkFailure.SCHEMA->FailureKind.INVALID_DATA
                NetworkFailure.SIGNATURE->FailureKind.SIGNATURE;NetworkFailure.BUSINESS->FailureKind.BUSINESS;NetworkFailure.AUTH->FailureKind.LOGIN_REQUIRED;NetworkFailure.RATE_LIMIT->FailureKind.RATE_LIMITED
            }
            throw AppException(AppFailure(kind,"网络请求失败，请重试",code=e.code,httpStatus=e.status,retryable=kind in setOf(FailureKind.NETWORK,FailureKind.TIMEOUT),retryAfterMs=e.retryAfterSeconds?.toLong()?.times(1000),networkReason=e.networkReason,responseBytes=e.responseBytes))
        }
        fence(context);return result
    }
    suspend fun get(context:RequestContext,path:String,query:Map<String,String> = emptyMap(),version:String="7.3.5.32"):JsonObject = request(context) { session -> api.get(session,path,query,version) }
    suspend fun post(context:RequestContext,path:String,body:JsonObject):JsonObject = request(context) { session -> api.postJson(session,path,body) }
    suspend fun category(context:RequestContext,body:JsonObject):JsonObject=guarded(context) {
        repeat(3) { attempt->
            try {
                // This endpoint uses unregistered one-shot IDs, unlike search discovery.
                val session=api.oneShotSession()
                return@guarded ApiEnvelope.requireSuccess(catalogApi().postJson(session,"/reading/distribution/category/landpage/v/",body,headers=mapOf("Content-Type" to "application/json; charset=utf-8")).payload)
            } catch(e:NetworkException) {
                if(e.kind!=NetworkFailure.SCHEMA||e.code!="EMPTY_RESPONSE"||attempt==2) throw e
                delay(100)
            }
        }
        invalid("分类响应为空")
    }
    private suspend fun request(context:RequestContext,block:suspend(PassportSession)->WireResponse):JsonObject=guarded(context) {
        val snapshot=credentials.snapshot(context)
        val response=block(snapshot.asPassportSession())
        fence(context)
        credentials.commitResponse(snapshot,response)
        ApiEnvelope.requireSuccess(response.payload).success()
    }
    suspend fun html(context:RequestContext,path:String,query:Map<String,String> = emptyMap()):String=guarded(context) { api.webHtml(path,query) }
    suspend fun web(context:RequestContext,path:String,query:Map<String,String> = emptyMap()):JsonObject=guarded(context) { api.webJson(path,query) }
    suspend fun webSearch(context:RequestContext,query:Map<String,String>):JsonObject=guarded(context) {
        var last:NetworkException?=null
        repeat(2) { attempt->
            try {
                val response=api.webRequest("GET","/api/search/result",query,headers=mapOf("Accept" to "application/json"))
                if(response.status==403 && runCatching { catalogJson.parseToJsonElement(response.body).obj().s("code") }.getOrNull()=="search_verification_required") throw AppException(AppFailure(FailureKind.CHALLENGE,"官网搜索需要图形验证，请稍后重试"))
                if(response.status!=200) throw NetworkException(NetworkFailure.HTTP,"WEB_SEARCH_HTTP",response.status,response.retryAfterSeconds)
                if(response.body.toByteArray().size>4*1024*1024) invalid("官网搜索响应过大")
                return@guarded runCatching { catalogJson.parseToJsonElement(response.body) as? JsonObject }.getOrNull()?:invalid("官网搜索返回了无效 JSON")
            } catch(e:NetworkException) {
                val retry=e.kind in setOf(NetworkFailure.CONNECTION,NetworkFailure.TIMEOUT)||(e.kind==NetworkFailure.HTTP&&(e.status?:0) in 500..599)
                if(!retry||attempt==1) throw e
                last=e;delay(200)
            }
        }
        throw last?:NetworkException(NetworkFailure.CONNECTION,"WEB_SEARCH_FAILED")
    }
    fun catalogApi():HongguoApi = if(api.apiBase==PASSPORT_API) api.withApiBase(CATALOG_API) else api
    /** Registered current-device public read, retaining only its install cookie when required. */
    suspend fun <T> publicAccount(context:RequestContext,installCookie:Boolean,block:suspend(HongguoApi,PassportSession)->T):T=guarded(context) {
        val captured=credentials.snapshot(context).asPassportSession()
        val public=PassportSession(captured.deviceId,captured.installId,
            if(installCookie) mapOf("install_id" to captured.installId) else emptyMap(),device=captured.device,registered=installCookie&&captured.registered)
        block(api,public)
    }
    suspend fun <T> oneShot(context:RequestContext,block:suspend(HongguoApi,PassportSession)->T):T=guarded(context) { block(catalogApi(),api.oneShotSession()) }
    companion object {
        const val PASSPORT_API="https://api5-normal-lq.fqnovel.com"
        const val CATALOG_API="https://api5-normal-sinfonlineb.fqnovel.com"
    }
}

private class DeadlineResult<T>(val value:T)
/** A repository's own deadline is a visible failure; caller cancellation still propagates. */
internal suspend fun <T> catalogDeadline(timeoutMs:Long,block:suspend()->T):T {
    val result=withTimeoutOrNull(timeoutMs) { DeadlineResult(block()) }
        ?: throw AppException(AppFailure(FailureKind.TIMEOUT,"读取数据超时，请重试",retryable=true))
    return result.value
}

internal fun cursorKey(context:RequestContext,kind:String,vararg values:String):String = listOf(context.ownerId,context.accountRevision.toString(),kind,*values).joinToString("\u001f")
internal fun checkCursor(cursor:PageCursor?,key:String) {
    if(cursor==null) return
    if(cursor.queryKey!=key) input("分页游标已失效，请重新加载")
    val offset=when(cursor) {
        is PageCursor.Category->cursor.offset;is PageCursor.Recommendation->cursor.offset;is PageCursor.Rank->cursor.offset
        is PageCursor.NewSeries->cursor.offset;is PageCursor.SearchApp->cursor.offset;is PageCursor.SearchWeb->cursor.consumedPages.toLong()
        is PageCursor.Subscription->cursor.offset;is PageCursor.Opaque->0
    }
    if(offset !in 0..100000) input("分页位置无效")
    val fields=when(cursor) {
        is PageCursor.Category->listOf(cursor.sessionId,cursor.shownIds.joinToString(","))
        is PageCursor.Recommendation->{if(!cursor.cellId.id()||!cursor.planId.id()) input("推荐分页标识无效");listOf(cursor.sessionId,cursor.shownIds.joinToString(","))}
        is PageCursor.Rank->listOf(cursor.sessionId,cursor.nextCursor)
        is PageCursor.NewSeries->listOf(cursor.sessionId)
        is PageCursor.SearchApp->listOf(cursor.searchId,cursor.passback)
        is PageCursor.Subscription->{if(cursor.subscribeOffset!=null&&cursor.subscribeOffset !in 0..100000) input("日历分页位置无效");listOf(cursor.sessionId)}
        is PageCursor.Opaque->{if(cursor.value.length>4000) input("分页游标过长");emptyList()}
        is PageCursor.SearchWeb->emptyList()
    }
    if(fields.any { it!=null&&it.length>12000 }) input("分页参数过长")
}
