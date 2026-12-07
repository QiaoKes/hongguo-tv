// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.NetworkException
import rocks.aston.hongguotv.core.network.NetworkFailure
import java.util.concurrent.atomic.AtomicBoolean

/** The account stack is deliberately absent from this anonymous resolver. */
class NativePlaybackResolver internal constructor(
    private val sources: ProviderSources,
    private val memory: ProviderSourceMemory = ProviderSourceMemory(),
    private val nanoTime: () -> Long = System::nanoTime,
    private val release: () -> Unit = {},
) : PlaybackResolver, AutoCloseable {
    constructor(
        ruleUpdates: NativeRuleUpdateRepository,
        transport: RuleHttpTransport = AnonymousRuleTransport(),
        /** Optional final phone identity. Persistence remains owned by data. */
        customDevice: () -> Pair<String, String>? = ruleUpdates::customDevicePair,
    ) : this(nativeSources(ruleUpdates,transport,customDevice))

    private constructor(pair:Pair<ProviderSources,NativePlaybackProviders>) : this(pair.first,release=pair.second::close)

    override suspend fun openSequence(request: ResolveRequest): PlaybackResolveSequence {
        currentCoroutineContext().ensureActive()
        val contentType=request.contentType.trim().ifEmpty { "1004" }
        if (!Regex("[0-9]{1,32}").matches(request.videoId) || !Regex("[0-9]{1,16}").matches(contentType)) throw providerFailure("INVALID_PLAYBACK_REQUEST","source_select",FailureKind.INVALID_INPUT)
        val quality=request.requestedQuality.orEmpty().trim().uppercase().let { if(it=="AUTO") "" else it }
        if(quality.isNotEmpty() && !Regex("[0-9]{3,4}P").matches(quality)) throw providerFailure("INVALID_QUALITY","source_select",FailureKind.INVALID_INPUT)
        val key=request.seriesId?.takeIf { Regex("[0-9]{1,32}").matches(it) }?.let { listOf(it,request.codecMode.wireValue,contentType,quality,request.allowQualityFallback.toString()).joinToString("\u0000") }.orEmpty()
        return SourceSequence(RuleRequest(request.videoId,request.codecMode.wireValue,contentType),sources,memory.plan(key),nanoTime)
    }
    override fun close() = release()
}

private fun nativeSources(updates:NativeRuleUpdateRepository,transport:RuleHttpTransport,customDevice:()->Pair<String,String>?):Pair<ProviderSources,NativePlaybackProviders> {
    val providers=NativePlaybackProviders(transport,customDevice=customDevice)
    return ProviderSources(
        repair={ request->updates.initialize();updates.resolveRepair(request) }, profile=updates::resolveProfile,
        tab=providers::tab,mobile=providers::mobile,legacy=providers::registeredLegacy,
        registeredSingle=providers::registeredSingle,legacySingle=providers::legacySingle,
        custom=providers::custom,
    ) to providers
}

internal data class ProviderSources(
    val repair: (suspend (RuleRequest)->List<RuleOption>)? = null,
    val profile: (suspend (RuleRequest)->List<RuleOption>)? = null,
    val tab: suspend (RuleRequest)->List<RuleOption>,
    val mobile: suspend (RuleRequest)->List<RuleOption>,
    val legacy: suspend (RuleRequest)->List<RuleOption>,
    val registeredSingle: suspend (RuleRequest)->List<RuleOption>,
    val legacySingle: suspend (RuleRequest)->List<RuleOption>,
    val custom: (suspend (RuleRequest)->List<RuleOption>)? = null,
)

