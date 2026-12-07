// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.*
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/** Dedicated anonymous client: intentionally constructed without the account network stack. */
class AnonymousRuleTransport : RuleHttpTransport {
    private val client = OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES).followRedirects(false).followSslRedirects(false).build()
    override fun execute(request: RuleHttpRequest): RuleHttpResponse {
        require(validRuleHttpUrl(request.url) && request.method in setOf("GET", "POST") && request.body.size <= RuleLimits.REQUEST)
        val builder = Request.Builder().url(request.url)
        request.headers.forEach { (key, value) -> require(key.lowercase() !in setOf("authorization", "set-cookie")); if (!key.equals("Host", true)) builder.header(key, value) }
        builder.method(request.method, if (request.method == "POST") request.body.toRequestBody(null) else null)
        val call = client.newCall(builder.build()); call.timeout().timeout(request.timeoutMs.coerceIn(1, 35_000), TimeUnit.MILLISECONDS)
        val cancellation = CoroutineScope(Dispatchers.Default).launch {
            while (isActive) { if (request.isCancelled()) { call.cancel(); break }; delay(20) }
        }
        try {
            return call.execute().use { response ->
                val body = response.body ?: error("empty_response")
                val bytes = boundedRuleRead(body.byteStream(), RuleLimits.HTTP_BODY)
                val cookies = if (request.url.substringBefore('?').endsWith("/service/2/device_register/")) Cookie.parseAll(response.request.url, response.headers).filter { it.name in ruleCookieNames && it.expiresAt > System.currentTimeMillis() && it.value.toByteArray().size <= 1024 }.associate { it.name to it.value } else emptyMap()
                RuleHttpResponse(response.code, bytes, cookies, response.header("Retry-After") != null, response.header("Location").orEmpty())
            }
        } finally { cancellation.cancel() }
    }
}

internal fun boundedRuleRead(input: java.io.InputStream, limit: Int): ByteArray {
    val out = ByteArrayOutputStream(minOf(limit, 8192)); val buffer = ByteArray(8192)
    while (true) { val size = input.read(buffer, 0, minOf(buffer.size, limit - out.size() + 1)); if (size == -1) break; require(out.size() + size <= limit); out.write(buffer, 0, size) }
    return out.toByteArray()
}

internal fun interface RuleDownloadTransport { suspend fun get(url: String, limit: Int): ByteArray }

internal class AnonymousRuleDownloads : RuleDownloadTransport {
    private val client = OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES).followRedirects(false).followSslRedirects(false).build()
    override suspend fun get(url: String, limit: Int): ByteArray = withContext(Dispatchers.IO) {
        val call = client.newCall(Request.Builder().url(url).header("Accept", "application/octet-stream").header("Cache-Control", "no-cache").build())
        call.timeout().timeout(4, TimeUnit.SECONDS)
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) { if (continuation.isActive) continuation.resumeWith(Result.failure(RuleFault(RuleFaultKind.UPSTREAM, "UPDATE_ROUTE_FAILED", "rule_update"))) }
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    val result = runCatching { response.use { require(it.code == 200); val body = it.body ?: error("empty_update"); require(body.contentLength() <= limit); boundedRuleRead(body.byteStream(), limit) } }
                    if (continuation.isActive) continuation.resumeWith(result)
                }
            })
        }
    }
}
