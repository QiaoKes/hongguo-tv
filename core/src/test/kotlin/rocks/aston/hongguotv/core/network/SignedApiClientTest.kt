package rocks.aston.hongguotv.core.network

import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class SignedApiClientTest {
    private val stamp = 1791290000123L
    private fun client(server: MockWebServer) = SignedApiClient(clock = { stamp }, signer = PassportSigner { n -> ByteArray(n) { it.toByte() } }, apiBase = server.url("/").toString().trimEnd('/'), websiteBase = server.url("/").toString().trimEnd('/'), deviceBase = server.url("/").toString().trimEnd('/'))
    private val session get() = PassportSession("7000000000000000001", "7000000000000000002", mapOf("sessionid" to "fixture-session", "store-region" to "fixture-region"), "fixture-token", registered = true)

    @Test fun actualUrlAndBodyAreSignedWithoutMutatingCapturedSession() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"id":9007199254740993123}}""").addHeader("Set-Cookie", "sessionid=; Max-Age=0; Path=/").addHeader("Set-Cookie", "fresh=fixture; Path=/").addHeader("X-Tt-Token", "next-fixture-token"))
            val snapshot = session
            val body = buildJsonObject { put("opaque_id", "9007199254740993999"); put("text", "中文 + &") }
            val response = HongguoApi(client(server)).postJson(snapshot, "/reading/fixture", body, mapOf("special" to "中文 + &"))
            val request = server.takeRequest()
            val bytes = request.body.readByteArray()
            assertArrayEquals(body.toString().toByteArray(), bytes)
            assertTrue(request.path!!.contains("special=%E4%B8%AD%E6%96%87+%2B+%26"))
            val raw = request.requestUrl!!.encodedQuery!!
            assertEquals(PassportPrimitives.gorgon(raw, bytes, (stamp / 1000).toInt(), 256), request.getHeader("X-Gorgon"))
            assertEquals(NetworkCrypto.hex(NetworkCrypto.hash("md5", bytes)).uppercase(), request.getHeader("X-SS-STUB"))
            assertEquals("fixture-token", request.getHeader("X-Tt-Token"))
            assertTrue(request.getHeader("Cookie")!!.contains("install_id=7000000000000000002"))
            assertEquals("fixture-region", request.getHeader("X-Tt-Store-Region"))
            assertEquals("9007199254740993123", (response.payload["data"] as JsonObject).getValue("id").jsonPrimitive.content)
            assertTrue(response.sessionUpdate.cookies.containsKey("sessionid"))
            assertNull(response.sessionUpdate.cookies["sessionid"])
            assertEquals("next-fixture-token", response.sessionUpdate.token)
            assertEquals("fixture-session", snapshot.cookies["sessionid"])
            assertEquals("fixture-token", snapshot.token)
            assertFalse(snapshot.updated(response.sessionUpdate).cookies.containsKey("sessionid"))
        }
    }

    @Test fun publicWebAndRegistrationNeverInheritAccountCredentials() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{}}"""))
            server.enqueue(MockResponse().setBody("""{"device_id":9007199254740993123,"install_id_str":"9007199254740993999"}""").addHeader("Set-Cookie", "odin_tt=fixture-device; Path=/"))
            val api = HongguoApi(client(server), clock = { stamp })
            api.get(session, "/reading/fixture")
            api.webJson("/api/search/result", mapOf("query" to "fixture"))
            val registered = api.registerDevice(PassportSession("", "", session.cookies, session.token))
            val account = server.takeRequest(); val web = server.takeRequest(); val registration = server.takeRequest()
            assertNotNull(account.getHeader("Cookie")); assertNotNull(account.getHeader("X-Tt-Token"))
            for (request in listOf(web, registration)) {
                assertNull(request.getHeader("Cookie")); assertNull(request.getHeader("X-Tt-Token"))
            }
            assertNull(web.getHeader("X-Gorgon"))
            assertTrue(web.requestLine.endsWith("HTTP/1.1"))
            val plain = PassportDeviceCrypto.decrypt(registration.body.readByteArray()).toString(Charsets.UTF_8)
            assertTrue(plain.contains("\"magic_tag\":\"ss_app_log\""))
            assertFalse(plain.contains("fixture-token")); assertFalse(plain.contains("fixture-session"))
            assertFalse(registration.requestUrl!!.queryParameterNames.contains("device_id"))
            assertFalse(registration.requestUrl!!.queryParameterNames.contains("iid"))
            assertEquals("9007199254740993123", registered.deviceId)
            assertEquals("9007199254740993999", registered.installId)
            assertEquals("fixture-device", registered.cookies["odin_tt"])
        }
    }

    @Test fun httpErrorsAndMalformedJsonHaveSafeTypedFailures() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "7").setBody("sensitive-fixture-body"))
            server.enqueue(MockResponse().setBody("{} {}"))
            server.enqueue(MockResponse().setBody("[]"))
            val api = HongguoApi(client(server))
            try { api.get(session, "/reading/fixture"); fail() } catch (e: NetworkException) { assertEquals(NetworkFailure.RATE_LIMIT, e.kind); assertEquals(429, e.status); assertEquals(7, e.retryAfterSeconds); assertFalse(e.toString().contains("fixture-token")) }
            repeat(2) { try { api.get(session, "/reading/fixture"); fail() } catch (e: NetworkException) { assertEquals(NetworkFailure.SCHEMA, e.kind) } }
        }
    }

    @Test fun gzipChecksumCoversActualCompressedWireBytes() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":0}"""))
            val body = buildJsonObject { put("id", "9007199254740993123"); put("enabled", true) }
            HongguoApi(client(server), clock = { stamp }).postGzipJson(session, "/reading/write/fixture", body)
            val request = server.takeRequest(); val bytes = request.body.readByteArray()
            assertEquals("gzip", request.getHeader("Content-Encoding"))
            assertArrayEquals(body.toString().toByteArray(), NetworkCrypto.gunzip(bytes))
            assertEquals(NetworkCrypto.hex(NetworkCrypto.hash("md5", bytes)).uppercase(), request.getHeader("X-SS-STUB"))
            assertTrue(request.getHeader("X-Reading-Request")!!.matches(Regex("$stamp-[0-9]{1,10}")))
            assertEquals("8662", request.getHeader("X-SS-DP"))
        }
    }

    @Test fun endpointContentTypeOverrideSurvivesOkHttpBridge() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":0}"""))
            val body = buildJsonObject { put("id", "9007199254740993123") }
            HongguoApi(client(server)).postJson(session, "/reading/fixture", body, headers = mapOf("content-type" to "application/json; charset=utf-8; profile=fixture"))
            val request = server.takeRequest()
            assertEquals("application/json; charset=utf-8; profile=fixture", request.getHeader("Content-Type"))
            assertArrayEquals(body.toString().toByteArray(), request.body.readByteArray())
        }
    }

    @Test fun canceledCallerCancelsItsHttpCall() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val request = async(Dispatchers.IO) { HongguoApi(client(server)).get(session, "/reading/fixture") }
            assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            request.cancelAndJoin()
            assertTrue(request.isCancelled)
        }
    }

    @Test fun qrRejectsUntrustedOriginsAndDoesNotFollowRedirects() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "https://unexpected.example/fixture").addHeader("Set-Cookie", "qr=fixture; Path=/"))
            val api = HongguoApi(client(server))
            val response = api.qrWebRequest(server.url("/passport/web/get_qrcode/").toString())
            assertEquals(302, response.status); assertEquals("https://unexpected.example/fixture", response.location)
            assertNull(server.takeRequest().getHeader("X-Tt-Token"))
            try { api.qrWebRequest("https://hongguoduanju.com.unexpected.example/fixture"); fail() } catch (e: NetworkException) { assertEquals(NetworkFailure.INPUT, e.kind) }
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun qrAttemptCookieJarHonorsPathExpiryAndClearsOnClose() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("{}").addHeader("Set-Cookie", "wide=fixture-root; Path=/").addHeader("Set-Cookie", "limited=fixture-passport; Path=/passport/"))
            server.enqueue(MockResponse().setBody("{}").addHeader("Set-Cookie", "wide=; Max-Age=0; Path=/"))
            server.enqueue(MockResponse().setBody("{}"))
            val attempt = HongguoApi(client(server)).newQrSession()
            attempt.request(server.url("/passport/start").toString())
            assertEquals(mapOf("wide" to "fixture-root"), attempt.rootCookies())
            attempt.request(server.url("/root-check").toString())
            assertTrue(attempt.rootCookies().isEmpty())
            attempt.request(server.url("/passport/check").toString())
            assertNull(server.takeRequest().getHeader("Cookie"))
            assertEquals("wide=fixture-root", server.takeRequest().getHeader("Cookie"))
            assertEquals("limited=fixture-passport", server.takeRequest().getHeader("Cookie"))
            attempt.close()
            assertTrue(attempt.rootCookies().isEmpty())
        }
    }
}
