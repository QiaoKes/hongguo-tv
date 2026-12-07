package rocks.aston.hongguotv.core.network

import java.util.concurrent.TimeUnit
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Protocol

/** Separate policies prevent website/registration/media requests inheriting account state. */
object NetworkClients {
    fun apiClient(): OkHttpClient = base().callTimeout(25, TimeUnit.SECONDS).build()
    fun webClient(): OkHttpClient = base().callTimeout(80, TimeUnit.SECONDS).protocols(listOf(Protocol.HTTP_1_1)).build()
    fun mediaClient(): OkHttpClient = base().readTimeout(25, TimeUnit.SECONDS).build()
    private fun base() = OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES).followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).connectTimeout(15, TimeUnit.SECONDS)
}
