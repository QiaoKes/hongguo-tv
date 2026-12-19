// SPDX-License-Identifier: GPL-3.0-only
// Protocol behavior ported from the retained v2 minireel source providers.
package rocks.aston.hongguotv.core.rules

import rocks.aston.hongguotv.core.playback.SwitchTiming
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import javax.net.ssl.SSLException
import java.net.SocketTimeoutException
import java.io.IOException

internal const val PROVIDER_MULTI_PATH = "/novel/player/multi_video_model/v1/"
internal const val PROVIDER_SINGLE_PATH = "/novel/player/video_model/v1/"
internal const val PROVIDER_TAB_PATH = "/reading/bookapi/video_tab/multi_video_model/v1/"
internal const val PROVIDER_TAB_HOST = "https://api5-normal-sinfonlineb.fqnovel.com"
// Public series metadata uses the Passport API origin.  The reference client
// keeps this separate from the sinfonlineb video-model origin.
internal const val PROVIDER_DIRECTORY_HOST = "https://api5-normal-lq.fqnovel.com"
internal const val PROVIDER_LEGACY_SINGLE_HOST = "https://api5-normal-sinfonlinea.fqnovel.com"
/** Ordered playback model routes used by the current mobile client. */
private val MOBILE_MODEL_HOSTS = listOf(
    "https://api5-normal-sinfonlineb.fqnovel.com",
    "https://api5-normal-sinfonlinea.fqnovel.com",
)
private const val PLAYBACK_UA = "com.phoenix.read/71532 (Linux; U; Android 9; SM-N9860; Build/PQ3A.190705.10241111;tt-ok/3.12.13.20)"
private const val SINGLE_UA = "com.phoenix.read/73932 (Linux; U; Android 14; zh_CN; 23127PN0CC; Build/UKQ1.230804.001; Cronet/TTNetVersion:8d40f833 2026-03-03 QuicVersion:21ac1950 2025-11-18)"
private const val REGISTERED_UA = "com.phoenix.read/73532 (Linux; U; Android 16; zh_CN; 25053RT47C; Build/BP2A.250605.031.A3; Cronet/TTNetVersion:04657795 2026-01-23 QuicVersion:c67e9834 2025-09-08)"
private const val MOBILE_UA = "com.phoenix.read/73932 (Linux; U; Android 12; zh_CN_#Hans; PGT-AN10; Build/V417IR;tt-ok/3.12.13.20)"
private const val MYDOUYIN_UA = "com.phoenix.read/74332 (Linux; U; Android 14; zh_CN; 23127PN0CC; Build/UKQ1.230804.001; Cronet/TTNetVersion:8d40f833 2026-03-03 QuicVersion:21ac1950 2025-11-18)"
private const val RECOVERY_UA = "com.phoenix.read/73932 (Linux; U; Android 16; zh_CN; 25053RT47C; Build/BP2A.250605.031.A3; Cronet/TTNetVersion:04657795 2026-01-23 QuicVersion:c67e9834 2025-09-08)"
private const val FALLBACK_UA = "com.phoenix.read/71332 (Linux; U; Android 16; zh_CN; 25053RT47C; Build/BP2A.250605.031.A3; Cronet/TTNetVersion:04657795 2026-01-23 QuicVersion:c67e9834 2025-09-08)"

internal fun providerFailure(code: String, stage: String, kind: FailureKind = FailureKind.INVALID_DATA, status: Int? = null,
    networkReason: NetworkReason? = null, responseBytes: Long? = null): AppException =
    AppException(AppFailure(kind, code, code = code, stage = stage, httpStatus = status,
        networkReason = networkReason, responseBytes = responseBytes))

private fun providerTransportKind(error:Exception):FailureKind {
    val causes=generateSequence<Throwable>(error) { it.cause?.takeUnless { cause->cause===it } }.take(8).toList()
    return when {
        causes.any { it is SSLException || it is NetworkException && it.kind==NetworkFailure.TLS }->FailureKind.TLS
        causes.any { it is SocketTimeoutException || it is NetworkException && it.kind==NetworkFailure.TIMEOUT }->FailureKind.TIMEOUT
        causes.any { it is IOException || it is NetworkException }->FailureKind.NETWORK
        else->FailureKind.INVALID_DATA
    }
}

internal class ProviderDevice(val passport: PassportDevice, val cookie: String) {
    fun identity() = mapOf("device_id" to passport.deviceId, "iid" to passport.installId, "cdid" to passport.cdid, "klink_egdi" to "")
    override fun toString() = "ProviderDevice(redacted=true)"
}

/** A canceled waiter never cancels registration shared by a different preparation. */
internal class ProviderIdentity(private val scope: CoroutineScope, private val register: suspend () -> ProviderDevice, private val now: () -> Long) {
    private val mutex = Mutex()
    private var device: ProviderDevice? = null
    private var pending: Deferred<ProviderDevice>? = null
    private var refreshAfter = 0L
    private fun begin(): Deferred<ProviderDevice> = scope.async(start = CoroutineStart.LAZY) {
        withTimeout(8_000) { register() }.also { found -> mutex.withLock { device = found } }
    }.also { deferred -> pending = deferred; deferred.start() }
    suspend fun get(): ProviderDevice {
        currentCoroutineContext().ensureActive()
        val work = mutex.withLock { pending?.takeIf { !it.isCompleted } ?: device?.let { return it } ?: begin() }
        return try { work.await() } finally { mutex.withLock { if (pending === work && work.isCompleted) pending = null } }
    }
    suspend fun existing(): ProviderDevice? = mutex.withLock { device }
    suspend fun refreshAfterEmpty(failed: ProviderDevice): ProviderDevice {
        currentCoroutineContext().ensureActive()
        val work = mutex.withLock {
            pending?.takeIf { !it.isCompleted } ?: run {
                device?.takeIf { it !== failed }?.let { return it }
                if (now() < refreshAfter) throw providerFailure("DEVICE_REFRESH_COOLDOWN", "device_register")
                refreshAfter = now() + 600_000
                begin()
            }
        }
        return try { work.await() } finally { mutex.withLock { if (pending === work && work.isCompleted) pending = null } }
    }
}

