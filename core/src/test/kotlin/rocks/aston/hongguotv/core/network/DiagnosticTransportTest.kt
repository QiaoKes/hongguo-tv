package rocks.aston.hongguotv.core.network

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class DiagnosticTransportTest {
    @Test fun typedCausesRemainDistinctAndMessagesCannotInventDnsOrTls() {
        val cases = listOf(UnknownHostException("private") to NetworkReason.DNS,
            SSLException("private") to NetworkReason.TLS, SocketTimeoutException("private") to NetworkReason.TIMEOUT,
            ConnectException("private") to NetworkReason.REFUSED, NoRouteToHostException("private") to NetworkReason.UNREACHABLE)
        cases.forEach { (cause, expected) -> assertEquals(expected, transportFailureReason(IOException("wrapper", cause))) }
        assertEquals(NetworkReason.CONNECTION, transportFailureReason(IOException("DNS TLS TIMEOUT private")))
        assertNull(transportFailureReason(IllegalArgumentException("DNS private")))
        assertEquals(NetworkReason.RESET, transportFailureReason(NetworkException(NetworkFailure.CONNECTION, "SAFE", networkReason = NetworkReason.RESET)))
    }

    @Test fun actualHttpBodySizeAndStatusAreRetainedWithoutTheBody() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503).setBody("private-上游"))
            server.enqueue(MockResponse().setBody(""))
            val client = SignedApiClient(apiBase = server.url("/").toString().trimEnd('/'))
            val session = PassportSession("1", "2")
            try { client.request(session, "/fixture", "GET"); fail("HTTP error accepted") }
            catch (e: NetworkException) {
                assertEquals(503, e.status)
                assertEquals("private-上游".toByteArray().size.toLong(), e.responseBytes)
                assertFalse(e.toString().contains("private"))
            }
            try { client.request(session, "/fixture", "GET"); fail("empty JSON accepted") }
            catch (e: NetworkException) {
                assertEquals("EMPTY_RESPONSE", e.code)
                assertEquals(200, e.status)
                assertEquals(0L, e.responseBytes)
            }
        }
    }
}
