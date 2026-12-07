package rocks.aston.hongguotv.core.network

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** One login attempt owns this jar; no account or other attempt can read or mutate it. */
class QrWebSession internal constructor(private val client: SignedApiClient) : AutoCloseable {
    private val jar = ScopedJar()
    suspend fun request(url: String): WebResponse = client.qrSessionRequest(url, jar)
    fun rootCookies(): Map<String, String> = jar.loadForRequest((client.websiteBase.trimEnd('/') + "/").toHttpUrl()).associate { it.name to it.value }
    override fun close() = jar.clear()
    override fun toString(): String = "QrWebSession(redacted=true)"

    private class ScopedJar : CookieJar {
        private val values = mutableListOf<Cookie>()
        private var closed = false
        @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> {
            if (closed) return emptyList()
            values.removeAll { it.expiresAt <= System.currentTimeMillis() }
            return values.filter { it.matches(url) }.sortedByDescending { it.path.length }
        }
        @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (closed) return
            for (cookie in cookies) {
                values.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                if (cookie.expiresAt > System.currentTimeMillis()) values += cookie
            }
        }
        @Synchronized fun clear() { closed = true; values.clear() }
    }
}
