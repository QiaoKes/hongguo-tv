package rocks.aston.hongguotv.core.media

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class MediaTransportTest {
    @Test fun `redirect preserves media headers without accepting cookie state`() = runBlocking {
        MediaTestServer().use { server ->
            server.handler = { exchange ->
                assertEquals("bytes=5-9", exchange.requestHeaders.getFirst("Range"))
                assertEquals(MediaTestServer.ETAG, exchange.requestHeaders.getFirst("If-Range"))
                assertEquals("identity", exchange.requestHeaders.getFirst("Accept-Encoding"))
                assertNull(exchange.requestHeaders.getFirst("Cookie"))
                assertNull(exchange.requestHeaders.getFirst("Authorization"))
                if (exchange.requestURI.path == "/redirect") {
                    exchange.responseHeaders.set("Location", "/media")
                    exchange.responseHeaders.set("Set-Cookie", "account=must-not-forward; Path=/")
                    exchange.sendResponseHeaders(302, -1)
                } else MediaTestServer.respond(exchange, ByteArray(20) { it.toByte() })
            }
            val bytes = MediaTransport(MediaTestServer.client()).read("${server.url}/redirect", 5, 9, MediaTestServer.ETAG) {
                assertEquals(206, it.status)
                readExact(it.body, 5)
            }
            assertArrayEquals(byteArrayOf(5, 6, 7, 8, 9), bytes)
            assertEquals(2, server.requests.size)
        }
    }

    @Test fun `redirect traversal is bounded and rejects embedded credentials`() = runBlocking {
        MediaTestServer().use { server ->
            server.handler = { exchange ->
                exchange.responseHeaders.set("Location", "/loop")
                exchange.sendResponseHeaders(302, -1)
            }
            try { MediaTransport(MediaTestServer.client()).read(server.url) { Unit }; fail("unbounded redirects") }
            catch (_: IOException) { }
            assertEquals(10, server.requests.size)
            server.requests.clear()
            server.handler = { exchange ->
                exchange.responseHeaders.set("Location", server.url.replace("http://", "http://user:pass@") + "/media")
                exchange.sendResponseHeaders(302, -1)
            }
            try { MediaTransport(MediaTestServer.client()).read(server.url) { Unit }; fail("credentials accepted") }
            catch (_: IOException) { }
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun `caller cancellation closes an in-flight response body`() = runBlocking {
        MediaTestServer().use { server ->
            val started = CompletableDeferred<Unit>()
            server.serve(ByteArray(65536))
            server.throttleBytes = 1
            server.throttlePeriodMs = 100
            val read = async {
                MediaTransport(MediaTestServer.client()).read(server.url) {
                    started.complete(Unit)
                    readExact(it.body, 65536)
                }
            }
            started.await()
            withTimeout(1_000) { read.cancelAndJoin() }
            assertTrue(read.isCancelled)
        }
    }

    @Test fun `source URL fallback remains narrower than provider fallback`() {
        for (status in listOf(403, 404, 410, 408, 425, 500, 599))
            assertTrue(MediaFailure(MediaStage.RANGE_INIT, MediaProblem.HTTP, status).sourceFallbackAllowed)
        for (status in listOf(200, 401, 429, 301))
            assertFalse(MediaFailure(MediaStage.RANGE_INIT, MediaProblem.HTTP, status).sourceFallbackAllowed)
        assertFalse(MediaFailure(MediaStage.RANGE_INIT, MediaProblem.TRANSPORT, tls = true).sourceFallbackAllowed)
        assertTrue(MediaFailure(MediaStage.RANGE_INIT, MediaProblem.TRANSPORT, timedOut = true).sourceFallbackAllowed)
        assertFalse(MediaFailure(MediaStage.RANGE_INIT, MediaProblem.INVALID).sourceFallbackAllowed)
        assertTrue(MediaFailure(MediaStage.DOWNLOAD, MediaProblem.INVALID).sourceFallbackAllowed)
        assertFalse(MediaFailure(MediaStage.DECRYPT, MediaProblem.DECRYPT).sourceFallbackAllowed)
        assertFalse(MediaFailure(MediaStage.STORAGE, MediaProblem.STORAGE).sourceFallbackAllowed)
    }

    @Test fun `cancellation retains ownership until response consumer cleanup settles`() = runBlocking {
        MediaTestServer().use { server ->
            server.serve(ByteArray(16))
            val entered = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val consumerFinished = AtomicBoolean(false)
            try {
                val read = async {
                    MediaTransport(MediaTestServer.client()).read(server.url) {
                        entered.complete(Unit)
                        try { release.await(3, TimeUnit.SECONDS); Unit }
                        finally { consumerFinished.set(true) }
                    }
                }
                entered.await()
                read.cancel()
                delay(50)
                assertFalse("canceled operation still owns its callback", read.isCompleted)
                release.countDown()
                withTimeout(1_000) { read.join() }
                assertTrue(consumerFinished.get())
            } finally { release.countDown() }
        }
    }
}
