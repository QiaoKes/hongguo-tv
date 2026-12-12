package rocks.aston.hongguotv.core.network

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Exact signed bytes, no shared CookieJar, no automatic retry of publications. */
class SignedApiClient(
    private val http: OkHttpClient = NetworkClients.apiClient(),
    private val web: OkHttpClient = NetworkClients.webClient(),
    private val signer: PassportSigner = PassportSigner(),
    private val clock: () -> Long = System::currentTimeMillis,
    val apiBase: String = "https://api5-normal-lq.fqnovel.com",
    val websiteBase: String = "https://hongguoduanju.com",
    val deviceBase: String = "https://log.snssdk.com",
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Immutable per-request host selection; fixture callers retain their injected origin. */
    fun withApiBase(base: String): SignedApiClient = SignedApiClient(http, web, signer, clock, base, websiteBase, deviceBase)

    suspend fun request(
        session: PassportSession,
        path: String,
        method: String,
        query: Map<String, String> = emptyMap(),
        body: ByteArray = byteArrayOf(),
        contentType: String? = null,
        version: String = "7.3.5.32",
        international: Boolean = false,
        headers: Map<String, String> = emptyMap(),
    ): WireResponse = withContext(Dispatchers.Default) {
        val values = passportQuery(session).toMutableMap().also { q -> query.forEach { (k, v) -> q[k] = listOf(v) } }
        val signed = signer.sign(values, body, clock(), session.deviceId, version, international)
        val url = endpoint(apiBase, path).newBuilder().encodedQuery(signed.query).build()
        val request = Request.Builder().url(url)
        signed.headers.forEach { (k, v) -> request.header(k, v) }
        defaultHeaders(path, session).forEach { (k, v) -> request.header(k, v) }
        val effectiveContentType = headers.entries.lastOrNull { it.key.equals("Content-Type", true) }?.value ?: contentType
        if (effectiveContentType != null) request.header("Content-Type", effectiveContentType)
        headers.forEach { (k, v) -> request.header(k, v) }
        if (session.token.isNotEmpty()) request.header("X-Tt-Token", session.token)
        val cookies = session.cookies.toMutableMap()
        if (session.registered) cookies["install_id"] = session.installId
        if (cookies.isNotEmpty()) request.header("Cookie", cookieHeader(cookies))
        // OkHttp's bridge derives Content-Type from RequestBody, so its type must
        // match the endpoint override as well as the visible request header.
        val requestBody = if (method == "GET" || method == "HEAD") null else body.toRequestBody(effectiveContentType?.toMediaTypeOrNull())
        request.method(method, requestBody)
        val cap = if (path in largeListPaths) 16 * 1024 * 1024 else 4 * 1024 * 1024
        val response = execute(http, request.build(), cap)
        requireHttpSuccess(response)
        val payload = parseObject(response.bytes, response.status)
        WireResponse(payload, SessionUpdate(response.cookies, response.headers["X-Tt-Token"]?.takeIf(String::isNotEmpty)))
    }

    suspend fun registration(query: Map<String, List<String>>, body: ByteArray, stampMs: Long): RawResponse {
        val raw = WireEncoding.query(query)
        val ts = (stampMs / 1000).toInt()
        val random = NetworkCrypto.random(2)
        val nonce = (random[0].toInt() and 255) or ((random[1].toInt() and 255) shl 8)
        val request = Request.Builder().url(endpoint(deviceBase, "/service/2/device_register/").newBuilder().encodedQuery(raw).build())
            .post(body.toRequestBody("application/octet-stream;tt-data=a".toMediaTypeOrNull()))
        mapOf(
            "User-Agent" to DEFAULT_USER_AGENT, "Accept" to "application/json; charset=utf-8,application/x-protobuf",
            "Content-Encoding" to "gzip", "X-Tt-Request-Tag" to "t=0;n=1", "Log-Encode-Type" to "gzip", "Lc" to "102", "Sdk-Version" to "2",
            "Passport-Sdk-Version" to "60755", "Passport-Sdk-Settings" to "device_transfer_s_0,device_transfer_ab_1", "X-SS-DP" to "8662", "X-Vc-Bdturing-Sdk-Version" to "4.0.3.cn",
            "X-Tt-Store-Region" to "cn", "X-Tt-Store-Region-Src" to "did", "X-Khronos" to Integer.toUnsignedString(ts),
            "X-Argus" to java.util.Base64.getEncoder().encodeToString(PassportPrimitives.le(ts)), "X-SS-Req-Ticket" to query["_rticket"]!!.first(),
            "X-SS-STUB" to NetworkCrypto.hex(NetworkCrypto.hash("md5", body)), "X-Gorgon" to PassportPrimitives.gorgon(raw, body, ts, nonce),
        ).forEach { (k, v) -> request.header(k, v) }
        return execute(http, request.build(), 4 * 1024 * 1024).also(::requireHttpSuccess)
    }

    suspend fun webRequest(method: String, path: String, query: Map<String, String> = emptyMap(), form: Map<String, String> = emptyMap(), cookies: Map<String, String> = emptyMap(), followRedirects: Boolean = false, headers: Map<String, String> = emptyMap()): WebResponse {
        var url = endpoint(websiteBase, path).newBuilder().also { b -> query.forEach { (k, v) -> b.addQueryParameter(k, v) } }.build()
        val merged = cookies.toMutableMap()
        val changes = mutableMapOf<String, String?>()
        var nextMethod = method
        repeat(if (followRedirects) 6 else 1) {
            val search = path == "/api/search/result"
            val builder = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Android TV; HongguoTV)").header("Referer", "$websiteBase/")
            headers.forEach { (k, v) ->
                if (k.equals("X-Tt-Token", true) || k.equals("Authorization", true) || k.equals("Cookie", true)) throw NetworkException(NetworkFailure.INPUT, "WEB_HEADER_INVALID")
                builder.header(k, v)
            }
            if (search) builder.header("Connection", "close")
            if (merged.isNotEmpty()) builder.header("Cookie", cookieHeader(merged))
            val body = if (nextMethod == "GET" || nextMethod == "HEAD") null else WireEncoding.form(form).toRequestBody("application/x-www-form-urlencoded; charset=UTF-8".toMediaTypeOrNull())
            val webPolicy = if (search) web.newBuilder().callTimeout(5, TimeUnit.SECONDS).build() else web
            val response = execute(webPolicy, builder.method(nextMethod, body).build(), (if (search) 4 else 12) * 1024 * 1024)
            changes.putAll(response.cookies)
            response.cookies.forEach { (k, v) -> if (v == null) merged.remove(k) else merged[k] = v }
            val location = response.headers["Location"]
            if (followRedirects && response.status in setOf(301, 302, 303, 307, 308) && !location.isNullOrEmpty()) {
                val resolved = url.resolve(location) ?: throw NetworkException(NetworkFailure.SCHEMA, "REDIRECT_INVALID")
                if (resolved.host != websiteBase.toHttpUrl().host || resolved.scheme != url.scheme) throw NetworkException(NetworkFailure.AUTH, "REDIRECT_ORIGIN_CHANGED")
                url = resolved
                if (response.status in setOf(301, 302, 303)) nextMethod = "GET"
            } else return WebResponse(response.status, response.bytes.toString(Charsets.UTF_8), changes, location, retryAfter(response.headers))
        }
        throw NetworkException(NetworkFailure.HTTP, "REDIRECT_LIMIT")
    }

    /** Public JSON resources (radar). Account headers/cookies and API signatures never enter this path. */
    suspend fun publicJson(url: String, maxBytes: Int = 5 * 1024 * 1024, timeoutMs: Long = 6000): JsonObject {
        val parsed = try { url.toHttpUrl() } catch (_: IllegalArgumentException) { throw NetworkException(NetworkFailure.INPUT, "PUBLIC_URL_INVALID") }
        if (parsed.scheme != "https" || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) throw NetworkException(NetworkFailure.INPUT, "PUBLIC_URL_INVALID")
        require(maxBytes in 1..16 * 1024 * 1024 && timeoutMs in 1..25000)
        val client = web.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        val response = execute(client, Request.Builder().url(parsed).header("Accept", "application/json").build(), maxBytes)
        requireHttpSuccess(response)
        return parseObject(response.bytes, response.status)
    }

    /** QR login owns a separate, explicit website cookie session and follows each hop itself. */
    suspend fun qrWebRequest(url: String, cookies: Map<String, String> = emptyMap(), headers: Map<String, String> = emptyMap()): WebResponse = qrRequest(url, cookies, headers, null)

    internal suspend fun qrSessionRequest(url: String, jar: CookieJar): WebResponse = qrRequest(url, emptyMap(), emptyMap(), jar)

    private suspend fun qrRequest(url: String, cookies: Map<String, String>, headers: Map<String, String>, jar: CookieJar?): WebResponse {
        val parsed = try { url.toHttpUrl() } catch (_: IllegalArgumentException) { throw NetworkException(NetworkFailure.INPUT, "QR_URL_INVALID") }
        val base = websiteBase.toHttpUrl()
        val production = parsed.scheme == "https" && parsed.port == 443 && (parsed.host == "hongguoduanju.com" || parsed.host.endsWith(".hongguoduanju.com"))
        val injectedOrigin = base.host != "hongguoduanju.com" && parsed.scheme == base.scheme && parsed.host == base.host && parsed.port == base.port
        if ((!production && !injectedOrigin) || parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || parsed.fragment != null) throw NetworkException(NetworkFailure.INPUT, "QR_URL_INVALID")
        val request = Request.Builder().url(parsed).header("User-Agent", QR_USER_AGENT).header("Accept", "application/json, text/javascript").header("Referer", "$websiteBase/").header("Origin", websiteBase)
        headers.forEach { (k, v) -> if (k.equals("X-Tt-Token", true) || k.equals("Authorization", true) || k.equals("Cookie", true)) throw NetworkException(NetworkFailure.INPUT, "QR_HEADER_INVALID") else request.header(k, v) }
        if (cookies.isNotEmpty()) request.header("Cookie", cookieHeader(cookies))
        val dedicated = web.newBuilder().callTimeout(12, TimeUnit.SECONDS)
        if (jar != null) dedicated.cookieJar(jar)
        val response = execute(dedicated.build(), request.get().build(), 2 * 1024 * 1024)
        return WebResponse(response.status, response.bytes.toString(Charsets.UTF_8), response.cookies, response.headers["Location"], retryAfter(response.headers))
    }

    internal fun parseObject(bytes: ByteArray, status: Int? = null): JsonObject {
        fun invalid(code: String) = NetworkException(NetworkFailure.SCHEMA, code, status, responseBytes = bytes.size.toLong())
        if (bytes.isEmpty()) throw invalid("EMPTY_RESPONSE")
        return try { json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as? JsonObject ?: throw invalid("JSON_OBJECT_REQUIRED") }
        catch (e: NetworkException) { throw e }
        catch (_: IllegalArgumentException) { throw invalid("JSON_INVALID") }
    }

    private suspend fun execute(client: OkHttpClient, request: Request, maxBytes: Int): RawResponse = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(classify(e)) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use { r ->
                        val out = ByteArrayOutputStream()
                        r.body?.byteStream()?.use { input ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                val count = input.read(buffer, 0, minOf(buffer.size, maxBytes - out.size() + 1))
                                if (count < 0) break
                                if (out.size() + count > maxBytes) throw NetworkException(NetworkFailure.SCHEMA, "RESPONSE_TOO_LARGE", r.code)
                                out.write(buffer, 0, count)
                            }
                        }
                        RawResponse(r.code, r.headers, out.toByteArray(), cookieChanges(r.request.url, r.headers, clock()))
                    }
                    if (continuation.isActive) continuation.resume(result)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(if (e is NetworkException) e else if (e is IOException) classify(e) else NetworkException(NetworkFailure.SCHEMA, "RESPONSE_READ_FAILED"))
                }
            }
        })
    }

    private fun requireHttpSuccess(response: RawResponse) {
        if (response.status != 200) throw NetworkException(if (response.status == 429) NetworkFailure.RATE_LIMIT else NetworkFailure.HTTP, "HTTP_${response.status}", response.status, retryAfter(response.headers), responseBytes = response.bytes.size.toLong())
    }

    private fun retryAfter(headers: Headers): Int? {
        val value = headers["Retry-After"] ?: return null
        val seconds = value.toIntOrNull() ?: runCatching { ((ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - clock()) / 1000 + 1).toInt() }.getOrNull()
        return seconds?.takeIf { it in 1..3600 }
    }

    private fun endpoint(base: String, path: String): HttpUrl {
        if (!path.startsWith("/") || path.startsWith("//") || path.contains('?') || path.contains('#') || path.contains('\\')) throw NetworkException(NetworkFailure.INPUT, "ENDPOINT_INVALID")
        return try { (base.trimEnd('/') + path).toHttpUrl() } catch (_: IllegalArgumentException) { throw NetworkException(NetworkFailure.INPUT, "ENDPOINT_INVALID") }
    }

    private fun classify(error: IOException): NetworkException = when (error) {
        is SSLException -> NetworkException(NetworkFailure.TLS, "TLS_FAILED", networkReason = transportFailureReason(error))
        is SocketTimeoutException, is InterruptedIOException -> NetworkException(NetworkFailure.TIMEOUT, "NETWORK_TIMEOUT", networkReason = transportFailureReason(error))
        else -> NetworkException(NetworkFailure.CONNECTION, "CONNECTION_FAILED", networkReason = transportFailureReason(error))
    }

    class RawResponse(val status: Int, val headers: Headers, val bytes: ByteArray, val cookies: Map<String, String?>) {
        override fun toString(): String = "RawResponse(status=$status, redacted=true)"
    }

    companion object {
        const val DEFAULT_USER_AGENT = "com.phoenix.read/73532 (Linux; U; Android 16; zh_CN; 25053RT47C; Build/BP2A.250605.031.A3; Cronet/TTNetVersion:04657795 2026-01-23 QuicVersion:c67e9834 2025-09-08)"
        const val PRELOAD_USER_AGENT = "com.phoenix.read/73932 (Linux; U; Android 12; zh_CN_#Hans; PGT-AN10; Build/V417IR;tt-ok/3.12.13.20)"
        const val WEB_USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val QR_USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
        private val largeListPaths = setOf("/reading/bookapi/bookmall/tab/v", "/reading/bookapi/bookmall/cell/change/v", "/reading/bookapi/bookmall/cell/change/v1/")

        fun passportQuery(session: PassportSession): Map<String, List<String>> = linkedMapOf(
            "ac" to "wifi", "aid" to "8662", "app_name" to "novelread", "channel" to "update_64", "device_brand" to "Redmi", "device_id" to session.deviceId, "device_platform" to "android", "device_type" to "25053RT47C", "dpi" to "520", "iid" to session.installId, "language" to "zh", "manifest_version_code" to "73532", "os" to "android", "os_api" to "36", "os_version" to "16", "resolution" to "1280*2772", "ssmix" to "a", "update_version_code" to "73532", "version_code" to "73532", "version_name" to "7.3.5.32",
        ).also { map -> session.device?.let { map["cdid"] = it.cdid; map["openudid"] = it.openUdid } }.mapValues { listOf(it.value) }

        private fun defaultHeaders(path: String, session: PassportSession): Map<String, String> = linkedMapOf(
            "User-Agent" to DEFAULT_USER_AGENT, "Accept" to "application/json", "X-XS-From-Web" to "0", "Sdk-Version" to "2", "Passport-Sdk-Version" to "6031190", "X-SS-DP" to "8662", "X-Tt-Store-Region" to (session.cookies["store-region"]?.takeIf(String::isNotEmpty) ?: "cn"), "X-Tt-Store-Region-Src" to "did",
        ).also {
            if (path == "/novel/player/multi_video_detail/preload/v1") it["User-Agent"] = PRELOAD_USER_AGENT
            if (path.startsWith("/passport/")) { it["Passport-Sdk-Version"] = "5051452"; it["X-Vc-Bdturing-Sdk-Version"] = "4.0.3.cn"; it["Lc"] = "101" }
            if (path.startsWith("/novel/commentapi/reply/list/")) { it["comment-source"] = "504"; it["server-channel"] = "18" }
        }

        private fun cookieHeader(cookies: Map<String, String>): String = cookies.toSortedMap().entries.joinToString("; ") { (k, v) ->
            if (k.isEmpty() || k.any { it <= ' ' || it >= '\u007f' || it in "()<>@,;:\\\"/[]?={}" } || v.any { it <= '\u001f' || it == '\u007f' || it == ';' || it == '\r' || it == '\n' }) throw NetworkException(NetworkFailure.INPUT, "COOKIE_INVALID")
            "$k=$v"
        }

        private fun cookieChanges(url: HttpUrl, headers: Headers, now: Long): Map<String, String?> = buildMap {
            for (cookie in Cookie.parseAll(url, headers)) put(cookie.name, if (cookie.expiresAt <= now) null else cookie.value)
        }
    }
}
