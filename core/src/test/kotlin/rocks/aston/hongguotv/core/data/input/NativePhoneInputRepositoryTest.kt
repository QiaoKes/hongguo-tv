package rocks.aston.hongguotv.core.data.input

import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.data.storage.AtomicJsonStore
import rocks.aston.hongguotv.core.model.PhoneInputPurpose

class NativePhoneInputRepositoryTest {
    private val address = { InetAddress.getByName("127.0.0.1") as Inet4Address }

    @Test fun bookmarkedSearchHasBoundedInboxRotatingNonceAndExpiringLease() = runBlocking {
        val directory = Files.createTempDirectory("phone-input-fixture").toFile()
        var now = 1_800_000_000_000L
        val repository = NativePhoneInputRepository(AtomicJsonStore(directory), { now }, address)
        try {
            val lease = repository.acquireSearchLease()
            val bookmark = repository.state.value.bookmark!!
            val endpoint = bookmark.url + "state"
            val nonce = Json.parseToJsonElement(request(endpoint).body).jsonObject["nonce"]!!.jsonPrimitive.content
            val pending = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3000) { repository.submissions.first() } }
            val body = buildJsonObject { put("nonce", nonce); put("query", "  测试搜索  ") }.toString()
            assertEquals(200, request(endpoint, "POST", body).status)
            val submission = pending.await()
            assertEquals(lease.id, submission.sessionId)
            assertEquals("测试搜索", submission.value)
            val nextNonce = Json.parseToJsonElement(request(endpoint).body).jsonObject["nonce"]!!.jsonPrimitive.content
            assertNotEquals(nonce, nextNonce)
            assertEquals(409, request(endpoint, "POST", body).status)
            assertEquals(409, request(endpoint, "POST", buildJsonObject { put("nonce", nextNonce); put("query", "新搜索") }.toString()).status)
            repository.acknowledge(submission.id, "stale-session")
            assertTrue(Json.parseToJsonElement(request(endpoint).body).jsonObject["pending"]!!.jsonPrimitive.boolean)
            repository.acknowledge(submission.id, lease.id)
            assertFalse(Json.parseToJsonElement(request(endpoint).body).jsonObject["pending"]!!.jsonPrimitive.boolean)
            now += 10_001
            assertFalse(Json.parseToJsonElement(request(endpoint).body).jsonObject["ready"]!!.jsonPrimitive.boolean)
            assertEquals(409, request(endpoint, "POST", body).status)
            val newLease = repository.acquireSearchLease()
            assertNotEquals(lease.id, newLease.id)
            repository.releaseSearchLease(lease.id)
            assertEquals(newLease.id, repository.state.value.foregroundLease!!.id)
            assertEquals(bookmark.url, repository.state.value.bookmark!!.url)
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun oneShotPhoneFormUsesCountryAndCannotConsumeReplacementEditor() = runBlocking {
        val directory = Files.createTempDirectory("phone-input-fixture").toFile()
        val repository = NativePhoneInputRepository(AtomicJsonStore(directory), selectAddress = address)
        try {
            val first = repository.startEditor(PhoneInputPurpose.PHONE_NUMBER, countryCode = "+852")
            val host = URL(repository.state.value.bookmark!!.url).authority
            val endpoint = "http://$host/input/${first.id}"
            val page = request(endpoint).body
            assertTrue(page.contains("+852"))
            val key = Regex("name=\"form_key\" value=\"([^\"]+)\"").find(page)!!.groupValues[1]
            val value = "form_key=$key&value=51234567"
            val pending = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3000) { repository.submissions.first() } }
            assertEquals(200, request(endpoint, "POST", value, "application/x-www-form-urlencoded").status)
            val submission = pending.await()
            assertEquals("+852", submission.countryCode)
            assertEquals("51234567", submission.value)
            assertEquals(410, request(endpoint, "POST", value, "application/x-www-form-urlencoded").status)
            val replacement = repository.startEditor(PhoneInputPurpose.VERIFICATION_CODE)
            repository.cancelEditor(first.id)
            repository.acknowledge(submission.id, first.id)
            assertEquals(replacement.id, repository.state.value.editor!!.id)
            assertEquals(404, request(endpoint).status)
            assertEquals(404, request("http://$host/api/v1/account").status)
            val replacementEndpoint = "http://$host/input/${replacement.id}"
            assertEquals(403, request(replacementEndpoint, headers = mapOf("Origin" to "https://attacker.example")).status)
            val codeKey = Regex("name=\"form_key\" value=\"([^\"]+)\"").find(request(replacementEndpoint).body)!!.groupValues[1]
            val invalid = "form_key=$codeKey&value=" + URLEncoder.encode("1234\n", "UTF-8")
            assertEquals(400, request(replacementEndpoint, "POST", invalid, "application/x-www-form-urlencoded").status)
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun restartPreservesCapabilityAndPortWithoutRestoringForegroundLease() = runBlocking {
        val directory = Files.createTempDirectory("phone-input-fixture").toFile()
        val storage = AtomicJsonStore(directory)
        val first = NativePhoneInputRepository(storage, selectAddress = address)
        val bookmark = try { first.acquireSearchLease(); first.state.value.bookmark!! } finally { first.close() }
        val second = NativePhoneInputRepository(storage, selectAddress = address)
        try {
            second.initialize()
            assertNull(second.state.value.foregroundLease)
            second.acquireSearchLease()
            assertEquals(bookmark.url, second.state.value.bookmark!!.url)
            assertEquals(bookmark.port, second.state.value.bookmark!!.port)
            val before = second.state.value.foregroundLease!!.id
            second.releaseSearchLease(before)
            assertEquals(200, request(bookmark.url).status)
            assertFalse(Json.parseToJsonElement(request(bookmark.url + "state").body).jsonObject["ready"]!!.jsonPrimitive.boolean)
        } finally { second.close(); directory.deleteRecursively() }
    }

