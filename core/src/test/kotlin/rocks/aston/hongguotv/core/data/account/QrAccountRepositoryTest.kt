package rocks.aston.hongguotv.core.data.account

import java.net.URI
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.data.input.QrImages
import rocks.aston.hongguotv.core.data.storage.AtomicJsonStore
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*

class QrAccountRepositoryTest {
    private val library = object : AccountLibraryBridge {
        override suspend fun prepareOwner(ownerId: String) = Unit
        override suspend fun onOwnerChanged(context: RequestContext) = Unit
        override suspend fun importGuestHistory(context: RequestContext) = GuestHistoryImport(0, 0)
        override suspend fun guestHistoryAvailability(context: RequestContext) = GuestHistoryAvailability()
    }
    private class Protocol : AccountProtocol {
        val sessions = mutableListOf<Web>()
        var expiry: Int = 180
        var block: CompletableDeferred<Unit>? = null
        val entered = CompletableDeferred<Unit>()
        var anonymousRegistration = false
        override suspend fun register(session: PassportSession): PassportSession {
            anonymousRegistration = session.cookies.isEmpty() && session.token.isEmpty()
            return PassportSession("7000000000000000001", "7000000000000000002", mapOf("install_id" to "7000000000000000002"),
                device = session.device!!.copy(deviceId = "7000000000000000001", installId = "7000000000000000002"), registered = true)
        }
        override suspend fun sendCode(session: PassportSession, phone: String): AuthReply = error("unused")
        override suspend fun smsLogin(session: PassportSession, phone: String, code: String, ticket: String): AuthReply = error("unused")
        override suspend fun verifyMfa(session: PassportSession, phone: String, secret: MfaSecret): AuthReply = error("unused")
        override suspend fun profile(session: PassportSession): AuthReply = error("unused")
        override fun newQrSession(): AccountQrSession = Web().also(sessions::add)
        inner class Web : AccountQrSession {
            var confirmed = false
            var closed = false
            var polls = 0
            override suspend fun request(url: String): WebResponse {
                val path = URI(url).path
                if (path.endsWith("get_qrcode/")) {
                    entered.complete(Unit)
                    block?.let { withContext(NonCancellable) { it.await() } }
                    return response(buildJsonObject { put("token", "fixture-token"); put("qrcode", QrImages.encode("fixture login")); put("expire_time", expiry) })
                }
                if (path.endsWith("check_qrconnect/")) { polls++; confirmed = true; return response(buildJsonObject { put("status", "confirmed"); put("redirect_url", "/passport/finish") }) }
                if (path.endsWith("/finish")) return WebResponse(200, "")
                if (path.endsWith("account/info/v2/")) return response(buildJsonObject { put("user_id_str", "1234567890123456789"); put("name", "扫码账号") })
                error("unexpected QR route")
            }
            override fun rootCookies() = if (confirmed) mapOf("sessionid" to "fixture-qr-session", "install_id" to "web-identity") else emptyMap()
            override fun close() { closed = true }
        }
        private fun response(data: JsonObject) = WebResponse(200, buildJsonObject { put("message", "success"); put("data", data) }.toString())
    }

    @Test fun verifiedWebSessionTransfersAfterAnonymousRegistrationAndKeepsMobileInstallId() = runBlocking {
        val directory = Files.createTempDirectory("qr-account-fixture").toFile()
        val protocol = Protocol()
        val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, library, System::currentTimeMillis, 1)
        try {
            repository.startQrLogin()
            val logged = withTimeout(3000) { repository.state.first { it.loggedIn } }
            assertEquals(LoginMethod.QR_CODE, logged.loginMethod)
            val snapshot = repository.snapshot(logged.context)
            assertEquals("fixture-qr-session", snapshot.cookies["sessionid"])
            assertEquals("7000000000000000002", snapshot.cookies["install_id"])
            assertTrue(protocol.anonymousRegistration)
            assertEquals("", logged.qrLogin!!.image)
            withTimeout(3000) { while (!protocol.sessions.single().closed) delay(1) }
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun explicitExpiredQrDoesNotPollOrAuthenticate() = runBlocking {
        val directory = Files.createTempDirectory("qr-account-fixture").toFile()
        val protocol = Protocol().apply { expiry = 0 }
        val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, library, System::currentTimeMillis, 1)
        try {
            repository.startQrLogin()
            val expired = withTimeout(3000) { repository.state.first { it.qrLogin?.phase == QrLoginPhase.EXPIRED } }
            assertFalse(expired.loggedIn)
            assertEquals("", expired.qrLogin!!.image)
            assertEquals(0, protocol.sessions.single().polls)
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun cancellationRejectsNonCooperativeLateQrImageAndClearsJar() = runBlocking {
        val directory = Files.createTempDirectory("qr-account-fixture").toFile()
        val finish = CompletableDeferred<Unit>()
        val protocol = Protocol().apply { block = finish }
        val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, library, System::currentTimeMillis, 1)
        try {
            repository.startQrLogin(); protocol.entered.await()
            repository.cancelLogin(); finish.complete(Unit)
            withTimeout(3000) { while (!protocol.sessions.single().closed) delay(1) }
            assertFalse(repository.state.value.loggedIn)
            assertEquals(QrLoginPhase.CANCELED, repository.state.value.qrLogin!!.phase)
            assertEquals("", repository.state.value.qrLogin!!.image)
        } finally { finish.complete(Unit); repository.close(); directory.deleteRecursively() }
    }
}
