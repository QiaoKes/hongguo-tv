package rocks.aston.hongguotv.core.network

import org.junit.Assert.*
import org.junit.Test

class NetworkCryptoTest {
    @Test fun standardAesCtrAndCbcVectors() {
        val key = NetworkCrypto.hex("2b7e151628aed2a6abf7158809cf4f3c")
        val plain = NetworkCrypto.hex("6bc1bee22e409f96e93d7e117393172a")
        val iv = NetworkCrypto.hex("000102030405060708090a0b0c0d0e0f")
        assertEquals("7649abac8119b246cee98e9b12e9197d", NetworkCrypto.hex(NetworkCrypto.cipher("aes-128-cbc", key, iv, plain, false, false)))
        val counter = NetworkCrypto.hex("f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff")
        val encoded = NetworkCrypto.cipher("aes-128-ctr", key, counter, plain, false, false)
        assertEquals("874d6191b620e3261bef6864990db6ce", NetworkCrypto.hex(encoded))
        assertArrayEquals(plain, NetworkCrypto.cipher("aes-128-ctr", key, counter, encoded, true, false))
        assertArrayEquals(encoded, NetworkCrypto.cipher("aes-128-ctr", key, counter, plain, false, true))
    }

    @Test fun gzipLevelsRoundTripAndDecompressionIsBounded() {
        val bytes = "洪荒之力".repeat(2000).toByteArray()
        for (level in -2..9) assertArrayEquals(bytes, NetworkCrypto.gunzip(NetworkCrypto.gzip(bytes, level), bytes.size))
        try { NetworkCrypto.gunzip(NetworkCrypto.gzip(bytes), bytes.size - 1); fail("limit was ignored") } catch (_: IllegalArgumentException) { }
    }

    @Test fun ttEncryptAuthenticatesCompressedPayloadAndRejectsTampering() {
        val plain = """{"device_id":9007199254740993123,"install_id_str":"9007199254740993999"}""".toByteArray()
        val encoded = PassportDeviceCrypto.encrypt(plain, ByteArray(32) { it.toByte() })
        assertTrue(PassportDeviceCrypto.isEncrypted(encoded))
        assertArrayEquals(plain, PassportDeviceCrypto.decrypt(encoded))
        encoded[encoded.lastIndex - 20] = (encoded[encoded.lastIndex - 20].toInt() xor 1).toByte()
        try { PassportDeviceCrypto.decrypt(encoded); fail("tampered payload accepted") } catch (e: NetworkException) { assertEquals(NetworkFailure.SCHEMA, e.kind) }
        for (bad in listOf(byteArrayOf(), ByteArray(118), encoded.copyOf(encoded.size - 1))) {
            try { PassportDeviceCrypto.decrypt(bad); fail("bad length/header accepted") } catch (_: NetworkException) { }
        }
    }

    @Test fun ttDecryptMatchesIndependentOpenSslFixture() {
        val fixture = kotlinx.serialization.json.Json.parseToJsonElement(checkNotNull(javaClass.getResource("/network/passport-device-vector.json")).readText()) as kotlinx.serialization.json.JsonObject
        val plain = (fixture.getValue("plain") as kotlinx.serialization.json.JsonPrimitive).content
        val ciphertext = (fixture.getValue("ciphertext") as kotlinx.serialization.json.JsonPrimitive).content
        val seed = (fixture.getValue("seed") as kotlinx.serialization.json.JsonPrimitive).content
        val derived = (fixture.getValue("derived_key") as kotlinx.serialization.json.JsonPrimitive).content
        assertEquals(derived, NetworkCrypto.hex(PassportDeviceCrypto.deriveKey(NetworkCrypto.hex(seed))))
        assertEquals(plain, PassportDeviceCrypto.decrypt(java.util.Base64.getDecoder().decode(ciphertext)).toString(Charsets.UTF_8))
    }
}
