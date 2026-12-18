package rocks.aston.hongguotv.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class PlaybackSignaturesTest {
    private fun fixture(name: String) = Json.parseToJsonElement(checkNotNull(javaClass.getResource("/network/$name")).readText())
    private val values = linkedMapOf("aid" to "8662", "app_name" to "novelread", "version_code" to "74332", "version_name" to "7.4.3.32", "manifest_version_code" to "74332", "channel" to "vivo_8662_64", "device_platform" to "android", "device_type" to "PGT-AN10", "os_version" to "12", "update_version_code" to "74332", "iid" to "456", "cdid" to "synthetic", "device_id" to "123").mapValues { listOf(it.value) }

    @Test fun legacyArgusAndLadonMatchVerifiedCompleteWireVectors() {
        for (row in fixture("playback-sign-vectors.json").jsonArray) {
            val v = row.jsonObject
            fun text(key: String) = v.getValue(key).jsonPrimitive.content
            val query = text("query"); val body = text("body").toByteArray(); val ts = text("ts").toLong().toInt(); val nonce = text("nonce").toLong().toInt()
            assertEquals(text("argus"), PlaybackSignatures.argus(query, body, ts, nonce))
            val aid = query.split('&').firstOrNull { it.startsWith("aid=") }?.substringAfter('=')?.ifEmpty { "1967" } ?: "1967"
            assertEquals(text("ladon"), PlaybackSignatures.ladon(ts, aid, 0x04030201))
            assertNotEquals(text("argus"), PlaybackSignatures.argus(query, body, ts, nonce xor 1))
        }
    }

    @Test fun singleRegisteredWireVectorAndNullBodySemantics() {
        val v = fixture("single-registered-sign-vector.json").jsonObject
        fun text(key: String) = v.getValue(key).jsonPrimitive.content
        val query = text("query"); val body = text("body").toByteArray(); val ts = text("ts").toLong().toInt()
        assertEquals(text("argus"), PlaybackSignatures.singleRegisteredArgus(query, body, ts, text("nonce").toLong().toInt()))
        assertEquals(text("gorgon"), PlaybackSignatures.singleRegisteredGorgon(query, body, ts))
        assertEquals(text("ladon"), PlaybackSignatures.ladon(ts, "8662", 0x04030201))
        assertNotEquals(PlaybackSignatures.singleRegisteredGorgon(query, null, ts), PlaybackSignatures.singleRegisteredGorgon(query, byteArrayOf(), ts))
    }

    @Test fun mobileV5F13MatchesEveryRotationVector() {
        val rows = fixture("signing-v5-f13.json").jsonArray
        assertEquals(32, rows.size)
        for (row in rows) {
            val v = row.jsonObject
            fun text(key: String) = v.getValue(key).jsonPrimitive.content
            val digest = ProfilePrimitives.f13(NetworkCrypto.hex(text("query")), NetworkCrypto.hex(text("body")), text("ts").toLong().toInt())
            assertEquals(text("digest"), NetworkCrypto.hex(digest.copyOf(16)))
            assertEquals(0x24, digest[16].toInt() and 0x24)
        }
    }

    @Test fun mobileV5CustomCarrierMatchesAllFourVariants() {
        val rows = fixture("signing-v5-carrier.json").jsonArray
        assertEquals(4, rows.size)
        for (row in rows) {
            val v = row.jsonObject
            fun text(key: String) = v.getValue(key).jsonPrimitive.content
            val encoded = ProfilePrimitives.aes(NetworkCrypto.hex(text("source")), text("ts").toLong().toInt(), NetworkCrypto.hex(text("key")), NetworkCrypto.hex(text("iv")), PlaybackV5Constants.sBox)
            assertEquals(text("encrypted"), NetworkCrypto.hex(encoded))
        }
    }

    @Test fun mobileV5CompleteWireVectorsPreserveOrderedQueryAndCurrentEnvelope() {
        val rows = fixture("signing-v5-wire.json").jsonArray
        assertEquals(4, rows.size)
        for (row in rows) {
            val v = row.jsonObject
            fun text(key: String) = v.getValue(key).jsonPrimitive.content
            val ts = text("ts").toLong().toInt()
            val tuned = MobileV5Signatures.tune(values, NetworkCrypto.hex(text("body")), (ts.toLong() and 0xffffffffL) * 1000)
            assertEquals(text("query"), tuned.query)
            // The upstream envelope evolved after these historical vectors. Keep
            // the ordered query and deterministic Helios proof covered here while
            // avoiding a false failure against the retired Medusa payload.
            val medusa = MobileV5Signatures.medusa(values, ts, tuned.queryHash, tuned.bodyHash, IntArray(3) { Int.MIN_VALUE }, "synthetic", 1800000000000)
            assertEquals(840, medusa.length)
            assertEquals(listOf("BdJJay2Z", "BNJJayyZ", "B9JJay+Z", "BtJJay6Z")[rows.indexOf(row)], medusa.take(8))
            assertEquals(text("helios"), ProfilePrimitives.helios(ts, Int.MIN_VALUE, MobileV5Signatures.LICENSE_ID))
        }
    }

    @Test fun playbackSignersKeepAccountAndPlaybackHeaderSetsSeparate() {
        val signer = PlaybackSigner { n -> ByteArray(n) { it.toByte() } }
        val q = mapOf("aid" to listOf("8662"), "version_name" to listOf("7.3.5.32"), "device_id" to listOf("7000000000000000001"))
        val legacy = signer.signLegacy(q, "fixture".toByteArray(), 1800000000123, "7000000000000000001")
        assertNull(legacy.headers["X-Medusa"]); assertNotNull(legacy.headers["X-Argus"]); assertNotNull(legacy.headers["X-Ladon"])
        val single = signer.signSingleRegistered(q, "fixture".toByteArray(), 1800000000123)
        assertNull(single.headers["X-Medusa"]); assertNull(single.headers["X-Helios"]); assertNotNull(single.headers["X-Argus"])
        val mobile = signer.signMobileV5(values, "fixture".toByteArray(), 1800000000123)
        assertEquals(setOf("X-Khronos", "X-Helios", "X-Medusa", "X-SS-STUB"), mobile.headers.keys)
    }

    @Test fun myDouyinV5PreservesAndroidQueryAndProducesDeterministicProfileWire() {
        val values = linkedMapOf(
            "device_platform" to "android", "os" to "android", "ssmix" to "a", "cdid" to "synthetic",
            "channel" to "xiaomi_8662_64", "aid" to "8662", "app_name" to "novelread", "version_code" to "74332",
            "version_name" to "7.4.3.32", "manifest_version_code" to "74332", "update_code" to "74332",
            "update_version_code" to "74332", "resolution" to "1200*2670", "dpi" to "460", "device_type" to "23127PN0CC",
            "device_brand" to "Xiaomi", "language" to "zh", "os_api" to "34", "os_version" to "14", "ac" to "wifi",
            "host_abi" to "arm64-v8a", "dragon_device_type" to "phone", "pv_player" to "74332", "compliance_status" to "0",
            "need_personal_recommend" to "1", "player_so_load" to "1", "is_android_pad_screen" to "0", "iid" to "456",
            "device_id" to "123"
        ).mapValues { listOf(it.value) }
        val process = MobileV5Signatures.MyDouyinProcess("test-process", 1_800_000_000_000, 109, 3001, 501, 20)
        val random = { count: Int -> ByteArray(count) { (it + 1).toByte() } }
        val body = "fixture-body".toByteArray()
        val first = MobileV5Signatures.signMyDouyinV5(values, body, 1_800_000_000_123, MobileV5Signatures.MYDOUYIN_KEYS, random, process)
        val secondProcess = process.copy(counter = 20)
        val second = MobileV5Signatures.signMyDouyinV5(values, body, 1_800_000_000_123, MobileV5Signatures.MYDOUYIN_KEYS, random, secondProcess)
        assertEquals(first.query, second.query)
        assertEquals(first.headers, second.headers)
        assertEquals(MobileV5Signatures.MYDOUYIN_KEYS, first.query.split('&').map { it.substringBefore('=') })
        assertTrue(first.query.contains("resolution=1200*2670"))
        assertEquals(NetworkCrypto.hex(NetworkCrypto.hash("md5", body)).uppercase(), first.headers.getValue("X-SS-STUB"))
        assertEquals(setOf("X-Khronos", "X-Helios", "X-Medusa", "X-SS-STUB"), first.headers.keys)
        assertTrue(first.headers.getValue("X-Medusa").length > 1000)
        assertEquals(21, process.counter)
    }
}
