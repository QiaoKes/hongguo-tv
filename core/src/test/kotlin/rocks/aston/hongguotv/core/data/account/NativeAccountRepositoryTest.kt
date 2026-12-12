package rocks.aston.hongguotv.core.data.account

import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.data.storage.AtomicJsonStore
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*

class NativeAccountRepositoryTest {
    private val bridge = object : AccountLibraryBridge {
        override suspend fun prepareOwner(ownerId: String) = Unit
        override suspend fun onOwnerChanged(context: RequestContext) = Unit
        override suspend fun importGuestHistory(context: RequestContext) = GuestHistoryImport(2, 1)
        override suspend fun guestHistoryAvailability(context: RequestContext) = GuestHistoryAvailability(3, if (context.isGuest) 0 else 2)
    }
    private class Protocol : AccountProtocol {
        var sendFailure: Exception? = null
        var loginPayload = payload("""{"user_id_str":"1234567890123456789","user_id":1234567890123456789,"screen_name":"测试账号"}""")
        var verifyPayload = payload("""{"ticket":"fixture-ticket"}""")
        var registerCalls = 0
        var sends = 0
        var verifies = 0
        val loginPhones = mutableListOf<String>()
        val loginCodes = mutableListOf<String>()
        val loginSessions = mutableListOf<PassportSession>()
        var sendCookies: Map<String, String> = emptyMap()
        var login: (suspend (PassportSession) -> AuthReply)? = null
        override suspend fun register(session: PassportSession): PassportSession {
            registerCalls++
            return PassportSession("7000000000000000001", "7000000000000000002", session.cookies + ("install_id" to "7000000000000000002"), session.token,
                session.device!!.copy(deviceId = "7000000000000000001", installId = "7000000000000000002"), true)
        }
        override suspend fun sendCode(session: PassportSession, phone: String): AuthReply {
            sends++; sendFailure?.let { throw it }
            return AuthReply(payload("{}"), session.updated(SessionUpdate(sendCookies)))
        }
        override suspend fun smsLogin(session: PassportSession, phone: String, code: String, ticket: String): AuthReply {
            loginPhones += phone; loginCodes += code; loginSessions += session
            return login?.invoke(session) ?: AuthReply(loginPayload, session.updated(SessionUpdate(mapOf("sessionid" to "fixture-session"), "fixture-token")))
        }
        override suspend fun verifyMfa(session: PassportSession, phone: String, secret: MfaSecret): AuthReply { verifies++; return AuthReply(verifyPayload, session) }
        override suspend fun profile(session: PassportSession) = AuthReply(buildJsonObject { put("code", 0); put("data", buildJsonObject { put("name", "更新名称") }) }, session)
        override fun newQrSession(): AccountQrSession = error("unused in phone tests")
    }

