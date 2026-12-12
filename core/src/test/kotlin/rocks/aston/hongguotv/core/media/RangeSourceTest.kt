package rocks.aston.hongguotv.core.media

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class RangeSourceTest {
    @Test fun warmStartServesRepeatedFirstBlockWithoutUpstream() = runBlocking {
        val clear = CencMp4Test.fixture("avc-co64-iv16", true)
        val source = MediaTestServer().use { server ->
            server.serve(CencMp4Test.fixture("avc-co64-iv16"))
            RangeSource.open(MediaTransport(MediaTestServer.client()), MediaTestServer.rendition(server.url), warmStart = true) { emptyList() }
        }
        assertArrayEquals(clear, source.read(0, clear.lastIndex.toLong()))
        assertArrayEquals(clear.copyOfRange(5, 32), source.read(5,31))
    }
    @Test fun `range source matches Go decrypted bytes and rejects changed validator`() = runBlocking {
        MediaTestServer().use { server ->
            val encrypted = CencMp4Test.fixture("avc-co64-iv16")
            val clear = CencMp4Test.fixture("avc-co64-iv16", true)
            server.serve(encrypted)
            val source = RangeSource.open(MediaTransport(MediaTestServer.client()), MediaTestServer.rendition(server.url)) { emptyList() }
            assertArrayEquals(clear, source.read(0, encrypted.lastIndex.toLong()))
            server.serve(encrypted, "\"changed-etag\"")
            try { source.read(0, 10); fail("changed ETag accepted") }
            catch (error: MediaFailure) { assertEquals(MediaProblem.INVALID, error.problem) }
        }
    }

    @Test fun `weak ignored inconsistent and oversized ranges are rejected`() = runBlocking {
        val bytes = CencMp4Test.fixture("hevc-stco-iv8")
        for (case in listOf("ignored", "weak", "bad-length", "oversized")) {
            MediaTestServer().use { server ->
                server.handler = { response ->
                    response.responseHeaders.set("ETag", if (case == "weak") "W/\"weak\"" else MediaTestServer.ETAG)
                    response.responseHeaders.set("Content-Range", when (case) {
                        "bad-length" -> "bytes 0-${bytes.lastIndex}/${CencMp4.MAX_FILE + 1}"
                        "oversized" -> "bytes 0-3/${bytes.size}"
                        else -> "bytes 0-${bytes.lastIndex}/${bytes.size}"
                    })
                    response.sendResponseHeaders(if (case == "ignored") 200 else 206, bytes.size.toLong())
                    response.responseBody.write(bytes)
                }
                try { RangeSource.open(MediaTransport(MediaTestServer.client()), MediaTestServer.rendition(server.url)) { emptyList() }; fail(case) }
                catch (_: MediaFailure) { }
            }
        }
    }

    @Test fun `broken response retains bytes and resumes at received offset`() = runBlocking {
        MediaTestServer().use { server ->
            val bytes = CencMp4Test.fixture("hevc-stco-iv8")
            val clear = CencMp4Test.fixture("hevc-stco-iv8", true)
            val broken = AtomicBoolean(false)
            server.handler = { response ->
                val range = ByteRange.parse(response.requestHeaders.getFirst("Range"), bytes.size.toLong())
                if (range.start == 100L && !broken.getAndSet(true)) {
                    response.responseHeaders.set("ETag", MediaTestServer.ETAG)
                    response.responseHeaders.set("Content-Range", "bytes 100-200/${bytes.size}")
                    response.sendResponseHeaders(206, 101)
                    response.responseBody.write(bytes, 100, 7)
                    response.responseBody.flush()
                } else MediaTestServer.respond(response, bytes)
            }
            val source = RangeSource.open(MediaTransport(MediaTestServer.client()), MediaTestServer.rendition(server.url)) { emptyList() }
            assertArrayEquals(clear.copyOfRange(100, 201), source.read(100, 200))
            assertTrue(server.requests.any { it.endsWith("bytes=107-200") })
            assertEquals(1, server.requests.count { it.endsWith("bytes=100-200") })
        }
    }

    @Test fun `backup rejects changed bytes and retains partially received bytes`() = runBlocking {
        MediaTestServer().use { server ->
            val bytes = CencMp4Test.fixture("hevc-stco-iv8")
            val broken = AtomicBoolean(false)
            server.handler = { response ->
                val range = ByteRange.parse(response.requestHeaders.getFirst("Range"), bytes.size.toLong())
                when {
                    response.requestURI.path == "/wrong" -> MediaTestServer.respond(response, bytes, "\"other-stream\"")
                    response.requestURI.path == "/good" -> MediaTestServer.respond(response, bytes)
                    range.start == 100L && !broken.getAndSet(true) -> {
                        response.responseHeaders.set("ETag", MediaTestServer.ETAG)
                        response.responseHeaders.set("Content-Range", "bytes 100-200/${bytes.size}")
                        response.sendResponseHeaders(206, 101)
                        response.responseBody.write(bytes, 100, 7)
                        response.responseBody.flush()
                    }
                    else -> MediaTestServer.respond(response, bytes)
                }
            }
            val option = MediaTestServer.rendition(server.url, backups = listOf("${server.url}/wrong", "${server.url}/good"))
            val source = RangeSource.open(MediaTransport(MediaTestServer.client()), option) { emptyList() }
            assertArrayEquals(CencMp4Test.fixture("hevc-stco-iv8", true).copyOfRange(100, 201), source.read(100, 200))
            assertTrue(server.requests.contains("/wrong bytes=0-0"))
            assertTrue(server.requests.contains("/good bytes=0-0"))
            assertTrue(server.requests.contains("/good bytes=107-200"))
            assertFalse(server.requests.contains("/wrong bytes=107-200"))
        }
    }

    @Test fun `concurrent range readers consume a backup probe once`() = runBlocking {
        MediaTestServer().use { server ->
            val bytes = CencMp4Test.fixture("hevc-stco-iv8")
            server.handler = { response ->
                val range = response.requestHeaders.getFirst("Range")
                if (response.requestURI.path == "/" && range != "bytes=0-65535") response.sendResponseHeaders(403, -1)
                else MediaTestServer.respond(response, bytes)
            }
            val source = RangeSource.open(MediaTransport(MediaTestServer.client()),
                MediaTestServer.rendition(server.url, backups = listOf("${server.url}/good"))) { emptyList() }
            val first = async { source.read(100, 200) }
            val second = async { source.read(200, 300) }
            withTimeout(5_000) { first.await(); second.await() }
            assertEquals(1, server.requests.count { it == "/good bytes=0-0" })
        }
    }

    @Test fun `transient upstream response retries without accepting identity changes`() = runBlocking {
        MediaTestServer().use { server ->
            val bytes = CencMp4Test.fixture("hevc-stco-iv8")
            val fail = AtomicBoolean(true)
            server.handler = { response ->
                if (response.requestHeaders.getFirst("Range") == "bytes=100-200" && fail.getAndSet(false)) response.sendResponseHeaders(502, -1)
                else MediaTestServer.respond(response, bytes)
            }
            val source = RangeSource.open(MediaTransport(MediaTestServer.client()), MediaTestServer.rendition(server.url)) { emptyList() }
            assertEquals(101, source.read(100, 200).size)
            assertEquals(2, server.requests.count { it.endsWith("bytes=100-200") })
        }
    }
}