internal class NativePlaybackProviders(
    private val transport: RuleHttpTransport,
    private val now: () -> Long = System::currentTimeMillis,
    private val customDevice: () -> Pair<String, String>? = { null },
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val signer = PlaybackSigner()
    // Official tab and V5 requests have separate anonymous profiles. Each
    // profile is reused throughout one bounded resolver attempt.
    private val tabIdentity = ProviderIdentity(scope, { register() }, now)
    private val v5Identity = ProviderIdentity(scope, { register() }, now)
    private val legacyIdentity = ProviderIdentity(scope, { register() }, now)
    private val singleIdentity = ProviderIdentity(scope, { register() }, now)

    override fun close() { scope.cancel() }

    suspend fun execute(method: String, url: String, headers: Map<String, String>, body: ByteArray = byteArrayOf(), stage: String, prefix: String = "VIDEO_MODEL", limit: Int = RuleLimits.HTTP_BODY, timeoutMs: Long = 35_000): RuleHttpResponse {
        val started = System.nanoTime()
        val owner = currentCoroutineContext()
        owner.ensureActive()
        // Keep route evidence available to the projector diagnostic dump while
        // excluding URLs, query strings, cookies and signed headers.
        SwitchTiming.mark("provider_request stage=$stage prefix=$prefix method=$method")
        val response = try { withContext(Dispatchers.IO) { transport.execute(RuleHttpRequest(method, url, headers, body, timeoutMs) { !owner.isActive }) } }
        catch (e: CancellationException) { throw e }
        catch (e: AppException) { throw e }
        catch (e: Exception) {
            owner.ensureActive()
            throw providerFailure("${prefix}_TRANSPORT", stage, providerTransportKind(e), networkReason = transportFailureReason(e))
        }
        owner.ensureActive()
        SwitchTiming.mark("http $stage $prefix status=${response.status} bytes=${response.body.size} retryAfter=${response.retryAfter} ms=${(System.nanoTime() - started) / 1_000_000}")
        if (response.status !in 200..299) throw providerFailure("${prefix}_HTTP", stage, FailureKind.HTTP, response.status, responseBytes = response.body.size.toLong())
        if (response.body.size > limit) throw providerFailure("${prefix}_READ", stage)
        if (response.body.all { it.toInt().toChar().isWhitespace() }) throw providerFailure(if (response.retryAfter) "${prefix}_THROTTLED" else "${prefix}_EMPTY", stage, if (response.retryAfter) FailureKind.RATE_LIMITED else FailureKind.INVALID_DATA, response.status, responseBytes = response.body.size.toLong())
        return response
    }

    private suspend fun register(single: Boolean = false, registeredSingle: Boolean = false): ProviderDevice {
        val stamp = now(); val passport = PassportDeviceCrypto.newDevice(stamp)
        SwitchTiming.mark("provider_register single=$single registeredSingle=$registeredSingle")
        var payload = RuleJson.parse(PassportDeviceCrypto.payload(passport, stamp), RuleLimits.HTTP_BODY).jsonObject
        var query: Map<String,String> = if (single) singleQuery(ProviderDevice(passport, "")) else registeredQuery(ProviderDevice(passport, ""))
        val headers = linkedMapOf<String, String>()
        if (registeredSingle) {
            payload = buildJsonObject {
                put("magic_tag", "ss_app_log"); put("_gen_time", stamp)
                put("header", buildJsonObject {
                    put("display_name", "红果免费短剧"); put("aid", 8662); put("app_version", "7.3.5.32"); put("version_code", 73532); put("manifest_version_code",73532); put("update_version_code",73532)
                    put("channel","update_64"); put("package","com.phoenix.read"); put("app_language","zh"); put("os","Android"); put("os_version","16"); put("os_api",36); put("device_model","25053RT47C"); put("device_brand","Redmi"); put("device_manufacturer","Xiaomi")
                    put("cpu_abi","arm64-v8a"); put("density_dpi",520); put("display_density","xxhdpi"); put("resolution","2772x1280"); put("language","zh"); put("timezone",8); put("access","wifi"); put("openudid",passport.openUdid); put("clientudid",passport.clientUdid); put("cdid",passport.cdid)
                    put("region","CN"); put("tz_name","Asia/Shanghai"); put("tz_offset",28800); put("sim_region","cn"); put("device_platform","android"); put("not_request_sender",0); put("is_system_app",0); put("sdk_flavor","china"); put("rom","OS2.0"); put("rom_version","BP2A.250605.031.A3")
                })
            }
            query = query + mapOf("req_id" to passport.clientUdid, "_rticket" to stamp.toString())
            headers.putAll(mapOf("User-Agent" to REGISTERED_UA,"Content-Type" to "application/json; charset=utf-8","Accept" to "application/json"))
        } else {
            if (single) {
                val h = payload.getValue("header").jsonObject.toMutableMap()
                mapOf("display_name" to "红果免费短剧", "app_version" to "7.3.9.32", "app_version_minor" to "7.3.9.32", "channel" to "xiaomi_8662_64", "device_brand" to "Xiaomi", "device_manufacturer" to "Xiaomi", "device_model" to "23127PN0CC", "os_version" to "14", "resolution" to "2670x1200", "device_id" to "0", "install_id" to "0", "req_id" to passport.clientUdid).forEach { (k,v) -> h[k] = JsonPrimitive(v) }
                mapOf("version_code" to 73932,"manifest_version_code" to 73932,"update_version_code" to 73932,"os_api" to 34,"density_dpi" to 460).forEach { (k,v) -> h[k] = JsonPrimitive(v) }
                h["oaid"] = buildJsonObject { put("req_id",passport.cdid); put("hw_id_version_code","0"); put("take_ms","6"); put("is_track_limited","false"); put("query_times","1"); put("id",passport.cdid); put("time",(stamp-200).toString()) }
                payload = JsonObject(payload + ("header" to JsonObject(h)))
            }
            query = query + mapOf("tt_data" to "a", "ts" to (stamp/1000).toString(),"_rticket" to stamp.toString(),"package" to "com.phoenix.read")
            headers.putAll(mapOf("User-Agent" to if(single) SINGLE_UA else REGISTERED_UA,"Content-Type" to "application/octet-stream;tt-data=a","Accept" to "application/json; charset=utf-8,application/x-protobuf","Content-Encoding" to "gzip","X-Tt-Request-Tag" to "t=0;n=1","Log-Encode-Type" to "gzip","Lc" to "102","Sdk-Version" to "2","Passport-Sdk-Version" to "60755","Passport-Sdk-Settings" to "device_transfer_s_0,device_transfer_ab_1","X-SS-DP" to "8662","X-Vc-Bdturing-Sdk-Version" to "4.0.3.cn","X-Tt-Store-Region" to "cn","X-Tt-Store-Region-Src" to "did","X-Khronos" to (stamp/1000).toString(),"X-Argus" to Base64.getEncoder().encodeToString(PassportPrimitives.le((stamp/1000).toInt())),"X-SS-Req-Ticket" to stamp.toString()))
        }
        query = query - "device_id" - "iid"
        val raw = if(registeredSingle) providerJson(payload) else PassportDeviceCrypto.encrypt(providerJson(payload))
        val encoded = WireEncoding.query(query.mapValues { listOf(it.value) })
        if (!registeredSingle) {
            headers["X-SS-STUB"] = NetworkCrypto.hex(NetworkCrypto.hash("md5",raw))
            val n = NetworkCrypto.random(2); headers["X-Gorgon"] = PassportPrimitives.gorgon(encoded,raw,(stamp/1000).toInt(),(n[0].toInt() and 255) or ((n[1].toInt() and 255) shl 8))
        }
        val base = if(single) "https://log5-applog-lq.fqnovel.com" else "https://log.snssdk.com"
        val response = execute("POST","$base/service/2/device_register/?$encoded",headers,raw,"device_register","DEVICE_REGISTER",if(registeredSingle) 64*1024 else 4*1024*1024,8_000)
        val bytes = if(PassportDeviceCrypto.isEncrypted(response.body)) PassportDeviceCrypto.decrypt(response.body) else response.body
        val root = parse(bytes,"device_register","DEVICE_REGISTER_INVALID")
        val did = root.text("device_id_str").ifEmpty { root.text("device_id") }; val iid = root.text("install_id_str").ifEmpty { root.text("install_id") }
        if(!Regex("[0-9]{1,32}").matches(did) || !Regex("[0-9]{1,32}").matches(iid) || did.all { it=='0' } || iid.all { it=='0' }) throw providerFailure("DEVICE_REGISTER_INVALID","device_register")
        val cookies = if(registeredSingle) emptyMap() else response.cookies.filterKeys { it in ruleCookieNames } + ("install_id" to iid)
        return ProviderDevice(passport.copy(deviceId=did,installId=iid),cookies.toSortedMap().entries.joinToString("; ") { "${it.key}=${it.value}" })
    }

    suspend fun tab(request: RuleRequest): List<RuleOption> = tabWithDevice(request,tabIdentity.get())
    private suspend fun tabWithDevice(request: RuleRequest, device: ProviderDevice): List<RuleOption> {
        SwitchTiming.mark("provider_route tab")
        val query = legacyQuery(device) + tabQuery(request.vid) + ("_rticket" to now().toString())
        val response = execute("GET",PROVIDER_TAB_HOST+PROVIDER_TAB_PATH+"?"+WireEncoding.query(query.mapValues { listOf(it.value) }),mapOf("User-Agent" to PLAYBACK_UA,"Accept" to "application/json; charset=utf-8","Cookie" to device.cookie),stage="video_tab",prefix="VIDEO_TAB")
        val root = parse(response.body,"video_tab","VIDEO_TAB_JSON"); checkBusiness(root,"video_tab")
        return options(tabEnvelope(root,request.vid,false),request,"video_tab")
    }

    suspend fun mobile(request: RuleRequest): List<RuleOption> {
        val device = v5Identity.get()
        var first: AppException? = null
        for((index,host) in MOBILE_MODEL_HOSTS.withIndex()) {
            SwitchTiming.mark("provider_route mobile_v5 ordinal=${index + 1}")
            try { return mobileRequest(request,device,host) }
            catch(e:AppException) {
                if(first==null) first=e
                if(e.failure.code=="VIDEO_MODEL_THROTTLED") throw e
                if (!e.isEmptyModel()) throw e
            }
        }
        for((index,host) in MOBILE_MODEL_HOSTS.withIndex()) {
            SwitchTiming.mark("provider_route mydouyin_v5 ordinal=${index + 1}")
            try { return myDouyinRequest(request,device,host) }
            catch(e:AppException) {
                if(e.failure.code=="VIDEO_MODEL_THROTTLED") throw e
                if (!e.isEmptyModel()) throw e
                if (first == null) first = e
            }
        }
        val official = tabIdentity.existing()
        if (official != null && official !== device) {
            for((index,host) in MOBILE_MODEL_HOSTS.withIndex()) {
                SwitchTiming.mark("provider_route mydouyin_official ordinal=${index + 1}")
                try { return myDouyinRequest(request,official,host) }
                catch(e:AppException) {
                    if(e.failure.code=="VIDEO_MODEL_THROTTLED") throw e
                    if(!e.isEmptyModel()) throw e
                    if(first == null) first = e
                }
            }
        }
        try {
            SwitchTiming.mark("provider_route video_tab_recovery")
            val query=mobileQuery(device)+tabQuery(request.vid)
            val keys=query.keys.toList()+"_rticket"
            val signed=signer.signMobileV5(query.mapValues { listOf(it.value) },null,now(),keys)
            val response=execute("GET",MOBILE_MODEL_HOSTS.last()+PROVIDER_TAB_PATH+"?"+signed.query,(signed.headers-"X-SS-STUB")+mapOf("User-Agent" to RECOVERY_UA,"Accept" to "application/json; charset=utf-8","Accept-Language" to "zh-CN,zh;q=0.9"),stage="video_tab",prefix="VIDEO_TAB")
            val root=parse(response.body,"video_tab","VIDEO_TAB_JSON");checkBusiness(root,"video_tab")
            return options(tabEnvelope(root,request.vid,true),request,"video_tab")
        } catch (e: AppException) {
            if (e.failure.code?.endsWith("_THROTTLED") == true) throw e
            if (!e.isEmptyModel()) throw first ?: e
        }
        throw first ?: providerFailure("VIDEO_MODEL_EMPTY", "multi_video_model", status = 200, responseBytes = 0)
    }

    // Upstream can return either a zero-byte body or a body containing only
    // whitespace with HTTP 200. Both mean the same empty model and must keep
    // the bounded V5 -> MyDouyin -> video_tab recovery chain alive.
    private fun AppException.isEmptyModel() = failure.code in setOf("VIDEO_MODEL_EMPTY", "VIDEO_TAB_EMPTY") &&
        failure.httpStatus == 200

    suspend fun mobileDirectory(payload: JsonObject): JsonObject {
        val seed = PassportDeviceCrypto.newDevice(now()).copy(
            deviceId = PassportDeviceCrypto.randomId(), installId = PassportDeviceCrypto.randomId(),
        )
        val device = ProviderDevice(seed, "")
        // The reference client's public preload call is a plain JSON POST.
        // Its sorted Passport V5 signature covers those exact uncompressed
        // bytes. The compressed MyDouyin profile is only for video_model.
        val body = payload.toString().toByteArray()
        val values = directoryQuery(device)
        return try {
            directoryRequest(PROVIDER_DIRECTORY_HOST, "/novel/player/multi_video_detail/preload/v1", values, body)
        } catch (preloadError: AppException) {
            // The reference client falls back when preload is empty, malformed,
            // or rejected.  video_detail has a different response envelope,
            // so normalize it to the app-directory shape consumed by parsing.
            val id = payload["series_id"]?.jsonPrimitive?.contentOrNull
                ?: throw preloadError
            val singleBody = buildJsonObject {
                put("series_id", id)
                put("biz_param", buildJsonObject {
                    put("caller_scene", "single_col")
                    put("detail_page_version", 0)
                    put("from_video_id", "")
                    put("need_all_video_definition", false)
                    put("need_mp4_align", false)
                    put("source", 4)
                    put("video_id_type", 1)
                })
            }.toString().toByteArray()
            val single = directoryRequest(PROVIDER_DIRECTORY_HOST, "/novel/player/video_detail/v1/", directoryQuery(device), singleBody)
            normalizeSingleDirectory(single, id)
        }
    }

    private suspend fun directoryRequest(host: String, path: String, values: Map<String, String>, body: ByteArray): JsonObject {
        val stamp = now()
        val signed = signer.signMobileV5(values.mapValues { listOf(it.value) }, body, stamp,
            values.keys.toList().sorted() + "_rticket")
        val response = execute(
            "POST", "$host$path?${signed.query}",
            signed.headers + mapOf(
                "User-Agent" to REGISTERED_UA, "Content-Type" to "application/json; charset=utf-8",
                "Accept" to "application/json", "Accept-Encoding" to "identity",
                "X-XS-From-Web" to "0", "Sdk-Version" to "2", "Passport-Sdk-Version" to "6031190", "X-SS-DP" to "8662",
                "X-Tt-Store-Region" to "cn", "X-Tt-Store-Region-Src" to "did",
            ), body, "series_directory", prefix = "DIRECTORY", timeoutMs = 6_000,
        )
        return parse(response.body, "series_directory", "DIRECTORY_JSON")
    }

    private fun normalizeSingleDirectory(root: JsonObject, id: String): JsonObject {
        val entry = root["data"] as? JsonObject
            ?: throw providerFailure("DIRECTORY_JSON", "series_directory")
        if (entry["video_data"] !is JsonObject)
            throw providerFailure("DIRECTORY_JSON", "series_directory")
        return buildJsonObject {
            root.forEach { (key, value) -> if (key != "data") put(key, value) }
            put("data", buildJsonObject { put(id, entry) })
        }
    }

    private suspend fun mobileRequest(request:RuleRequest,device:ProviderDevice,host:String):List<RuleOption> {
        val body=NetworkCrypto.gzip(modelBody(request,1,relate=true,scene="player"))
        val signed=signer.signMobileV5(mobileQuery(device).mapValues { listOf(it.value) },body,now())
        // Foreground playback and prefetch share the official player route and body scene.
        val response=execute("POST",host+"/novel/player/multi_video_model/player/v1?"+signed.query,signed.headers+mapOf("User-Agent" to MOBILE_UA,"Content-Type" to "application/json; charset=utf-8","Content-Encoding" to "gzip","Accept" to "application/json"),body,"multi_video_model",limit=2*1024*1024,timeoutMs=8_000)
        val root=parse(response.body,"multi_video_model","VIDEO_MODEL_JSON");checkBusiness(root,"multi_video_model")
        val data=root["data"] as? JsonObject;val rows=data?.get(request.contentType) as? JsonObject ?: data
        val entry=rows?.get(request.vid) as? JsonObject
        if(entry?.get("video_model")==null) throw providerFailure("VIDEO_MODEL_MISSING","multi_video_model")
        return options(buildJsonObject { put("data",buildJsonObject { put(request.vid,entry) }) },request,"multi_video_model")
    }

    private suspend fun myDouyinRequest(request: RuleRequest, device: ProviderDevice, host: String): List<RuleOption> {
        val body = NetworkCrypto.gzip(modelBody(request, 1, relate = true, scene = "player"))
        val values = myDouyinQuery(device)
        val stamp = now()
        val signed = signer.signMyDouyinV5(values.mapValues { listOf(it.value) }, body, stamp)
        val headers = signed.headers + mapOf(
            "User-Agent" to MYDOUYIN_UA,
            "Content-Type" to "application/json; charset=utf-8",
            "Content-Encoding" to "gzip",
            "Accept" to "application/json; charset=utf-8,application/x-protobuf",
            "X-SS-DP" to "8662",
            "Lc" to "101",
            "X-XS-From-Web" to "0",
            "X-Reading-Request" to "$stamp-${randomWords()[0] and Int.MAX_VALUE}",
        )
        val response = execute(
            method = "POST", url = "$host/novel/player/multi_video_model/player/v1?${signed.query}",
            headers = headers, body = body, stage = "multi_video_model", limit = 2 * 1024 * 1024, timeoutMs = 8_000,
        )
        val root = parse(response.body, "multi_video_model", "VIDEO_MODEL_JSON")
        checkBusiness(root, "multi_video_model")
        val data = root["data"] as? JsonObject
        val rows = data?.get(request.contentType) as? JsonObject ?: data
        val entry = rows?.get(request.vid) as? JsonObject
        if (entry?.get("video_model") == null) throw providerFailure("VIDEO_MODEL_MISSING", "multi_video_model")
        return options(buildJsonObject { put("data", buildJsonObject { put(request.vid, entry) }) }, request, "multi_video_model")
    }

    suspend fun registeredLegacy(request:RuleRequest):List<RuleOption> {
        var last:AppException?=null
        var device = legacyIdentity.get()
        val hosts = listOf(PROVIDER_TAB_HOST,"https://api5-normal-hl.fqnovel.com")
        // The reference client gives the legacy POST fallback one fresh
        // identity after both hosts reject the first identity. Keep the total
        // bounded to two rounds and two hosts per round.
        repeat(2) { round ->
            for((index,host) in hosts.withIndex()) {
                try { return legacyRequest(request,device,host+PROVIDER_MULTI_PATH,true,true,index>0) }
                catch(e:AppException) {
                    last=e
                    if(!providerFreshRetryable(e.failure)) throw e
                }
            }
            if (round == 0) device = legacyIdentity.refreshAfterEmpty(device)
        }
        throw last ?: providerFailure("VIDEO_MODEL_EMPTY","multi_video_model")
    }

    private suspend fun legacyRequest(request:RuleRequest,device:ProviderDevice,endpoint:String,signed:Boolean,plain:Boolean,fresh:Boolean):List<RuleOption> {
        val stamp=now();val query=legacyQuery(device)+("_rticket" to stamp.toString())
        val raw=modelBody(request,if(plain) 3 else 1);val body=if(plain) raw else NetworkCrypto.gzip(raw)
        val signature=if(signed) signer.signLegacy(query.mapValues { listOf(it.value) },body,stamp,device.passport.deviceId) else PassportSigner.SignedRequest(WireEncoding.query(query.mapValues { listOf(it.value) }),emptyMap())
        val headers=signature.headers+mapOf("User-Agent" to PLAYBACK_UA,"Accept" to "application/json; charset=utf-8,application/x-protobuf","Content-Type" to if(plain) "application/json; charset=UTF-8" else "application/json; charset=utf-8")+
            (if(plain) mapOf("Passport-Sdk-Version" to "50561","X-Tt-Request-Tag" to "t=0;n=0","X-Vc-Bdturing-Sdk-Version" to "3.7.2.cn") else mapOf("Content-Encoding" to "gzip"))+(if(fresh) mapOf("Connection" to "close") else emptyMap())
        val response=execute("POST",endpoint+"?"+signature.query,headers,body,"multi_video_model")
        return options(parse(response.body,"multi_video_model","VIDEO_MODEL_JSON"),request,"multi_video_model")
    }

    suspend fun registeredSingle(request:RuleRequest):List<RuleOption> {
        val device=singleIdentity.get()
        val body=providerJson(buildJsonObject { put("video_id",request.vid);put("content_type",1);put("biz_param",buildJsonObject { put("need_all_video_definition",true);put("video_platform",3) }) })
        val signed=signer.signSingleRegistered(registeredQuery(device).mapValues { listOf(it.value) },body,now())
        val response=execute("POST",PROVIDER_TAB_HOST+PROVIDER_SINGLE_PATH+"?"+signed.query,signed.headers+mapOf("User-Agent" to REGISTERED_UA,"Content-Type" to "application/json; charset=utf-8","Accept" to "application/json","X-XS-From-Web" to "0","Sdk-Version" to "2"),body,"video_model",timeoutMs=4_000)
        val root=parse(response.body,"video_model","VIDEO_MODEL_JSON");val data=root["data"] as? JsonObject
        val model=data?.get("video_model")
        val changed=when {
            model is JsonPrimitive && model.isString -> runCatching { JsonPrimitive(Base64.getDecoder().decode(model.content).toString(Charsets.UTF_8)) }.getOrDefault(model)
            model==null && data!=null && (data.containsKey("video_list")||data.containsKey("fallback_api")) -> data
            else -> model
        }
        val normalized=if(changed!=null && data!=null) JsonObject(root+("data" to JsonObject(data+("video_model" to changed)))) else root
        return options(normalized,request,"video_model").also { if(it.isEmpty()) throw providerFailure("VIDEO_MODEL_NO_QUALITY","video_model") }
    }
    suspend fun legacySingle(request:RuleRequest):List<RuleOption> {
        var last:AppException?=null
        val device=singleIdentity.get()
        repeat(2) {
            try {
                val body=providerJson(buildJsonObject { put("video_id",request.vid);put("biz_param",buildJsonObject { put("video_id_type",0);put("need_all_video_definition",true);put("video_platform",3) }) })
                val stamp=now();val signed=signer.signLegacy(singleQuery(device).mapValues { listOf(it.value) },body,stamp,device.passport.deviceId)
                val headers=signed.headers+mapOf("User-Agent" to SINGLE_UA,"Content-Type" to "application/json; charset=UTF-8","Accept" to "application/json; charset=utf-8,application/x-protobuf","Passport-Sdk-Version" to "50561","X-Vc-Bdturing-Sdk-Version" to "3.7.2.cn","X-Tt-Request-Tag" to "t=0;n=0","X-SS-DP" to "8662","Lc" to "101","Cookie" to device.cookie,"X-Reading-Request" to "$stamp-${randomWords()[0] and Int.MAX_VALUE}")
                val response=execute("POST",PROVIDER_LEGACY_SINGLE_HOST+PROVIDER_SINGLE_PATH+"?"+signed.query,headers,body,"video_model",timeoutMs=8_000)
                return options(parse(response.body,"video_model","VIDEO_MODEL_JSON"),request,"video_model")
            }catch(e:AppException) { last=e;if(!providerSourceFallbackAllowed(e.failure)) throw e }
        }
        throw last!!
    }

    suspend fun custom(request:RuleRequest):List<RuleOption> {
        val value=customDevice() ?: return emptyList()
        if(!Regex("[0-9]{1,32}").matches(value.first) || value.first.all { it=='0' } || value.second.isNotEmpty() && !Regex("[0-9]{1,32}").matches(value.second)) return emptyList()
        val device=ProviderDevice(PassportDevice(value.first,value.second,"","","",0),"")
        return coroutineScope {
            val results=kotlinx.coroutines.channels.Channel<Result<List<RuleOption>>>(6)
            val jobs=listOf("api5-normal-sinfonlinea","api5-normal-sinfonlinec","api5-normal-sinfonlineb","api3-normal-sinfonlinea","api3-normal-sinfonlineb","api3-normal-sinfonlinec").map { host -> launch {
                val result=runCatching {
                    var failure:AppException?=null
                    repeat(3) { attempt ->
                        try { return@runCatching legacyRequest(request,device,"https://$host.fqnovel.com$PROVIDER_MULTI_PATH",attempt!=2,false,attempt>0) }
                        catch(e:AppException) { failure=e;if(e.failure.code !in setOf("VIDEO_MODEL_EMPTY","VIDEO_MODEL_MISSING","VIDEO_MODEL_LIST_EMPTY")) throw e }
                    }
                    throw failure!!
                }
                results.send(result)
            } }
            try {
                var last:Throwable?=null
                repeat(jobs.size) { val result=results.receive();val found=result.getOrNull();if(!found.isNullOrEmpty()) return@coroutineScope found;last=result.exceptionOrNull() }
                last?.let { throw it };emptyList()
            }finally { jobs.forEach { it.cancel() };results.cancel() }
        }
    }

    internal suspend fun options(root:JsonObject,request:RuleRequest,stage:String):List<RuleOption> {
        checkBusiness(root,stage)
        val data=root["data"] as? JsonObject
        val value=(data?.get(request.vid) as? JsonObject)?.get("video_model") ?: data?.get("video_model")
        val model=decodeModel(value) ?: throw providerFailure("VIDEO_MODEL_MISSING",stage)
        val compatible=compatibleModel(model)
        if(rows(compatible).isEmpty()) throw providerFailure("VIDEO_MODEL_LIST_EMPTY",stage)
        return modelOptions(compatible)
    }

    private suspend fun compatibleModel(model:JsonObject):JsonObject {
        if(rows(model).isNotEmpty() && !onlyByteVc2(model)) return model
        val fallback=fallbackApi(model["fallback_api"]);if(fallback.isEmpty()) return model
        val original=try { fetchFallback(fallback) } catch(e:CancellationException) { throw e } catch(e:AppException) { if(onlyByteVc2(model) && e.failure.kind!=FailureKind.BUSINESS) return model;throw e }
        if(!sameVideo(model,original)) { if(onlyByteVc2(model)) return model;throw providerFailure("FALLBACK_API_IDENTITY","fallback_api") }
        if(!onlyByteVc2(original)) return original
        for(codec in listOf("codec_type=1","codec_type=0&force_codec=h264","codec_type=3")) {
            currentCoroutineContext().ensureActive()
            val candidate=try { fetchFallback(fallbackCodecUrl(fallback,codec)) } catch(e:CancellationException) { throw e } catch(e:AppException) { if(e.failure.kind==FailureKind.BUSINESS) throw e;continue }
            if(sameVideo(model,candidate) && sameVideo(original,candidate) && modelOptions(candidate).isNotEmpty()) return candidate
        }
        return original
    }
    private suspend fun fetchFallback(raw:String):JsonObject = withTimeout(15_000) {
        var url=raw.trim()
        repeat(4) { hop ->
            if(!validRuleHttpUrl(url)) throw providerFailure("FALLBACK_API_URL","fallback_api")
            val owner=currentCoroutineContext()
            val response=try { withContext(Dispatchers.IO) { transport.execute(RuleHttpRequest("GET",url,mapOf("User-Agent" to FALLBACK_UA,"Accept" to "application/json; charset=utf-8,application/x-protobuf"),byteArrayOf(),15_000){!owner.isActive}) } }
            catch(e:CancellationException) { throw e } catch(e:Exception) { owner.ensureActive();throw providerFailure("FALLBACK_API_FAILED","fallback_api",providerTransportKind(e)) }
            owner.ensureActive()
            if(response.status in 300..399 && response.location.isNotEmpty() && hop<3) { url=URI(url).resolve(response.location).toString();return@repeat }
            if(response.status!=200) throw providerFailure("FALLBACK_API_HTTP","fallback_api",FailureKind.HTTP,response.status)
            val root=parse(response.body,"fallback_api","FALLBACK_API_INVALID");checkBusiness(root,"fallback_api")
            val info=root["video_info"] as? JsonObject ?: throw providerFailure("FALLBACK_API_INVALID","fallback_api");checkBusiness(info,"fallback_api")
            return@withTimeout info["data"] as? JsonObject ?: throw providerFailure("FALLBACK_API_INVALID","fallback_api")
        }
        throw providerFailure("FALLBACK_API_REDIRECT","fallback_api")
    }

    suspend fun profileRequest(profile:PlaybackProfile,request:RuleRequest,device:ProviderDevice,process:ProfileProcess,host:String,tab:Boolean):List<RuleOption> {
        val owner=currentCoroutineContext();val stage=if(tab) "video_tab" else "multi_video_model";val gate=if(tab) profile.tabGate else profile.modelGate
        val body=if(tab) byteArrayOf() else NetworkCrypto.gzip(profile.body(request.vid,request.contentType))
        val stamp=now();val random=randomWords()
        val signed=profile.sign(profile.query(device.identity(),request.vid,tab),body,stamp,random,process.copy(nowMs=stamp,launch=100+(random[0].toUInt()%21u).toInt(),pid=10001+(random[1].toUInt()%2000u).toInt())) { owner.ensureActive() }
        val headers=signed.headers+mapOf("User-Agent" to gate.userAgent,"Accept" to "application/json")+(if(tab) emptyMap() else mapOf("Content-Type" to "application/json; charset=utf-8","Content-Encoding" to "gzip","X-SS-STUB" to NetworkCrypto.hex(NetworkCrypto.hash("md5",body)).uppercase()))
        val response=execute(if(tab) "GET" else "POST","https://$host${gate.path}?${signed.query}",headers,body,stage,limit=2*1024*1024,timeoutMs=8_000)
        val root=parse(response.body,stage,"VIDEO_MODEL_JSON");checkBusiness(root,stage)
        val envelope=if(tab) tabEnvelope(root,request.vid,true) else {
            val data=root["data"] as? JsonObject;val found=(data?.get(request.contentType) as? JsonObject ?: data)?.get(request.vid) as? JsonObject
            if(found?.get("video_model")==null) throw providerFailure("VIDEO_MODEL_MISSING",stage)
            buildJsonObject { put("data",buildJsonObject { put(request.vid,found) }) }
        }
        return options(envelope,request,stage).also { if(it.isEmpty()) throw providerFailure("VIDEO_MODEL_LIST_EMPTY",stage) }
    }
    fun profileIdentity() = ProviderIdentity(scope,{register()},now)
}