    @Test fun companionOriginAndHostChecksApplyBeforeConsumingForm() = runBlocking {
        val directory = Files.createTempDirectory("phone-input-fixture").toFile()
        val repository = NativePhoneInputRepository(AtomicJsonStore(directory), selectAddress = address)
        try {
            val editor = repository.startEditor(PhoneInputPurpose.VERIFICATION_CODE)
            val bookmark = repository.state.value.bookmark!!
            val host = URL(bookmark.url).authority
            val endpoint = "http://$host/input/${editor.id}"
            val key = Regex("name=\"form_key\" value=\"([^\"]+)\"").find(request(endpoint).body)!!.groupValues[1]
            val body = "form_key=$key&value=001234"
            assertEquals(200, request(endpoint, headers = mapOf("Origin" to "http://$host")).status)
            assertEquals(200, request(endpoint, headers = mapOf("Origin" to "null")).status)
            assertEquals(403, request(endpoint, "POST", body, "application/x-www-form-urlencoded", mapOf("Origin" to "https://attacker.example")).status)
            assertEquals(403, request(endpoint, "POST", body, "application/x-www-form-urlencoded", mapOf("Sec-Fetch-Site" to "cross-site")).status)
            assertEquals(404, request(endpoint, "POST", body, "application/x-www-form-urlencoded", mapOf("Host" to "attacker.example")).status)
            assertEquals(403, request(bookmark.url + "state", headers = mapOf("Origin" to "null")).status)
            assertEquals(403, request(bookmark.url + "state", headers = mapOf("Origin" to "https://attacker.example")).status)
            val pending = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3000) { repository.submissions.first() } }
            // The source implementation permits opaque-origin one-shot forms only with the exact nonce.
            assertEquals(200, request(endpoint, "POST", body, "application/x-www-form-urlencoded", mapOf("Origin" to "null")).status)
            assertEquals("001234", pending.await().value)
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun textLimitsPreserveUnicodeUnitsAndRejectControls() {
        assertNotNull(NativePhoneInputRepository.normalize(PhoneInputPurpose.SEARCH, "字".repeat(100), "+86"))
        assertNull(NativePhoneInputRepository.normalize(PhoneInputPurpose.SEARCH, "字".repeat(101), "+86"))
        assertEquals("测试 搜索", NativePhoneInputRepository.normalize(PhoneInputPurpose.SEARCH, "  测试\t \n搜索  ", "+86"))
        assertNull(NativePhoneInputRepository.normalize(PhoneInputPurpose.DANMAKU, "😀".repeat(51), "+86"))
        assertNotNull(NativePhoneInputRepository.normalize(PhoneInputPurpose.DANMAKU, "😀".repeat(50), "+86"))
        assertNotNull(NativePhoneInputRepository.normalize(PhoneInputPurpose.COMMENT, "😀".repeat(500), "+86"))
        assertNull(NativePhoneInputRepository.normalize(PhoneInputPurpose.COMMENT, "\uD800", "+86"))
        assertNull(NativePhoneInputRepository.normalize(PhoneInputPurpose.VERIFICATION_CODE, "1234\n", "+86"))
        assertEquals("001234", NativePhoneInputRepository.normalize(PhoneInputPurpose.VERIFICATION_CODE, "001234", "+86"))
    }

    private data class Response(val status: Int, val body: String)
    private fun request(url: String, method: String = "GET", body: String = "", contentType: String = "application/json", headers: Map<String, String> = emptyMap()): Response {
        // JDK HttpURLConnection silently strips Origin/Host; use a client that sends the tested headers.
        val builder = Request.Builder().url(url)
        headers.forEach { (name, value) -> builder.header(name, value) }
        builder.method(method, if (method == "GET" || method == "HEAD") null else body.toRequestBody(contentType.toMediaType()))
        return http.newCall(builder.build()).execute().use { response -> Response(response.code, response.body?.string().orEmpty()) }
    }

    companion object {
        private val http = OkHttpClient.Builder().callTimeout(java.time.Duration.ofSeconds(2)).followRedirects(false).retryOnConnectionFailure(false).build()
    }
}