internal enum class SourceProvider { TAB, MULTI, SINGLE }
internal class ProviderSourceMemory(private val now:()->Long=System::currentTimeMillis) {
    private data class Entry(val provider:SourceProvider?,val expires:Long,val ticket:Long)
    private val entries=mutableMapOf<String,Entry>()
    private var ticket=0L
    @Synchronized fun plan(key:String):ProviderSourcePlan {
        val original=listOf(SourceProvider.TAB,SourceProvider.MULTI,SourceProvider.SINGLE)
        if(key.isEmpty()) return ProviderSourcePlan(null,"",0,original)
        val stamp=now();entries.entries.removeAll { it.value.expires<=stamp };ticket++
        val preferred=entries[key]?.provider
        return ProviderSourcePlan(this,key,ticket,if(preferred==null) original else listOf(preferred)+original.filter { it!=preferred })
    }
    @Synchronized fun observe(key:String,ticket:Long,provider:SourceProvider,success:Boolean) {
        val old=entries[key]
        if(old!=null && (old.ticket>ticket || !success && old.provider!=provider)) return
        entries[key]=Entry(if(success) provider else null,now()+1_800_000,ticket)
        if(entries.size>128) entries.minByOrNull { it.value.ticket }?.key?.let(entries::remove)
    }
}
internal class ProviderSourcePlan(private val memory:ProviderSourceMemory?,private val key:String,private val ticket:Long,val order:List<SourceProvider>) {
    fun observe(provider:SourceProvider?,success:Boolean) { if(provider!=null) memory?.observe(key,ticket,provider,success) }
}

private class SourceSequence(
    private val request:RuleRequest,
    private val sources:ProviderSources,
    private val plan:ProviderSourcePlan,
    private val nanoTime:()->Long,
) : PlaybackResolveSequence {
    private val closed=AtomicBoolean(false)
    private val busy=AtomicBoolean(false)
    private var repairTried=false
    private var profileTried=false
    private var optionalLast=false
    private var stage=0
    private var spentMs=0L
    private var singleSpentMs=0L
    private var legacySpentMs=0L
    private var singleLegacyPending=false
    private var legacyPending=false
    private var lastProvider:SourceProvider?=null
    private var lastFailure:AppFailure?=null
    private var candidate=false

    override suspend fun next(previousFailure:AppFailure?):List<ResolvedRendition> {
        currentCoroutineContext().ensureActive()
        if(closed.get()) throw providerFailure("RESOLVER_SEQUENCE_CLOSED","source_select",FailureKind.INVALID_INPUT)
        if(!busy.compareAndSet(false,true)) throw providerFailure("RESOLVER_SEQUENCE_BUSY","source_select",FailureKind.INVALID_INPUT)
        try {
            if(previousFailure!=null) {
                val quality=previousFailure.code=="VIDEO_MODEL_NO_QUALITY" && previousFailure.stage=="source_select"
                if(quality && !optionalLast || !quality && !providerMediaFallbackAllowed(previousFailure)) throw AppException(previousFailure)
                if(!quality) plan.observe(lastProvider,false)
                lastFailure=previousFailure;candidate=false
            }
            if(!repairTried) {
                repairTried=true
                sources.repair?.let { optional(it,8_000)?.let { found->optionalLast=true;lastProvider=null;candidate=true;return convert(found) } }
            }
            if(!profileTried) {
                profileTried=true
                sources.profile?.let { optional(it,3_000)?.let { found->optionalLast=true;lastProvider=null;candidate=true;return convert(found) } }
            }
            optionalLast=false
            while(stage<3 || singleLegacyPending || legacyPending) {
                currentCoroutineContext().ensureActive()
                val oldMulti=legacyPending;val oldSingle=!oldMulti && singleLegacyPending
                val provider=when { oldMulti->{legacyPending=false;SourceProvider.MULTI};oldSingle->{singleLegacyPending=false;SourceProvider.SINGLE};else->plan.order[stage++] }
                lastProvider=provider
                val groupLimit=when(provider) { SourceProvider.TAB->8_000L;SourceProvider.MULTI->14_000L-legacySpentMs;SourceProvider.SINGLE->8_000L-singleSpentMs }
                if(groupLimit<=0) continue
                val remaining=30_000-spentMs;if(remaining<=0) throw timeoutFailure()
                val started=nanoTime()
                val result=bounded(minOf(groupLimit,remaining)) {
                    when(provider) {
                        SourceProvider.TAB->sources.tab(request)
                        SourceProvider.MULTI->{
                            if(!oldMulti) {
                                val mobile=bounded(8_000){sources.mobile(request)}
                                if(mobile.options.isNotEmpty()) { legacyPending=true;return@bounded mobile.options }
                                if(!mobile.timedOut && mobile.failure!=null && !providerSourceFallbackAllowed(mobile.failure)) throw AppException(mobile.failure)
                            }
                            sources.legacy(request)
                        }
                        SourceProvider.SINGLE->{
                            if(!oldSingle) {
                                val single=bounded(4_000){sources.registeredSingle(request)}
                                if(single.options.isNotEmpty()) { singleLegacyPending=true;return@bounded single.options }
                                if(!single.timedOut && single.failure!=null && !providerSourceFallbackAllowed(single.failure)) throw AppException(single.failure)
                            }
                            sources.legacySingle(request)
                        }
                    }
                }
                val elapsed=((nanoTime()-started)/1_000_000).coerceAtLeast(0)
                spentMs+=elapsed
                if(provider==SourceProvider.MULTI) legacySpentMs+=elapsed
                if(provider==SourceProvider.SINGLE) singleSpentMs+=elapsed
                currentCoroutineContext().ensureActive()
                if(result.options.isNotEmpty()) { candidate=true;return convert(result.options) }
                lastFailure=result.failure?:AppFailure(FailureKind.INVALID_DATA,"VIDEO_MODEL_LIST_EMPTY",code="VIDEO_MODEL_LIST_EMPTY",stage="source_select")
                if(!result.timedOut && !providerSourceFallbackAllowed(lastFailure!!)) throw AppException(lastFailure!!)
                plan.observe(provider,false)
            }
            if(stage==3 && providerTargetRetryable(lastFailure)) {
                stage++;lastProvider=null
                val remaining=30_000-spentMs
                if(remaining>0) sources.custom?.let { custom->
                    val result=bounded(remaining){custom(request)}
                    if(result.options.isNotEmpty()) { candidate=true;return convert(result.options) }
                }
            }
            if(spentMs>=30_000 || lastFailure?.code=="VIDEO_SOURCE_TIMEOUT") throw timeoutFailure()
            throw AppException(lastFailure?:AppFailure(FailureKind.INVALID_DATA,"VIDEO_MODEL_NO_QUALITY",code="VIDEO_MODEL_NO_QUALITY",stage="source_select"))
        } finally { busy.set(false) }
    }

    private suspend fun optional(source:suspend(RuleRequest)->List<RuleOption>,limit:Long):List<RuleOption>? {
        val remaining=30_000-spentMs;if(remaining<=0) return null
        val start=nanoTime();val result=bounded(minOf(limit,remaining)){source(request)};spentMs+=((nanoTime()-start)/1_000_000).coerceAtLeast(0)
        return result.options.takeIf { it.isNotEmpty() }
    }
    override fun markPrepared() { if(!closed.get() && candidate) { plan.observe(lastProvider,true);candidate=false } }
    override fun close() { closed.set(true) }
    private fun timeoutFailure()=providerFailure("VIDEO_SOURCE_TIMEOUT","source_select",FailureKind.TIMEOUT)
}

