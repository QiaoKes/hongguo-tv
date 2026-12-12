package rocks.aston.hongguotv.core.data.account

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.AppException
import rocks.aston.hongguotv.core.model.LoginMethod

class AccountDiskTest {
    private val saved = Json.parseToJsonElement("""{"version":1,"session":{"device_id":"7000000000000000001","install_id":"7000000000000000002","cookies":{"sessionid":"fixture-session","install_id":"7000000000000000002"},"token":"fixture-token","registered":true,"device":{"cdid":"fixture-cdid","clientudid":"fixture-client","openudid":"0123456789abcdef","created":1800000000000}},"profile":{"uid":"1234567890123456789","name":"原有用户","avatar":"https://example.invalid/avatar","phone":"138****0000"},"login_method":"qr"}""").jsonObject

    @Test fun versionOneUpgradePreservesExactCredentialIdentityAndMaskedProfile() {
        val decoded = AccountDisk.read(saved, 1_900_000_000_000)
        assertEquals("7000000000000000001", decoded.session.deviceId)
        assertEquals("7000000000000000002", decoded.session.installId)
        assertEquals("fixture-token", decoded.session.token)
        assertEquals("fixture-session", decoded.session.cookies["sessionid"])
        assertEquals("fixture-cdid", decoded.session.device!!.cdid)
        assertEquals(1_800_000_000_000L, decoded.session.device!!.createdAtMs)
        assertEquals("1234567890123456789", decoded.profile!!.uid)
        assertEquals("138****0000", decoded.profile!!.phone)
        assertEquals(LoginMethod.QR_CODE, decoded.method)
        assertEquals(saved, decoded.json())
    }

    @Test fun malformedOrUnsupportedAccountDoesNotBecomeGuest() {
        val malformed = listOf(
            JsonObject(saved + ("version" to JsonPrimitive(2))),
            JsonObject(saved + ("session" to JsonNull)),
            JsonObject(saved + ("profile" to buildJsonObject { put("uid", "../another-account"); put("name", "test") })),
            JsonObject(saved + ("profile" to buildJsonObject { put("uid", 1234567890123456789L); put("name", "test") })),
        )
        malformed.forEach { value ->
            try { AccountDisk.read(value, 1_900_000_000_000); fail("accepted invalid account") } catch (_: AppException) { }
        }
    }

    @Test fun olderSessionWithoutDeviceKeepsRegisteredIdsAndCredentials() {
        val session = saved["session"]!!.jsonObject
        val older = JsonObject(saved + ("session" to JsonObject(session - "device" - "registered")))
        val decoded = AccountDisk.read(older, 1_900_000_000_000)
        assertEquals("7000000000000000001", decoded.session.device!!.deviceId)
        assertEquals("fixture-session", decoded.session.cookies["sessionid"])
        assertEquals("fixture-token", decoded.session.token)
        assertFalse(decoded.session.registered)
    }
}
