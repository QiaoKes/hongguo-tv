package rocks.aston.hongguotv.core.rules

import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class ProviderDiagnosticTest {
    @Test fun emptyWhitespaceAndHttpBodySizesAreActualProducerFacts() = runBlocking {
        for ((status, bytes) in listOf(200 to byteArrayOf(), 200 to " \n".toByteArray(), 503 to "private".toByteArray())) {
            NativePlaybackProviders(RuleHttpTransport { RuleHttpResponse(status, bytes) }).use { provider ->
                try { provider.execute("GET", "https://fixture.invalid/model", emptyMap(), stage = "video_tab"); fail("bad body accepted") }
                catch (e: AppException) {
                    assertEquals(status, e.failure.httpStatus)
                    assertEquals(bytes.size.toLong(), e.failure.responseBytes)
                    assertEquals("video_tab", e.failure.stage)
                    assertFalse(e.failure.toString().contains("private"))
                }
            }
        }
    }

    @Test fun typedTransportMetadataSurvivesProviderWhileCancellationIsThrown() = runBlocking {
        NativePlaybackProviders(RuleHttpTransport { throw UnknownHostException("private.host") }).use { provider ->
            try { provider.execute("GET", "https://fixture.invalid/model", emptyMap(), stage = "device_register"); fail("DNS accepted") }
            catch (e: AppException) {
                assertEquals(NetworkReason.DNS, e.failure.networkReason)
                assertEquals(FailureKind.NETWORK, e.failure.kind)
                assertNull(e.failure.httpStatus)
                assertNull(e.failure.responseBytes)
                assertFalse(e.failure.toString().contains("private"))
            }
        }
        NativePlaybackProviders(RuleHttpTransport { throw CancellationException("cancel") }).use { provider ->
            try { provider.execute("GET", "https://fixture.invalid/model", emptyMap(), stage = "video_tab"); fail("cancel accepted") }
            catch (_: CancellationException) { }
        }
    }
}