private data class ProviderAttempt(val options:List<RuleOption> = emptyList(),val failure:AppFailure?=null,val timedOut:Boolean=false)
private suspend fun bounded(limit:Long,block:suspend()->List<RuleOption>):ProviderAttempt {
    val owner=currentCoroutineContext()
    return try {
        withTimeout(limit.coerceAtLeast(1)) { ProviderAttempt(block()) }
    } catch(e:TimeoutCancellationException) { owner.ensureActive();ProviderAttempt(failure=AppFailure(FailureKind.TIMEOUT,"VIDEO_SOURCE_TIMEOUT",code="VIDEO_SOURCE_TIMEOUT",stage="source_select"),timedOut=true) }
    catch(e:CancellationException) { throw e }
    catch(e:AppException) { ProviderAttempt(failure=e.failure) }
    catch(e:RuleFault) { ProviderAttempt(failure=e.toAppException().failure) }
    catch(e:NetworkException) { ProviderAttempt(failure=AppFailure(when(e.kind) { NetworkFailure.INPUT->FailureKind.INVALID_INPUT;NetworkFailure.TLS->FailureKind.TLS;NetworkFailure.TIMEOUT->FailureKind.TIMEOUT;NetworkFailure.BUSINESS->FailureKind.BUSINESS;NetworkFailure.AUTH->FailureKind.LOGIN_REQUIRED;NetworkFailure.SIGNATURE->FailureKind.SIGNATURE;else->FailureKind.NETWORK },e.code,code=e.code,stage="source_select",httpStatus=e.status,networkReason=e.networkReason,responseBytes=e.responseBytes)) }
    catch(_:Exception) { owner.ensureActive();ProviderAttempt(failure=AppFailure(FailureKind.RULE_RUNTIME,"RESOLVER_EXECUTION_FAILED",code="RESOLVER_EXECUTION_FAILED",stage="source_select")) }
}
private fun convert(options:List<RuleOption>)=options.map { option->ResolvedRendition(option.url,option.backupUrls,option.key,option.quality,option.codec,option.width,option.height,option.durationSeconds.takeIf { it>0 }?.let { Math.multiplyExact(it,1000) }) }

