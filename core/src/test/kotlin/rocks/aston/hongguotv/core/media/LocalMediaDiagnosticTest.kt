package rocks.aston.hongguotv.core.media

import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.NetworkReason

class LocalMediaDiagnosticTest {
    private fun token(number: Int) = number.toString(16).padStart(24, '0')
    private fun bytes(broken: Boolean = false) = object : MediaBytes {
        override val byteLength = 8L
        override val validator = "\"fixture\""
        override val cachedBytes = 8L
        override suspend fun read(start: Long, end: Long): ByteArray {
            if (broken) throw IOException("fixed safe failure")
            return ByteArray((end - start + 1).toInt())
        }
    }
    private fun request(server: LoopbackMediaServer, token: String, range: String? = null, head: Boolean = false): Int {
        val request = Request.Builder().url(server.uri(token)).apply {
            if (range != null) header("Range", range)
            if (head) head()
        }.build()
        return MediaTestServer.client().newCall(request).execute().use { response -> response.body?.bytes(); response.code }
    }

    @Test fun emittedLoopbackStatusesArePerSourceAndExpireWithoutKeepingTokensInReports() = runBlocking {
        val clock = AtomicLong(100)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val a = token(1); val b = token(2)
        val server = LoopbackMediaServer(scope, { key -> when (key) {
            a -> MediaReadLease(bytes()) { }
            b -> MediaReadLease(bytes(broken = true)) { }
            else -> null
        } }, clock::get)
        try {
            assertNull(server.status(a))
            assertEquals(200, request(server, a, head = true))
            assertEquals(200, server.status(a)?.status)
            assertEquals(206, request(server, a, "bytes=0-1"))
            assertEquals(206, server.status(a)?.status)
            assertEquals(416, request(server, a, "bytes=20-30"))
            assertEquals(416, server.status(a)?.status)
            assertEquals(502, request(server, b))
            assertEquals(502, server.status(b)?.status)
            assertEquals(416, server.status(a)?.status)
            assertEquals(404, request(server, token(3)))
            assertEquals(100L, server.status(token(3))?.atMs)
            assertFalse(server.status(a).toString().contains(a))
            clock.addAndGet(30 * 60 * 1000L)
            assertNull(server.status(a))
            assertNull(server.status(b))
        } finally { server.close(); scope.cancel() }
    }

    @Test fun statusLedgerIsBoundedAndOneSourceReadDoesNotReturnAnotherSourceFailure() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = LoopbackMediaServer(scope, { null })
        try {
            for (id in 1..25) assertEquals(404, request(server, token(id)))
            assertNull(server.status(token(1)))
            assertEquals(404, server.status(token(2))?.status)
            assertNull(server.status(token(26)))
        } finally { server.close(); scope.cancel() }
    }

    @Test fun mediaPublicMetadataUsesTypedCausesAndDoesNotTurnCancellationIntoFailure() {
        val failure = mediaTransportFailure(MediaStage.DOWNLOAD, IOException("wrapper", UnknownHostException("private")))
        assertEquals(NetworkReason.DNS, failure.networkReason)
        assertNull(failure.responseBytes)
        assertFalse(failure.message!!.contains("private"))
        try { mediaTransportFailure(MediaStage.DOWNLOAD, CancellationException("cancel")); fail("cancel consumed") }
        catch (_: CancellationException) { }
    }
}
