package rocks.aston.hongguotv.core.media

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import rocks.aston.hongguotv.core.model.NetworkReason
import rocks.aston.hongguotv.core.network.transportFailureReason

/** The media client has no account cookie jar, credentials or JSON interceptors. */
internal class MediaTransport(client: OkHttpClient) {
    private val client = client.newBuilder().cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false).followSslRedirects(false).build()
    suspend fun <T> read(
        url: String,
        start: Long? = null,
        end: Long? = null,
        etag: String? = null,
        timeoutMs: Long = RANGE_TIMEOUT_MS,
        consume: (MediaResponse) -> T,
    ): T {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        var target = url.toHttpUrlOrNull() ?: throw IOException("invalid media URL")
        repeat(10) {
            currentCoroutineContext().ensureActive()
            if (target.encodedUsername.isNotEmpty() || target.encodedPassword.isNotEmpty() || target.fragment != null)
                throw IOException("invalid media URL")
            val remaining = (deadline - System.nanoTime()) / 1_000_000
            if (remaining <= 0) throw SocketTimeoutException("media request timeout")
            when (val reply = request(target, start, end, etag, remaining, consume)) {
                is TransportReply.Value -> return reply.value
                is TransportReply.Redirect -> target = target.resolve(reply.location)
                    ?: throw IOException("invalid media redirect")
            }
        }
        throw IOException("media redirect limit exceeded")
    }

    private suspend fun <T> request(
        url: HttpUrl,
        start: Long?,
        end: Long?,
        etag: String?,
        timeoutMs: Long,
        consume: (MediaResponse) -> T,
    ): TransportReply<T> {
        val request = Request.Builder().url(url)
            .header("User-Agent", MEDIA_USER_AGENT)
            .header("Accept-Encoding", "identity")
            .header("Referer", "https://novel.snssdk.com/")
            .header("Origin", "https://novel.snssdk.com")
            .apply {
                if (start != null && end != null) header("Range", "bytes=$start-$end")
                if (!etag.isNullOrEmpty()) header("If-Range", etag)
            }.build()
        val call = client.newCall(request)
        call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
        val settled = CompletableDeferred<Unit>()
        var enqueued = false
        try {
            val result = suspendCancellableCoroutine<TransportReply<T>> { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        try { if (continuation.isActive) continuation.resumeWithException(e) }
                        finally { settled.complete(Unit) }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            response.use {
                                if (!continuation.isActive) return
                                val location = response.header("Location")
                                if (response.code in REDIRECT_STATUSES && location != null) {
                                    continuation.resume(TransportReply.Redirect(location))
                                    return
                                }
                                val body = response.body ?: throw IOException("media response has no body")
                                val result = consume(MediaResponse(response.code, response.header("ETag")?.trim(),
                                    response.header("Content-Range"), body.contentLength(), body.byteStream()))
                                if (continuation.isActive) continuation.resume(TransportReply.Value(result))
                            }
                        } catch (error: Throwable) {
                            if (continuation.isActive) continuation.resumeWithException(error)
                        } finally { settled.complete(Unit) }
                    }
                })
                enqueued = true
            }
            settled.await()
            return result
        } catch (error: Throwable) {
            // Canceling the suspend continuation is faster than the callback's
            // finally/close. Keep ownership until the file writer and body have
            // actually settled, so a same-key retry cannot overlap cleanup.
            call.cancel()
            if (enqueued) withContext(NonCancellable) { settled.await() }
            throw error
        }
    }

    private sealed interface TransportReply<out T> {
        data class Value<T>(val value: T) : TransportReply<T>
        data class Redirect(val location: String) : TransportReply<Nothing>
    }

    companion object {
        const val RANGE_TIMEOUT_MS = 12_000L
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        const val MEDIA_USER_AGENT = "com.phoenix.read/73532 (Linux; U; Android 16; zh_CN; 25053RT47C; Build/BP2A.250605.031.A3; Cronet/TTNetVersion:04657795 2026-01-23 QuicVersion:c67e9834 2025-09-08)"
    }
}

internal data class MediaResponse(
    val status: Int,
    val etag: String?,
    val contentRange: String?,
    val contentLength: Long,
    val body: InputStream,
)

internal enum class MediaStage(val wire: String) { RANGE_INIT("range_init"), RANGE_READ("range_read"), DOWNLOAD("media_download"), DECRYPT("media_decrypt"), STORAGE("cache_write") }
internal enum class MediaProblem { TRANSPORT, HTTP, INVALID, DECRYPT, STORAGE }

/** Messages are fixed safe text: no CDN URL, key, credential or upstream body. */
internal class MediaFailure(
    val stage: MediaStage,
    val problem: MediaProblem,
    val status: Int? = null,
    val timedOut: Boolean = false,
    val tls: Boolean = false,
    cause: Throwable? = null,
    val networkReason: NetworkReason? = if (problem == MediaProblem.TRANSPORT) transportFailureReason(cause) else null,
    val responseBytes: Long? = null,
) : IOException("${stage.wire}: ${problem.name.lowercase()}", cause) {
    val sourceFallbackAllowed: Boolean get() =
        (stage == MediaStage.RANGE_INIT || stage == MediaStage.DOWNLOAD) && when (problem) {
            MediaProblem.TRANSPORT -> !tls
            MediaProblem.HTTP -> status in setOf(403, 404, 410, 408, 425) || status in 500..599
            MediaProblem.INVALID -> stage == MediaStage.DOWNLOAD
            else -> false
        }
}

internal fun mediaTransportFailure(stage: MediaStage, error: Exception): MediaFailure {
    if (error is CancellationException) throw error
    if (error is MediaFailure) return error
    var cause: Throwable? = error
    var timeout = false
    var tls = false
    while (cause != null) {
        timeout = timeout || cause is SocketTimeoutException || cause.message == "timeout"
        tls = tls || cause is SSLException
        cause = cause.cause
    }
    return MediaFailure(stage, MediaProblem.TRANSPORT, timedOut = timeout, tls = tls, cause = error)
}

internal data class PartialBody(val bytes: ByteArray, val error: IOException?)

/** Retains partial bytes so the next request resumes from the received offset. */
internal fun readPartial(input: InputStream, limit: Int): PartialBody {
    require(limit >= 0)
    val output = ByteArrayOutputStream(minOf(limit, 64 * 1024))
    val buffer = ByteArray(minOf(limit.toLong() + 1, 64 * 1024L).toInt())
    try {
        while (output.size() <= limit) {
            val count = input.read(buffer, 0, minOf(buffer.size, limit + 1 - output.size()))
            if (count < 0) break
            if (count == 0) continue
            output.write(buffer, 0, count)
        }
    } catch (error: IOException) {
        return PartialBody(output.toByteArray(), error)
    }
    return PartialBody(output.toByteArray(), null)
}

internal fun readExact(input: InputStream, limit: Int): ByteArray {
    val result = readPartial(input, limit)
    result.error?.let { throw it }
    if (result.bytes.size != limit) throw MediaFormatException("truncated or oversized media response")
    return result.bytes
}