internal fun providerFreshRetryable(failure:AppFailure):Boolean {
    if(failure.kind in setOf(FailureKind.TLS,FailureKind.BUSINESS,FailureKind.LOGIN_REQUIRED,FailureKind.SESSION_CHANGED)) return false
    return failure.code=="VIDEO_MODEL_EMPTY" && failure.httpStatus==200 || failure.code in setOf("VIDEO_MODEL_TRANSPORT","VIDEO_MODEL_READ") || failure.code=="VIDEO_MODEL_HTTP" && failure.httpStatus in setOf(408,425,429,500,502,503,504)
}
internal fun providerSourceFallbackAllowed(failure:AppFailure):Boolean {
    if(failure.kind in setOf(FailureKind.BUSINESS,FailureKind.LOGIN_REQUIRED,FailureKind.SESSION_CHANGED,FailureKind.CHALLENGE,FailureKind.PERMISSION,FailureKind.LOCKED,FailureKind.TLS,FailureKind.CACHE,FailureKind.STORAGE)) return false
    if(failure.kind==FailureKind.NETWORK || failure.kind==FailureKind.TIMEOUT && failure.code!="VIDEO_SOURCE_TIMEOUT") return true
    if(providerFreshRetryable(failure)) return true
    if(failure.stage=="video_tab" && failure.code in setOf("VIDEO_TAB_TRANSPORT","VIDEO_TAB_READ")) return true
    if(failure.stage in setOf("video_tab","video_model","multi_video_model") && failure.httpStatus?.let { it==408 || it==425 || it in 500..599 }==true) return true
    return failure.code in setOf("VIDEO_MODEL_MISSING","VIDEO_MODEL_LIST_EMPTY","VIDEO_MODEL_JSON","VIDEO_MODEL_NO_QUALITY","DEVICE_REGISTER_FAILED","DEVICE_REGISTER_READ")
}
internal fun providerMediaFallbackAllowed(failure:AppFailure):Boolean {
    if(failure.kind in setOf(FailureKind.BUSINESS,FailureKind.LOGIN_REQUIRED,FailureKind.SESSION_CHANGED,FailureKind.CHALLENGE,FailureKind.PERMISSION,FailureKind.LOCKED,FailureKind.TLS,FailureKind.CACHE,FailureKind.STORAGE)) return false
    return failure.code in setOf("MEDIA_DOWNLOAD_HTTP","MEDIA_DOWNLOAD_FAILED","MEDIA_DOWNLOAD_FAILED_TIMEOUT","MEDIA_DECRYPT_FAILED","RANGE_INIT_TRANSPORT","RANGE_INIT_TRANSPORT_TIMEOUT") || failure.code=="RANGE_INIT_HTTP" && failure.httpStatus!=null && failure.httpStatus!=200
}
private fun providerTargetRetryable(failure:AppFailure?)=failure!=null && failure.code in setOf("VIDEO_MODEL_TRANSPORT","VIDEO_MODEL_HTTP","VIDEO_MODEL_READ","VIDEO_MODEL_EMPTY","VIDEO_MODEL_MISSING","VIDEO_MODEL_LIST_EMPTY","VIDEO_MODEL_JSON","FALLBACK_API_FAILED","DEVICE_REGISTER_FAILED")
