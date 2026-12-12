package rocks.aston.hongguotv.core.media

import java.nio.file.Files
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class NativeMediaRepositoryTest {
    private val request = MediaRequest(RequestContext("", 0), "123456789", "987654321")

    @Test fun `diagnostic read follows actual current media endpoint instead of global errors`() = runBlocking {
        MediaTestServer().use { server ->
            server.serve(CencMp4Test.fixture("hevc-stco-iv8", true))
            val resolver = TestResolver { _, _ -> listOf(MediaTestServer.rendition(server.url, key = null)) }
            withRepository(resolver) { repository ->
                val lease = repository.prefetch(request)
                assertNull(repository.diagnostics(lease.media.id)?.localHttpStatus)
                get(lease.media.uri)
                val current = repository.diagnostics(lease.media.id)!!
                assertEquals(200, current.localHttpStatus)
                assertNotNull(current.localHttpStatusAtMs)
                assertEquals(lease.media.diagnostics.preparationMs, current.preparationMs)
                assertNull(repository.diagnostics("not-the-current-media"))
                lease.close()
            }
        }
    }

    @Test fun `Range then full failure retains preceding facts without replacing current cause`() = runBlocking {
        MediaTestServer().use { server ->
            val bytes = CencMp4Test.fixture("hevc-stco-iv8")
            server.handler = { response -> MediaTestServer.respond(response, bytes, "W/\"weak\"") }
            val resolver = TestResolver { _, number ->
                if (number > 1) throw AppException(AppFailure(FailureKind.HTTP, "safe", "VIDEO_MODEL_HTTP", "video_model", 503, responseBytes = 7))
                listOf(MediaTestServer.rendition(server.url))
            }
            withRepository(resolver) { repository ->
                try { repository.prepare(request); fail("failed fallback accepted") }
                catch (error: AppException) {
                    assertEquals("VIDEO_MODEL_HTTP", error.failure.code)
                    assertEquals(503, error.failure.httpStatus)
                    assertEquals(7L, error.failure.responseBytes)
                    assertEquals("range_init", error.failure.precedingRangeFailure?.stage)
                    assertEquals("RANGE_INIT_INVALID", error.failure.precedingRangeFailure?.code)
                }
            }
        }
    }

    @Test fun `canceling one waiter preserves shared preparation and the other lease`() = runBlocking {
        MediaTestServer().use { server ->
            server.serve(CencMp4Test.fixture("hevc-stco-iv8", true))
            val started = CompletableDeferred<Unit>()
            val proceed = CompletableDeferred<Unit>()
            val canceled = AtomicBoolean(false)
            val resolver = TestResolver { _, _ ->
                started.complete(Unit)
                try { proceed.await() } catch (error: CancellationException) { canceled.set(true); throw error }
                listOf(MediaTestServer.rendition(server.url, key = null))
            }
            withRepository(resolver) { repository ->
                val first = async { repository.prefetch(request) }
                started.await()
                val second = async { repository.prefetch(request) }
                delay(50)
                first.cancelAndJoin()
                assertFalse(canceled.get())
                proceed.complete(Unit)
                val lease = withTimeout(5_000) { second.await() }
                assertEquals(1, resolver.requests.size)
                assertEquals(1, repository.cacheState.value.activeLeases)
                assertArrayEquals(CencMp4Test.fixture("hevc-stco-iv8", true), get(lease.media.uri))
                lease.close(); lease.close()
                assertEquals(0, repository.cacheState.value.activeLeases)
            }
        }
    }

    @Test fun `last waiter cancellation waits for producer cleanup before same key retry`() = runBlocking {
        MediaTestServer().use { server ->
            server.serve(CencMp4Test.fixture("hevc-stco-iv8", true))
            val started = CompletableDeferred<Unit>()
            val cleaning = CompletableDeferred<Unit>()
            val cleaned = CompletableDeferred<Unit>()
            val resolver = TestResolver { _, number ->
                if (number == 1) {
                    started.complete(Unit)
                    try { awaitCancellation() }
                    finally { withContext(NonCancellable) { cleaning.complete(Unit); cleaned.await() } }
                }
                listOf(MediaTestServer.rendition(server.url, key = null))
            }
            withRepository(resolver) { repository ->
                try {
                    val first = async { repository.prefetch(request) }
                    started.await()
                    first.cancelAndJoin()
                    cleaning.await()
                    val retry = async { repository.prefetch(request) }
                    delay(100)
                    assertEquals("retry must not overlap final cleanup", 1, resolver.requests.size)
                    cleaned.complete(Unit)
                    val lease = withTimeout(5_000) { retry.await() }
                    assertEquals(2, resolver.requests.size)
                    lease.close()
                } finally { cleaned.complete(Unit) }
            }
        }
    }

    @Test fun `foreground reuses only completed full preparations`() = runBlocking {
        MediaTestServer().use { server ->
            server.serve(CencMp4Test.fixture("hevc-stco-iv8"))
            val resolver = TestResolver { _, _ -> listOf(MediaTestServer.rendition(server.url)) }
            withRepository(resolver) { repository ->
                val full = repository.prefetch(request)
                val fullId = full.media.id
                full.close()
                val foreground = repository.prepare(request)
                assertEquals(fullId, foreground.media.id)
                assertTrue(foreground.media.diagnostics.cacheHit)
                assertEquals(ReadingMode.SEQUENTIAL, foreground.media.diagnostics.readingMode)
                assertEquals(1, resolver.requests.size)
                foreground.close()
            }
            val pending = CompletableDeferred<Unit>()
            val proceed = CompletableDeferred<Unit>()
            val independent = TestResolver { _, number ->
                if (number == 1) { pending.complete(Unit); proceed.await() }
                listOf(MediaTestServer.rendition(server.url))
            }
            withRepository(independent) { repository ->
                val full = async { repository.prefetch(request) }
                pending.await()
                val foreground = withTimeout(5_000) { repository.prepare(request) }
                assertEquals(ReadingMode.RANGE, foreground.media.diagnostics.readingMode)
                assertEquals(2, independent.requests.size)
                proceed.complete(Unit)
                full.await().close()
                foreground.close()
            }
        }
    }

    @Test fun `foreground skips the same invalid range probe after prefetch`() = runBlocking {
        MediaTestServer().use { server ->
            val bytes = CencMp4Test.fixture("hevc-stco-iv8")
            server.handler = { response -> MediaTestServer.respond(response, bytes, "W/\"weak\"") }
            val resolver = TestResolver { _, _ -> listOf(MediaTestServer.rendition(server.url)) }
            withRepository(resolver) { repository ->
                try {
                    repository.prefetch(request.copy(readingMode = ReadingMode.RANGE))
                    fail("weak validator accepted")
                } catch (error: AppException) {
                    assertEquals("RANGE_INIT_INVALID", error.failure.code)
                }
                val lease = repository.prepare(request)
                assertTrue(lease.media.diagnostics.rangeFallback)
                assertEquals(ReadingMode.SEQUENTIAL, lease.media.diagnostics.readingMode)
                assertEquals(2, resolver.requests.size)
                assertEquals(1, resolver.feedback.size)
                lease.close()
                repository.clearCache()
                server.serve(bytes)
                val retry = repository.prepare(request)
                assertEquals(ReadingMode.RANGE, retry.media.diagnostics.readingMode)
                retry.close()
            }
        }
    }

    @Test fun `unsupported Range falls back once but resolver authentication failure does not`() = runBlocking {
        MediaTestServer().use { server ->
            val bytes = CencMp4Test.fixture("hevc-stco-iv8")
            server.handler = { response -> MediaTestServer.respond(response, bytes, "W/\"weak\"") }
            val resolver = TestResolver { _, _ -> listOf(MediaTestServer.rendition(server.url)) }
            withRepository(resolver) { repository ->
                val lease = repository.prepare(request)
                assertTrue(lease.media.diagnostics.rangeFallback)
                assertEquals(ReadingMode.SEQUENTIAL, lease.media.diagnostics.readingMode)
                assertEquals(2, resolver.requests.size)
                assertEquals("RANGE_INIT_INVALID", resolver.feedback.single().code)
                assertEquals(1, resolver.prepared)
                lease.close()
            }
            val auth = TestResolver { _, _ -> throw AppException(AppFailure(FailureKind.LOGIN_REQUIRED, "需要登录", "AUTH", "auth")) }
            withRepository(auth) { repository ->
                try { repository.prepare(request); fail("auth accepted") }
                catch (error: AppException) { assertEquals(FailureKind.LOGIN_REQUIRED, error.failure.kind) }
                assertEquals(1, auth.requests.size)
            }
        }
    }

    @Test fun `clear and LRU preserve active byte leases until release`() = runBlocking {
        MediaTestServer().use { server ->
            val bytes = CencMp4Test.fixture("hevc-stco-iv8", true)
            server.serve(bytes)
            val resolver = TestResolver { _, _ -> listOf(MediaTestServer.rendition(server.url, key = null)) }
            withRepository(resolver, maxBytes = 1) { repository ->
                val lease = repository.prefetch(request)
                assertEquals(1, repository.cacheState.value.entries)
                repository.clearCache()
                assertEquals(1, repository.cacheState.value.entries)
                assertArrayEquals(bytes, get(lease.media.uri))
                lease.close()
                assertEquals(0, repository.cacheState.value.entries)
                val response = MediaTestServer.client().newCall(Request.Builder().url(lease.media.uri).build()).execute()
                response.use { assertEquals(404, it.code) }
            }
        }
    }

    @Test fun `loopback serves HEAD suffix If-Range 416 OPTIONS and rejects other routes`() = runBlocking {
        MediaTestServer().use { server ->
            val bytes = CencMp4Test.fixture("hevc-stco-iv8")
            val clear = CencMp4Test.fixture("hevc-stco-iv8", true)
            server.serve(bytes)
            val resolver = TestResolver { _, _ -> listOf(MediaTestServer.rendition(server.url)) }
            withRepository(resolver) { repository ->
                val lease = repository.prepare(request)
                val client = MediaTestServer.client()
                val before = server.requests.size
                client.newCall(Request.Builder().url(lease.media.uri).head().header("Range", "bytes=-10").build()).execute().use {
                    assertEquals(206, it.code)
                    assertEquals("10", it.header("Content-Length"))
                    assertEquals("bytes ${bytes.size - 10}-${bytes.lastIndex}/${bytes.size}", it.header("Content-Range"))
                    assertEquals(0, it.body!!.bytes().size)
                }
                assertEquals("HEAD must not download bytes", before, server.requests.size)
                client.newCall(Request.Builder().url(lease.media.uri).header("Range", "bytes=-10").build()).execute().use {
                    assertEquals(206, it.code)
                    assertArrayEquals(clear.takeLast(10).toByteArray(), it.body!!.bytes())
                }
                client.newCall(Request.Builder().url(lease.media.uri).header("Range", "bytes=5-9").header("If-Range", "\"stale\"").build()).execute().use {
                    assertEquals(200, it.code)
                    assertNull(it.header("Content-Range"))
                    assertArrayEquals(clear, it.body!!.bytes())
                }
                client.newCall(Request.Builder().url(lease.media.uri).header("Range", "bytes=${bytes.size}-").build()).execute().use {
                    assertEquals(416, it.code)
                    assertEquals("bytes */${bytes.size}", it.header("Content-Range"))
                }
                client.newCall(Request.Builder().url(lease.media.uri).method("OPTIONS", null).build()).execute().use {
                    assertEquals(204, it.code)
                    assertTrue(it.header("Access-Control-Allow-Headers")!!.contains("If-Range"))
                }
                for (url in listOf(lease.media.uri + "?url=https://example.invalid", lease.media.uri.replace("/media/", "/business/"))) {
                    client.newCall(Request.Builder().url(url).build()).execute().use { assertEquals(404, it.code) }
                }
                client.newCall(Request.Builder().url(lease.media.uri).header("Host", "attacker.invalid").build()).execute().use { assertEquals(403, it.code) }
                lease.close()
            }
        }
    }

    @Test fun `loopback streams whole responses in bounded chunks`() = runBlocking {
        MediaTestServer().use { server ->
            fun box(type: String, payload: ByteArray): ByteArray = ByteBuffer.allocate(8 + payload.size)
                .putInt(8 + payload.size).put(type.toByteArray()).put(payload).array()
            val bytes = box("ftyp", "isom0000".toByteArray()) + box("moov", ByteArray(0)) +
                box("mdat", ByteArray(600 * 1024) { (it % 251).toByte() })
            server.serve(bytes)
            val resolver = TestResolver { _, _ -> listOf(MediaTestServer.rendition(server.url, key = null)) }
            withRepository(resolver) { repository ->
                val lease = repository.prepare(request)
                assertEquals(ReadingMode.RANGE, lease.media.diagnostics.readingMode)
                assertArrayEquals(bytes, get(lease.media.uri))
                val reads = server.requests.filterNot { it.endsWith("bytes=0-65535") }
                assertEquals(2, reads.size)
                for (read in reads) {
                    val range = ByteRange.parse(read.substringAfter(' '), bytes.size.toLong())
                    assertTrue(range.size <= RangeSource.CHUNK_BYTES)
                }
                lease.close()
            }
        }
    }

    @Test fun `quality and owner namespaces retain every cache key input`() {
        val base = request.copy(quality = "720P")
        val changes = listOf(base.copy(seriesId = "2"), base.copy(videoId = "3"), base.copy(contentType = "1005"),
            base.copy(quality = "1080P"), base.copy(allowQualityFallback = false), base.copy(codecMode = CodecMode.SOFTWARE),
            base.copy(context = RequestContext("account-1", 0)), base.copy(context = RequestContext("", 1)))
        val key = NativeMediaRepository.cacheKey(base, ReadingMode.RANGE)
        for (change in changes) assertNotEquals(key, NativeMediaRepository.cacheKey(change, ReadingMode.RANGE))
        assertNotEquals(key, NativeMediaRepository.cacheKey(base, ReadingMode.SEQUENTIAL))
        val options = listOf(MediaTestServer.rendition("https://a.invalid", quality = "1080P", height = 1080),
            MediaTestServer.rendition("https://b.invalid", quality = "360P", height = 360),
            MediaTestServer.rendition("https://c.invalid", quality = "720P", height = 720))
        assertEquals("720P", NativeMediaRepository.selectRendition(options, "", true).quality)
        assertEquals("1080P", NativeMediaRepository.selectRendition(options.take(1), "", true).quality)
        assertEquals("360P", NativeMediaRepository.selectRendition(options, "360P", false).quality)
        try { NativeMediaRepository.selectRendition(options, "480P", false); fail("missing quality accepted") }
        catch (_: AppException) { }
    }

    @Test fun `cache write failure retains its exact stage and never prepares a model`() = runBlocking {
        val cache = Files.createTempFile("native-media-cache-file-", ".tmp").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val resolver = TestResolver { _, _ -> listOf(MediaTestServer.rendition("http://127.0.0.1:1", key = null)) }
        val repository = NativeMediaRepository(cache, scope, resolver, MediaTestServer.client())
        try {
            try { repository.prefetch(request); fail("invalid cache directory accepted") }
            catch (error: AppException) {
                assertEquals(FailureKind.STORAGE, error.failure.kind)
                assertEquals("cache_write", error.failure.stage)
                assertEquals("MEDIA_CACHE_WRITE_FAILED", error.failure.code)
                assertFalse(error.failure.retryable)
            }
            assertEquals(1, resolver.requests.size)
            assertEquals(0, resolver.prepared)
            assertEquals(1, resolver.closedSequences)
        } finally { repository.close(); scope.cancel(); cache.delete() }
    }

    private suspend fun <T> withRepository(resolver: PlaybackResolver, maxBytes: Long = CencMp4.MAX_FILE,
                                           block: suspend (NativeMediaRepository) -> T): T {
        val directory = Files.createTempDirectory("native-media-test-").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = NativeMediaRepository(directory, scope, resolver, MediaTestServer.client(), maxBytes)
        try { return block(repository) }
        finally { repository.close(); scope.cancel(); directory.deleteRecursively() }
    }

    private fun get(url: String): ByteArray = MediaTestServer.client().newCall(Request.Builder().url(url).build()).execute().use {
        assertEquals(200, it.code)
        it.body!!.bytes()
    }
}
