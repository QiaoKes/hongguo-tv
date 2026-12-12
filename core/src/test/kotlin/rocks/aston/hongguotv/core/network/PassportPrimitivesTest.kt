package rocks.aston.hongguotv.core.network

import java.net.URLDecoder
import java.util.Base64
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class PassportPrimitivesTest {
    private fun fixture(name: String) = Json.parseToJsonElement(checkNotNull(javaClass.getResource("/network/$name")).readText()).jsonObject

    @Test fun fullPassportMatchesIndependentGoWireVectors() {
        val v = fixture("passport-vectors.json")
        fun text(key: String) = v.getValue(key).jsonPrimitive.content
        val query = text("query"); val body = text("body").toByteArray(); val ts = text("ts").toLong().toInt()
        val branch = PassportPrimitives.branch(query, body, ts)
        assertEquals(text("iv").toLong().toInt(), branch.iv)
        assertEquals(text("sm3"), NetworkCrypto.hex(branch.queryHash))
        val f13 = PassportPrimitives.f13(branch.iv, ts, branch.queryHash, branch.bodyHash)
        assertEquals(text("f13"), NetworkCrypto.hex(f13))
        assertEquals(text("proto"), NetworkCrypto.hex(PassportPrimitives.proto(query, ts, 0x12345678, "7000000000000000001", branch.queryHash, branch.bodyHash, f13)))
        assertEquals(text("helios"), PassportPrimitives.helios(ts, 0x12345678))
        assertEquals(text("gorgon"), PassportPrimitives.gorgon(query, body, ts, 0x4567))
        v.getValue("aes_v3").jsonArray.forEachIndexed { i, expected -> assertEquals("AESV3 branch $i", expected.jsonPrimitive.content, NetworkCrypto.hex(PassportPrimitives.aesV3(ByteArray(256) { it.toByte() }, ts + i))) }
        assertEquals(text("medusa"), PassportPrimitives.medusa(query, ts, 0x12345678, 0x87654321.toInt(), 0x33445566, "7000000000000000001", branch))
    }

    @Test fun internationalModeUsesStandardRc4AndPerRequestHeaderSelection() {
        fixture("passport-international-v124.json").getValue("vectors").jsonArray.forEach { value ->
            val v = value.jsonObject
            fun text(key: String) = v.getValue(key).jsonPrimitive.content
            val query = text("query"); val body = text("body").toByteArray(); val ts = text("ts").toLong().toInt(); val nonce = text("nonce").toInt()
            assertEquals(text("gorgon"), PassportPrimitives.gorgon(query, body, ts, nonce, true))
            val q = query.split('&').map { it.split('=', limit = 2) }.groupBy({ URLDecoder.decode(it[0], "UTF-8") }, { URLDecoder.decode(it.getOrElse(1) { "" }, "UTF-8") })
            val signer = PassportSigner { n -> ByteArray(n) { it.toByte() } }
            val signed = signer.sign(q, body, (ts.toLong() and 0xffffffffL) * 1000 + 123, "7000000000000000001", international = true)
            assertEquals(text("argus"), signed.headers["X-Argus"])
            assertEquals(text("ladon"), signed.headers["X-Ladon"])
            assertNull(signed.headers["X-Medusa"])
            if (body.isEmpty()) assertNull(signed.headers["X-SS-STUB"])
            else assertEquals(NetworkCrypto.hex(NetworkCrypto.hash("md5", body)).uppercase(Locale.ROOT), signed.headers["X-SS-STUB"])
            assertEquals(PassportPrimitives.gorgon(signed.query, body, ts, 256, true), signed.headers["X-Gorgon"])
            val mainland = signer.sign(q, body, (ts.toLong() and 0xffffffffL) * 1000 + 123, "7000000000000000001")
            assertNotNull(mainland.headers["X-Medusa"])
            assertNull(mainland.headers["X-Argus"])
            assertNull(mainland.headers["X-Ladon"])
        }
    }

    @Test fun primitivesPreserveUnicodeBytesAndQueryEscaping() {
        assertEquals("66c7f0f462eeedd9d1f2d46bdc10e4e24167c4875cf2f7a2297da02b8f4ba8e0", NetworkCrypto.hex(NetworkCrypto.hash("sm3", "abc".toByteArray())))
        assertEquals("a=%2B%2A~+%E4%B8%AD&b=first&b=second", WireEncoding.query(mapOf("b" to listOf("first", "second"), "a" to listOf("+*~ 中"))))
        assertEquals("353437363130", WireEncoding.passportXor("012345"))
        val signed = PassportSigner { n -> ByteArray(n) { (255 - it).toByte() } }.sign(mapOf("q" to listOf("中文 + &")), byteArrayOf(), 1791290000123, "7000000000000000001")
        assertNull(signed.headers["X-SS-STUB"])
        assertTrue(signed.query.contains("q=%E4%B8%AD%E6%96%87+%2B+%26"))
    }
}