    @Test fun confirmedPassportLoginDoesNotDependOnAnonymousProfileEndpoint() = runBlocking {
        val directory = Files.createTempDirectory("account-fixture").toFile()
        val protocol = Protocol()
        val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, bridge, { 1_800_000_000_000 }, 10)
        try {
            repository.initialize()
            val guest = repository.currentContext()
            repository.requestPhoneCode("13800000000", "+86")
            repository.loginWithPhoneCode("13800000000", "+86", "123456")
            val state = repository.state.value
            assertTrue(state.loggedIn)
            assertEquals("1234567890123456789", state.context.ownerId)
            assertEquals("138****0000", state.profile!!.phone)
            assertFalse(repository.isCurrent(guest))
            assertEquals(2, state.guestHistory.available)
            val captured = repository.snapshot(state.context)
            assertEquals("fixture-token", captured.token)
            repository.commitResponse(captured, mapOf("sessionid" to null, "new_cookie" to "fixture"), "")
            val cleared = repository.snapshot(state.context)
            assertFalse(cleared.cookies.containsKey("sessionid"))
            assertEquals("", cleared.token)
            repository.logout(state.context)
            assertTrue(repository.currentContext().isGuest)
            assertTrue(repository.snapshot(repository.currentContext()).cookies.isEmpty())
            assertEquals(1, protocol.registerCalls)
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun smsRejectionKeepsAppCodeAttemptAndDoesNotPretendDelivery() = runBlocking {
        val directory = Files.createTempDirectory("account-fixture").toFile()
        val protocol = Protocol().apply { sendFailure = NetworkException(NetworkFailure.HTTP, "fixture", 403) }
        val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, bridge, { 1_800_000_000_000 }, 10)
        try {
            try { repository.requestPhoneCode("13800000000", "+86"); fail("expected rejection") } catch (_: AppException) { }
            assertFalse(repository.state.value.loggedIn)
            assertTrue(repository.state.value.appCodeAvailable)
            assertNull(repository.state.value.retryAtMs)
            repository.loginWithAppCode("13800000000", "+86", "123456")
            assertTrue(repository.state.value.loggedIn)
            assertEquals(LoginMethod.APP_CODE, repository.state.value.loginMethod)
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun appCodeBindsCurrentPhoneWithoutRequestingSms() = runBlocking {
        val directory = Files.createTempDirectory("account-fixture").toFile()
        val protocol = Protocol()
        val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, bridge, { 1_800_000_000_000 }, 10)
        try {
            repository.loginWithAppCode("51234567", "+852", "001234")
            assertEquals(listOf("+85251234567"), protocol.loginPhones)
            assertEquals(listOf("001234"), protocol.loginCodes)
            assertEquals(0, protocol.sends)
            assertEquals(1, protocol.registerCalls)
            assertTrue(protocol.loginSessions.single().registered)
            assertEquals(LoginMethod.APP_CODE, repository.state.value.loginMethod)
            assertEquals("+85251****67", repository.state.value.profile!!.phone)
            assertEquals(SmsDeliveryState.IDLE, repository.state.value.smsDeliveryState)
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun appCodeReusesOnlyMatchingFreshSmsSession() = runBlocking {
        val directory = Files.createTempDirectory("account-fixture").toFile()
        val protocol = Protocol().apply { sendCookies = mapOf("passport_attempt" to "same-phone-session") }
        val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, bridge, { 1_800_000_000_000 }, 10)
        try {
            repository.requestPhoneCode("51234567", "+852")
            repository.loginWithAppCode("51234567", "+852", "123456")
            assertEquals(listOf("+85251234567"), protocol.loginPhones)
            assertEquals("same-phone-session", protocol.loginSessions.single().cookies["passport_attempt"])
            assertEquals(1, protocol.sends)
            assertEquals(1, protocol.registerCalls)
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun editedPhoneOrCountryCannotReusePriorSmsAttempt() = runBlocking {
        for ((phone, country) in listOf("61234567" to "+852", "51234567" to "+853")) {
            val directory = Files.createTempDirectory("account-fixture").toFile()
            val protocol = Protocol().apply { sendCookies = mapOf("passport_attempt" to "old-phone-session") }
            val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, bridge, { 1_800_000_000_000 }, 10)
            try {
                repository.requestPhoneCode("51234567", "+852")
                repository.loginWithAppCode(phone, country, "123456")
                assertEquals(listOf(country + phone), protocol.loginPhones)
                assertFalse(protocol.loginSessions.single().cookies.containsKey("passport_attempt"))
                assertEquals(AccountPhones.mask(country + phone), repository.state.value.profile!!.phone)
                assertEquals(SmsDeliveryState.IDLE, repository.state.value.smsDeliveryState)
                assertEquals(1, protocol.sends)
                assertEquals(1, protocol.registerCalls)
            } finally { repository.close(); directory.deleteRecursively() }
        }
    }

    @Test fun expiredOrCanceledAttemptDoesNotBlockExplicitAppCodeIntent() = runBlocking {
        for (cancel in listOf(false, true)) {
            val directory = Files.createTempDirectory("account-fixture").toFile()
            val protocol = Protocol().apply { sendCookies = mapOf("passport_attempt" to "expired-session") }
            var now = 1_800_000_000_000L
            val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, bridge, { now }, 10)
            try {
                repository.requestPhoneCode("13800000000", "+86")
                if (cancel) repository.cancelLogin() else now += 600_001
                repository.loginWithAppCode("13800000000", "+86", "123456")
                assertTrue(repository.state.value.loggedIn)
                assertEquals(listOf("+8613800000000"), protocol.loginPhones)
                assertFalse(protocol.loginSessions.single().cookies.containsKey("passport_attempt"))
                assertEquals(1, protocol.sends)
                assertEquals(1, protocol.registerCalls)
            } finally { repository.close(); directory.deleteRecursively() }
        }
    }

    @Test fun invalidAppCodeFormDoesNotPerformNetworkAuthentication() = runBlocking {
        val directory = Files.createTempDirectory("account-fixture").toFile()
        val protocol = Protocol()
        val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, bridge, { 1_800_000_000_000 }, 10)
        try {
            for ((phone, country, code) in listOf(
                Triple("123", "+86", "123456"), Triple("13800000000", "+999", "123456"),
                Triple("13800000000", "+86", "1234\n"),
            )) {
                try { repository.loginWithAppCode(phone, country, code); fail("expected invalid form") }
                catch (error: AppException) { assertEquals(FailureKind.INVALID_INPUT, error.failure.kind) }
            }
            assertEquals(0, protocol.sends)
            assertEquals(0, protocol.registerCalls)
            assertTrue(protocol.loginPhones.isEmpty())
            assertFalse(repository.state.value.loggedIn)
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun cancellationFencesNonCooperativeLateLogin() = runBlocking {
        val directory = Files.createTempDirectory("account-fixture").toFile()
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val protocol = Protocol().apply { login = { session ->
            withContext(NonCancellable) { entered.complete(Unit); finish.await() }
            AuthReply(loginPayload, session.updated(SessionUpdate(mapOf("sessionid" to "late"))))
        } }
        val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, bridge, { 1_800_000_000_000 }, 10)
        try {
            repository.requestPhoneCode("13800000000", "+86")
            val work = launch { runCatching { repository.loginWithPhoneCode("13800000000", "+86", "123456") } }
            entered.await()
            repository.cancelLogin(); finish.complete(Unit); work.join()
            assertFalse(repository.state.value.loggedIn)
            assertEquals(LoginPhase.IDLE, repository.state.value.phase)
            assertFalse(repository.state.value.appCodeAvailable)
            assertEquals("", repository.state.value.phone)
        } finally { finish.complete(Unit); repository.close(); directory.deleteRecursively() }
    }

    @Test fun terminalMfaRejectionClearsChallengeWithoutRepeatingSms() = runBlocking {
        val directory = Files.createTempDirectory("account-fixture").toFile()
        val protocol = Protocol().apply {
            loginPayload = Json.parseToJsonElement("""{"message":"error","data":{"error_code":1100,"encrypt_uid":"fixture-encrypted","sms_code_key":"fixture-key","event_params":{"log_id":"fixture-log"},"verify_ways":[{"verify_way":"upsms","channel_mobile":"10690000","sms_content":"fixture verification"}]}}""").jsonObject
            verifyPayload = Json.parseToJsonElement("""{"message":"error","data":{"error_code":9001,"description":"长时间未操作，验证已过期"}}""").jsonObject
        }
        var now = 1_800_000_000_000L
        val repository = NativeAccountRepository(AtomicJsonStore(directory), protocol, bridge, { now }, 10)
        try {
            repository.requestPhoneCode("13800000000", "+86")
            now += 599_000
            repository.loginWithPhoneCode("13800000000", "+86", "123456")
            assertEquals(now + 600_000, repository.state.value.outgoingSms!!.safetyDeadlineMs)
            now += 5_000
            try { repository.confirmOutgoingSms(); fail("expected expiry") } catch (_: AppException) { }
            assertNull(repository.state.value.outgoingSms)
            assertEquals(LoginPhase.IDLE, repository.state.value.phase)
            assertTrue(repository.state.value.failure!!.message.contains("红果已结束"))
            try { repository.confirmOutgoingSms(); fail("expected missing challenge") } catch (_: AppException) { }
            assertEquals(1, protocol.sends)
            assertEquals(1, protocol.verifies)
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun failedCredentialCommitKeepsOldOwnerAndAdvancesFence() = runBlocking {
        val directory = Files.createTempDirectory("account-fixture").toFile()
        var reject = false
        val storage = AtomicJsonStore(directory, beforeReplace = { if (reject) throw java.io.IOException("fixture disk full") })
        val repository = NativeAccountRepository(storage, Protocol(), bridge, { 1_800_000_000_000 }, 10)
        try {
            repository.requestPhoneCode("13800000000", "+86")
            val context = repository.currentContext()
            reject = true
            try { repository.loginWithPhoneCode("13800000000", "+86", "123456"); fail("expected disk failure") } catch (_: AppException) { }
            assertFalse(repository.state.value.loggedIn)
            assertTrue(repository.currentContext().isGuest)
            assertTrue(repository.currentContext().accountRevision > context.accountRevision)
            assertNull(storage.read("account.json")["profile"])
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun playbackFlushCanReadCapturedCredentialsBeforeFenceChanges() = runBlocking {
        val directory = Files.createTempDirectory("account-fixture").toFile()
        val observed = mutableListOf<RequestContext>()
        lateinit var repository: NativeAccountRepository
        repository = NativeAccountRepository(AtomicJsonStore(directory), Protocol(), bridge, { 1_800_000_000_000 }, 10,
            beforeOwnerChange = { context ->
                withTimeout(2000) {
                    assertTrue(repository.isCurrent(context))
                    assertEquals(context, repository.snapshot(context).context)
                    observed += context
                }
            })
        try {
            repository.requestPhoneCode("13800000000", "+86")
            val guest = repository.currentContext()
            repository.loginWithPhoneCode("13800000000", "+86", "123456")
            val signedIn = repository.currentContext()
            repository.logout(signedIn)
            assertEquals(listOf(guest, signedIn), observed)
            assertFalse(repository.isCurrent(signedIn))
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun corruptDestinationNamespacePreventsIdentityCommit() = runBlocking {
        val directory = Files.createTempDirectory("account-fixture").toFile()
        val guard = object : AccountLibraryBridge {
            override suspend fun prepareOwner(ownerId: String) { if (ownerId.isNotEmpty()) throw AppException(AppFailure(FailureKind.MIGRATION, "fixture namespace invalid")) }
            override suspend fun onOwnerChanged(context: RequestContext) = Unit
            override suspend fun importGuestHistory(context: RequestContext) = GuestHistoryImport(0, 0)
            override suspend fun guestHistoryAvailability(context: RequestContext) = GuestHistoryAvailability()
        }
        val storage = AtomicJsonStore(directory)
        val repository = NativeAccountRepository(storage, Protocol(), guard, { 1_800_000_000_000 }, 10)
        try {
            repository.requestPhoneCode("13800000000", "+86")
            val context = repository.currentContext()
            try { repository.loginWithPhoneCode("13800000000", "+86", "123456"); fail("expected destination rejection") } catch (_: AppException) { }
            assertEquals(context, repository.currentContext())
            assertFalse(repository.state.value.loggedIn)
            assertNull(storage.read("account.json")["profile"])
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun cancellationDuringAtomicReplacementCannotSplitDiskAndPublishedOwner() = runBlocking {
        val directory = Files.createTempDirectory("account-fixture").toFile()
        var cancelAtCommit = false
        lateinit var work: Job
        val storage = AtomicJsonStore(directory, beforeReplace = { if (cancelAtCommit) work.cancel() })
        val repository = NativeAccountRepository(storage, Protocol(), bridge, { 1_800_000_000_000 }, 10)
        try {
            repository.requestPhoneCode("13800000000", "+86")
            cancelAtCommit = true
            work = launch(start = CoroutineStart.LAZY) { repository.loginWithPhoneCode("13800000000", "+86", "123456") }
            work.start(); work.join()
            assertTrue(repository.state.value.loggedIn)
            val persisted = AccountDisk.read(storage.read("account.json"), 1_800_000_000_000)
            assertEquals(persisted.profile!!.uid, repository.currentContext().ownerId)
            assertEquals("fixture-token", persisted.session.token)
        } finally { repository.close(); directory.deleteRecursively() }
    }

    companion object {
        private fun payload(data: String) = Json.parseToJsonElement("""{"message":"success","data":$data}""").jsonObject
    }
}
