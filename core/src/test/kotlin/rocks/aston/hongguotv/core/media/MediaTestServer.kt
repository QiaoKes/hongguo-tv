package rocks.aston.hongguotv.core.media

import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import rocks.aston.hongguotv.core.model.AppException
import rocks.aston.hongguotv.core.model.AppFailure
import rocks.aston.hongguotv.core.model.PlaybackResolveSequence
import rocks.aston.hongguotv.core.model.PlaybackResolver
import rocks.aston.hongguotv.core.model.ResolveRequest
import rocks.aston.hongguotv.core.model.ResolvedRendition

/** Buffered fixtures use MockWebServer so Android's unit-test JDK needs no jdk.httpserver module. */
internal class MediaTestServer : AutoCloseable {
    private val server = MockWebServer()
    private val handlerFailure = AtomicReference<Throwable?>()
    val requests = CopyOnWriteArrayList<String>()
    @Volatile var handler: (MediaFixtureExchange) -> Unit = { it.sendResponseHeaders(500, -1) }
    @Volatile var throttleBytes: Long = Long.MAX_VALUE
    @Volatile var throttlePeriodMs: Long = 0
    val url: String get() = "http://127.0.0.1:${server.port}"
    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val exchange = MediaFixtureExchange(request)
                requests += "${exchange.requestURI} ${exchange.requestHeaders.getFirst("Range").orEmpty()}"
                try { handler(exchange) }
                catch (failure: Throwable) {
                    handlerFailure.compareAndSet(null, failure)
                    return MockResponse().setResponseCode(500)
                }
                return exchange.response().apply {
                    if (throttlePeriodMs > 0) throttleBody(throttleBytes, throttlePeriodMs, TimeUnit.MILLISECONDS)
                }
            }
        }
        server.start()
    }
    fun serve(bytes: ByteArray, etag: String = ETAG) {
        handler = { exchange -> respond(exchange, bytes, etag) }
    }
    override fun close() {
        server.shutdown()
        handlerFailure.get()?.let { throw it }
    }

    companion object {
        const val ETAG = "\"stable-media-etag\""
        fun respond(exchange: MediaFixtureExchange, bytes: ByteArray, etag: String = ETAG) {
            val range = ByteRange.parse(exchange.requestHeaders.getFirst("Range"), bytes.size.toLong())
            exchange.responseHeaders.set("ETag", etag)
            if (range.partial) exchange.responseHeaders.set("Content-Range", "bytes ${range.start}-${range.end}/${bytes.size}")
            exchange.sendResponseHeaders(if (range.partial) 206 else 200, range.size)
            exchange.responseBody.write(bytes, range.start.toInt(), range.size.toInt())
        }
        fun rendition(url: String, key: ByteArray? = CencMp4Test.KEY, quality: String = "720P", height: Int = 720,
                      backups: List<String> = emptyList(), codec: String = "h265") =
            ResolvedRendition(url, backups, key, quality, codec, 1280, height, 60_000)
        fun client(): OkHttpClient = OkHttpClient.Builder().followRedirects(false).build()
    }
}

/** A response-builder shim keeps range fixtures explicit, including deliberately truncated bodies. */
internal class MediaFixtureExchange(request: RecordedRequest) {
    val requestURI: URI = URI(request.path ?: "/")
    val requestHeaders = MediaFixtureRequestHeaders(request)
    val responseHeaders = MediaFixtureResponseHeaders()
    val responseBody = ByteArrayOutputStream()
    private var status = 500
    private var declaredLength = 0L

    fun sendResponseHeaders(status: Int, length: Long) {
        this.status = status
        declaredLength = length.coerceAtLeast(0)
    }

    fun response(): MockResponse = MockResponse().setResponseCode(status)
        .setBody(Buffer().write(responseBody.toByteArray()))
        .apply {
            responseHeaders.values.forEach { (name, value) -> setHeader(name, value) }
            setHeader("Content-Length", declaredLength)
            if (responseBody.size().toLong() < declaredLength) setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
        }
}

internal class MediaFixtureRequestHeaders(private val request: RecordedRequest) {
    fun getFirst(name: String): String? = request.getHeader(name)
}

internal class MediaFixtureResponseHeaders {
    val values = linkedMapOf<String, String>()
    fun set(name: String, value: String) { values[name] = value }
}

internal class TestResolver(private val factory: suspend (ResolveRequest, Int) -> List<ResolvedRendition>) : PlaybackResolver {
    val requests = CopyOnWriteArrayList<ResolveRequest>()
    val feedback = CopyOnWriteArrayList<AppFailure>()
    var prepared = 0
    var closedSequences = 0
    override suspend fun openSequence(request: ResolveRequest): PlaybackResolveSequence {
        requests += request
        val number = requests.size
        return object : PlaybackResolveSequence {
            override suspend fun next(previousFailure: AppFailure?): List<ResolvedRendition> {
                if (previousFailure != null) { feedback += previousFailure; throw AppException(previousFailure) }
                return factory(request, number)
            }
            override fun markPrepared() { synchronized(this@TestResolver) { prepared++ } }
            override fun close() { synchronized(this@TestResolver) { closedSequences++ } }
        }
    }
}
