package rocks.aston.hongguotv.core.data.account

import java.util.Base64
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.data.input.QrImages
import rocks.aston.hongguotv.core.model.AppException

class QrProtocolTest {
    @Test fun qrcodeExpiryDistinguishesMissingZeroAndPastServerClock() {
        val now = 1_800_000_000_000L
        assertEquals(now + 180_000, QrProtocol.expiry(JsonNull, now))
        assertEquals(now, QrProtocol.expiry(JsonPrimitive(0), now))
        assertEquals(now, QrProtocol.expiry(JsonPrimitive(-1), now))
        assertEquals(now + 120_000, QrProtocol.expiry(JsonPrimitive(now / 1000 - 60), now))
        assertEquals(now + 600_000, QrProtocol.expiry(JsonPrimitive(99999), now))
        assertEquals(now + 45_000, QrProtocol.expiry(JsonPrimitive(now + 45_000), now))
    }

    @Test fun redirectsRemainOnValidatedOfficialHttpsDomain() {
        assertEquals("https://hongguoduanju.com/passport/finish", QrProtocol.redirect("/passport/finish"))
        assertEquals("https://sso.hongguoduanju.com/ok", QrProtocol.redirect("https://sso.hongguoduanju.com/ok"))
        listOf("http://hongguoduanju.com/", "https://hongguoduanju.com.evil.test/", "https://evil.test/", "https://a@hongguoduanju.com/", "https://hongguoduanju.com:444/", "https://hongguoduanju.com/#secret").forEach {
            try { QrProtocol.redirect(it); fail("accepted invalid redirect") } catch (_: AppException) { }
        }
    }

    @Test fun pngQrRetainsDimensionsAndRejectsCorruptOrOversizedHeader() {
        val image = QrImages.encode("sanitized fixture")
        assertEquals(image, QrProtocol.image(image))
        assertEquals(image, QrProtocol.image(image.substringAfter(',')))
        val bytes = Base64.getDecoder().decode(image.substringAfter(','))
        bytes[16] = 127
        assertEquals("", QrProtocol.image(Base64.getEncoder().encodeToString(bytes)))
        assertEquals("", QrProtocol.image("not png"))
    }
    @Test fun outgoingSmsQrAcceptsOnlyBoundedRecipientAndServerMessage() {
        assertNotEquals("", AuthPayload.smsQr("1060000", "ONLY-FIXTURE"))
        listOf("10600\n00" to "YZ", "https://example.invalid" to "YZ", "1060000" to "", "1060000" to "YZ\nOTHER", "1060000" to "x".repeat(257)).forEach {
            assertEquals("", AuthPayload.smsQr(it.first, it.second))
        }
    }
}
