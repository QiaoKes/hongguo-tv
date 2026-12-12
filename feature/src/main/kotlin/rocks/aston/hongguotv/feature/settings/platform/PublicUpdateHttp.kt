package rocks.aston.hongguotv.feature.settings.platform

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** A dedicated client never shares account cookies, tokens, headers or cache with public updates. */
internal class PublicUpdateHttp(private val versionName: String) {
    private val client = OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES).followRedirects(false).followSslRedirects(false).connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).build()
    private val active = AtomicReference<okhttp3.Call?>(null)
    fun cancel() { active.getAndSet(null)?.cancel() }
    suspend fun open(source: String): Response {
        var target = source
        repeat(6) {
            currentCoroutineContext().ensureActive()
            val uri = URI(target)
            if (uri.scheme != "https" || uri.rawUserInfo != null || uri.port !in listOf(-1, 443)) throw IOException("更新连接必须使用 HTTPS")
            val call = client.newCall(Request.Builder().url(target).header("Accept", "application/json, application/vnd.android.package-archive").header("Accept-Encoding", "identity").header("Cache-Control", "no-cache").header("User-Agent", "HongguoTV/$versionName").build())
            active.set(call)
            // Retain the call while its response body streams so Cancel interrupts a blocked read.
            val response = try { call.execute() } catch (error: Exception) { active.compareAndSet(call, null); throw error }
            if (response.code in 300..399) {
                val location = response.header("Location")
                response.close()
                target = location?.let { uri.resolve(it).toString() } ?: throw IOException("下载重定向缺少地址")
            } else if (response.code == 200) return response
            else { response.close(); throw IOException("更新服务连接失败") }
        }
        throw IOException("更新连接重定向次数过多")
    }
    suspend fun read(source: String, maximum: Int): ByteArray = open(source).use { response ->
        val body = response.body ?: throw IOException("更新服务响应为空")
        body.byteStream().use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count == -1) break
                if (out.size() + count > maximum) throw IOException("更新服务响应过大")
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
    }
}