internal suspend fun createNativeProfileRuntime(bytes:ByteArray, version:String, transport:RuleHttpTransport):RuleRuntime {
    val owner=currentCoroutineContext();val profile=PlaybackProfile.parse(bytes){owner.ensureActive()};require(version.isNotEmpty())
    val providers=NativePlaybackProviders(transport);val identity=providers.profileIdentity();val stamp=System.currentTimeMillis()
    val process=ProfileProcess("A"+Base64.getUrlEncoder().withoutPadding().encodeToString(NetworkCrypto.random(18)),stamp,stamp,100,10001)
    return object:RuleRuntime {
        override suspend fun resolve(request:RuleRequest):List<RuleOption> {
            request.json();val device=identity.get()
            for(host in profile.tabGate.hosts) {
                try { return providers.profileRequest(profile,request,device,process,host,true) }
                catch(e:AppException) { if(e.failure.kind in setOf(FailureKind.BUSINESS,FailureKind.RATE_LIMITED)) throw e }
            }
            return providers.profileRequest(profile,request,device,process,profile.modelGate.host,false)
        }
        override fun close() { providers.close() }
    }
}

private fun parse(bytes:ByteArray,stage:String,code:String):JsonObject = try { RuleJson.parse(bytes,RuleLimits.HTTP_BODY,32).jsonObject }catch(_:Exception){throw providerFailure(code,stage)}
private fun JsonObject.text(key:String):String=(this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty()
private fun providerJson(value:JsonElement):ByteArray {
    fun sort(v:JsonElement):JsonElement=when(v) { is JsonObject -> JsonObject(v.toSortedMap().mapValues { sort(it.value) });is JsonArray -> JsonArray(v.map(::sort));else ->v }
    return RuleJson.canonical(sort(value)).toByteArray()
}
private fun decodeModel(value:JsonElement?):JsonObject? = when(value) { is JsonObject -> value;is JsonPrimitive -> if(value.isString) runCatching { RuleJson.parse(value.content.toByteArray(),RuleLimits.HTTP_BODY,32) as? JsonObject }.getOrNull() else null;else ->null }
private fun checkBusiness(root:JsonObject,stage:String) {
    val data=root["data"] as? JsonObject
    val code=listOf(root.text("code"),root.text("Code"),root.text("error_code"),data?.text("code").orEmpty(),data?.text("Code").orEmpty(),data?.text("error_code").orEmpty()).firstOrNull { it.isNotEmpty() }.orEmpty()
    if(code.isNotEmpty() && code!="0") throw providerFailure(if(stage=="video_tab") "VIDEO_TAB_BUSINESS" else if(stage=="fallback_api") "FALLBACK_API_BUSINESS" else "VIDEO_MODEL_BUSINESS",stage,FailureKind.BUSINESS)
}
private fun tabEnvelope(root:JsonObject,vid:String,exact:Boolean):JsonObject {
    val data=root["data"] as? JsonObject;val rows=data?.get("video_model_data") as? JsonObject ?: data
    val row=rows?.get(vid) as? JsonObject ?: if(exact) null else rows?.values?.filterIsInstance<JsonObject>()?.firstOrNull { it.containsKey("video_model") }
    val value=row?.get("video_model") ?: throw providerFailure("VIDEO_MODEL_MISSING","video_tab")
    if(exact && decodeModel(value)==null) throw providerFailure("VIDEO_MODEL_MISSING","video_tab")
    return buildJsonObject { put("data",buildJsonObject { put(vid,buildJsonObject { put("video_model",value) }) }) }
}
private fun modelBody(request:RuleRequest,level:Int,relate:Boolean=false,scene:String?=null):ByteArray=buildJsonObject {
    put("biz_param",buildJsonObject { put("detail_page_version",0);put("device_level",level);put("disable_digg_stat",false);if(relate)put("disable_video_relate_book",false);put("need_all_video_definition",true);put("need_mp4_align",false);put("use_os_player",false);put("use_server_dns",false);put("video_platform",1024) })
    put("mixed_video_id_map",buildJsonObject { put(request.contentType,buildJsonArray { add(request.vid) }) });scene?.let { put("dr_scene", it) }
}.toString().toByteArray()
private fun tabQuery(vid:String)=linkedMapOf("video_id" to vid,"video_id_type" to "0","device_level" to "1","need_all_video_definition" to "1","need_mp4_align" to "0","use_os_player" to "0","video_platform" to "1024","source" to "0","from_video_id" to "")
private fun legacyQuery(device:ProviderDevice)=linkedMapOf("ac" to "wifi","aid" to "8662","app_name" to "novelread","channel" to "update_64","cdid" to device.passport.cdid,"device_brand" to "Redmi","device_id" to device.passport.deviceId,"device_platform" to "android","device_type" to "25053RT47C","dpi" to "520","dragon_device_type" to "phone","host_abi" to "arm64-v8a","iid" to device.passport.installId,"is_android_pad_screen" to "0","language" to "zh","manifest_version_code" to "71332","need_personal_recommend" to "1","os" to "android","os_api" to "36","os_version" to "16","resolution" to "1280*2772","player_so_load" to "1","pv_player" to "71332","ssmix" to "a","update_version_code" to "71332","version_code" to "71332","version_name" to "7.1.3.32","compliance_status" to "0")
private fun registeredQuery(device:ProviderDevice)=linkedMapOf("aid" to "8662","app_name" to "novelread","version_code" to "73532","version_name" to "7.3.5.32","manifest_version_code" to "73532","update_version_code" to "73532","channel" to "update_64","device_platform" to "android","os" to "android","ssmix" to "a","device_type" to "25053RT47C","device_brand" to "Redmi","language" to "zh","os_api" to "36","os_version" to "16","resolution" to "1280*2772","dpi" to "520","ac" to "wifi","device_id" to device.passport.deviceId,"iid" to device.passport.installId)
private fun directoryQuery(device:ProviderDevice)=linkedMapOf(
    "ac" to "wifi", "aid" to "8662", "app_name" to "novelread", "channel" to "update_64",
    "device_brand" to "Redmi", "device_id" to device.passport.deviceId, "device_platform" to "android",
    "device_type" to "25053RT47C", "dpi" to "520", "iid" to device.passport.installId,
    "language" to "zh", "manifest_version_code" to "73532", "os" to "android", "os_api" to "36",
    "os_version" to "16", "resolution" to "1280*2772", "ssmix" to "a", "update_version_code" to "73532",
    "version_code" to "73532", "version_name" to "7.3.5.32",
)
private fun mobileQuery(device:ProviderDevice)=linkedMapOf("aid" to "8662","app_name" to "novelread","version_code" to "74332","version_name" to "7.4.3.32","manifest_version_code" to "74332","channel" to "vivo_8662_64","device_platform" to "android","device_type" to "PGT-AN10","os_version" to "12","update_version_code" to "74332","iid" to device.passport.installId,"cdid" to device.passport.cdid,"device_id" to device.passport.deviceId)
private fun myDouyinQuery(device:ProviderDevice)=linkedMapOf(
    "device_platform" to "android", "os" to "android", "ssmix" to "a", "cdid" to device.passport.cdid,
    "channel" to "xiaomi_8662_64", "aid" to "8662", "app_name" to "novelread", "version_code" to "74332",
    "version_name" to "7.4.3.32", "manifest_version_code" to "74332", "update_version_code" to "74332",
    "resolution" to "1200*2670", "dpi" to "460", "device_type" to "23127PN0CC", "device_brand" to "Xiaomi",
    "language" to "zh", "os_api" to "34", "os_version" to "14", "ac" to "wifi", "host_abi" to "arm64-v8a",
    "dragon_device_type" to "phone", "pv_player" to "74332", "compliance_status" to "0", "need_personal_recommend" to "1",
    "player_so_load" to "1", "is_android_pad_screen" to "0", "iid" to device.passport.installId, "device_id" to device.passport.deviceId,
)
private fun singleQuery(device:ProviderDevice)=linkedMapOf("iid" to device.passport.installId,"device_id" to device.passport.deviceId,"ac" to "wifi","channel" to "xiaomi_8662_64","aid" to "8662","app_name" to "novelread","cdid" to device.passport.cdid,"version_code" to "73932","version_name" to "7.3.9.32","device_platform" to "android","os" to "android","ssmix" to "a","device_type" to "23127PN0CC","device_brand" to "Xiaomi","language" to "zh","os_api" to "34","os_version" to "14","manifest_version_code" to "73932","resolution" to "1200*2670","dpi" to "460","update_version_code" to "73932","host_abi" to "arm64-v8a","dragon_device_type" to "phone","pv_player" to "73932","compliance_status" to "0","need_personal_recommend" to "1","player_so_load" to "1","is_android_pad_screen" to "0","openudid" to device.passport.openUdid)
private fun randomWords():IntArray=NetworkCrypto.random(16).let { bytes->IntArray(4){ByteBuffer.wrap(bytes,it*4,4).order(ByteOrder.LITTLE_ENDIAN).int} }
private fun rows(model:JsonObject):List<JsonObject> = when(val list=model["video_list"]) { is JsonArray -> list.filterIsInstance<JsonObject>();is JsonObject -> list.values.filterIsInstance<JsonObject>();else -> emptyList() }
private fun byteVc2(codec:String)=codec.equals("bytevc2",true)||codec.equals("bvc2",true)
private fun onlyByteVc2(model:JsonObject)=rows(model).let { it.isNotEmpty() && it.all { row->byteVc2(row.text("codec_type").ifEmpty { (row["video_meta"] as? JsonObject)?.text("codec_type").orEmpty() }) } }
private fun fallbackApi(value:JsonElement?):String=when(value) { is JsonArray->fallbackApi(value.firstOrNull());is JsonObject->fallbackApi(value["fallback_api"]);is JsonPrimitive->if(value.isString) { val text=value.content.trim();runCatching { val parsed=RuleJson.parse(text.toByteArray(),RuleLimits.HTTP_BODY);if(parsed is JsonObject || parsed is JsonArray) fallbackApi(parsed) else text }.getOrDefault(text) }else "";else->"" }
internal fun fallbackCodecUrl(raw:String,codec:String):String {
    val base=raw.substringBefore('?');val query=raw.substringAfter('?',"")
    val kept=if(query.isEmpty()) emptyList() else query.split('&').filter { URLDecoder.decode(it.substringBefore('='),"UTF-8") !in setOf("codec_type","force_codec") }
    return "$base?"+(kept+codec).joinToString("&")
}
private fun sameVideo(a:JsonObject,b:JsonObject):Boolean {
    if(a.text("video_id").isNotEmpty() && b.text("video_id").isNotEmpty() && a.text("video_id")!=b.text("video_id")) return false
    val x=a.text("video_duration").toDoubleOrNull()?:0.0;val y=b.text("video_duration").toDoubleOrNull()?:0.0
    return !(x>0 && y>0 && kotlin.math.abs(x-y)>0.5)
}

internal fun modelOptions(model:JsonObject):List<RuleOption> = rows(model).mapNotNull { row ->
    val meta=row["video_meta"] as? JsonObject ?: JsonObject(emptyMap());val encryption=row["encrypt_info"] as? JsonObject ?: JsonObject(emptyMap())
    val codec=row.text("codec_type").ifEmpty { meta.text("codec_type") };if(byteVc2(codec)) return@mapNotNull null
    val backups=(row["backup_url_list"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.content.orEmpty() }
    val urls=(listOf(row.text("main_url"),row.text("backup_url"),row.text("backup_url_1"))+backups).map { modelUrl(it,model) }.filter(::validMediaUrl).distinct().take(3)
    if(urls.isEmpty()) return@mapNotNull null
    val spade=encryption.text("spade_a").ifEmpty { row.text("spade_a") }
    val key=if(spade.isEmpty()) byteArrayOf() else runCatching { decodeProviderContentKey(spade) }.getOrNull() ?: return@mapNotNull null
    if(key.isEmpty() && (row["encrypt"]==JsonPrimitive(true)||meta["encrypt"]==JsonPrimitive(true))) return@mapNotNull null
    fun dimension(primary:String,secondary:String)=listOf(row.text(primary),row.text(secondary),meta.text(primary),meta.text(secondary)).mapNotNull { it.toIntOrNull() }.firstOrNull { it!=0 }?:0
    val width=dimension("vwidth","width");var height=dimension("vheight","height")
    val definition=row.text("quality_desc").ifEmpty { row.text("definition") }.ifEmpty { meta.text("definition") }
    Regex("[0-9]{3,4}").find(definition)?.value?.toIntOrNull()?.let { height=it }
    RuleOption(urls[0],urls.drop(1),key,codec,width,height,if(height>0) "${height}P" else "",model.text("video_duration").toDoubleOrNull()?.toLong()?:0)
}

private fun modelUrl(raw:String,model:JsonObject):String=runCatching {
    val seedText=model.text("key_seed")
    if(seedText.isEmpty()) { if(raw.startsWith("https://")) raw else Base64.getDecoder().decode(raw).toString(Charsets.UTF_8) }
    else {
        require(seedText.length%4==0 && raw.length%4==0)
        val seed=Base64.getDecoder().decode(seedText);val data=Base64.getDecoder().decode(raw)
        require(seed.isNotEmpty()&&data.size>=20&&data[0]==0xa8.toByte()&&data[2]==1.toByte()&&data[3]==0.toByte()&&(data.size-4)%16==0)
        val key=PassportDeviceCrypto.deriveKey(seed)
        var plain=NetworkCrypto.cipher("aes-128-cbc",key.copyOf(16),key.copyOfRange(16,32),data.copyOfRange(4,data.size),true,false)
        val pad=plain.last().toInt() and 255
        if(pad in 1..16 && pad<=plain.size) { require(plain.takeLast(pad).all { (it.toInt() and 255)==pad });plain=plain.copyOf(plain.size-pad) }
        plain.toString(Charsets.UTF_8).trimEnd('\u0000')
    }
}.getOrDefault("")

internal fun decodeProviderContentKey(value:String):ByteArray {
    require(value.length<=1024);val raw=Base64.getDecoder().decode(value);require(raw.size>=3)
    val tagLength=((raw[0].toInt() xor raw[1].toInt() xor raw[2].toInt()) and 255)-48
    val length=raw.size-tagLength-1;require(tagLength>=1&&length>=33&&length<raw.size)
    val seed=raw[raw.size-tagLength-2].toInt() xor raw[raw.size-tagLength-1].toInt()
    val tag=ByteArray(tagLength){(raw[raw.size-tagLength+it].toInt() xor seed).toByte()}.toString(Charsets.UTF_8)
    require(tag!="app_v2"&&tag!="web_v2")
    val previous=intArrayOf(250,85);val decoded=ByteArray(length) { i->val current=raw[i+1].toInt() and 255;val result=((previous[i%2] xor current)-21-Integer.bitCount(i)).toByte();previous[i%2]=current;result }
    val marker=decoded[0].toInt().toChar().digitToIntOrNull(36)?:error("key_marker")
    require(length-marker-1==32)
    return NetworkCrypto.hex(decoded.copyOfRange(1,33).toString(Charsets.UTF_8)).also { require(it.size==16) }
}
