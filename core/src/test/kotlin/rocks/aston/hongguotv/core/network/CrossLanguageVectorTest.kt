package rocks.aston.hongguotv.core.network

import org.junit.Test
import org.junit.Assert.assertEquals

class CrossLanguageVectorTest {
    @Test fun gzipAndMyDouyinWireMatchReferenceVector() {
        val gz = NetworkCrypto.gzip("fixture-body".toByteArray())
        assertEquals("1f8b08000000000000134bcbac28292d4ad54dca4fa904008b0f31db0c000000", gz.joinToString("") { "%02x".format(it) })
        assertEquals("0dd3241bef1afc0d0604bb4a0daa8cc5", NetworkCrypto.hex(NetworkCrypto.hash("md5", gz)))
        val values = linkedMapOf(
            "device_platform" to "android", "os" to "android", "ssmix" to "a", "cdid" to "synthetic",
            "channel" to "xiaomi_8662_64", "aid" to "8662", "app_name" to "novelread", "version_code" to "74332",
            "version_name" to "7.4.3.32", "manifest_version_code" to "74332", "update_version_code" to "74332",
            "resolution" to "1200*2670", "dpi" to "460", "device_type" to "23127PN0CC", "device_brand" to "Xiaomi",
            "language" to "zh", "os_api" to "34", "os_version" to "14", "ac" to "wifi", "host_abi" to "arm64-v8a",
            "dragon_device_type" to "phone", "pv_player" to "74332", "compliance_status" to "0", "need_personal_recommend" to "1",
            "player_so_load" to "1", "is_android_pad_screen" to "0", "iid" to "456", "device_id" to "123"
        ).mapValues { listOf(it.value) }
        val process = MobileV5Signatures.MyDouyinProcess(
            "AQEBAQEBAQEBAQEBAQEBAQ", 1_800_000_000_123, 100 + (0x01010101 % 21),
            3000 + (0x01010101 % 25000), 500 + (0x01010101 % 700), 20 + (0x01010101 % 100)
        )
        val signed = MobileV5Signatures.signMyDouyinV5(
            values, "fixture-body".toByteArray(), 1_800_000_000_123,
            MobileV5Signatures.MYDOUYIN_KEYS, { ByteArray(it) { 1 } }, process
        )
        assertEquals("AQEBAbdr8wBXNswELRZoSX7RGbpWd1OirYU+bjsRUhGkYWUa", signed.headers["X-Helios"])
        assertEquals("7434129572A1E28EADBE214DC93EB72C", signed.headers["X-SS-STUB"])
        assertEquals(1068, signed.headers["X-Medusa"]!!.length)
        assertEquals("6b79cfe62eb0fc18df6596c3860789f4f699cc32b35af88ff6b3ace2202a3786", NetworkCrypto.hex(NetworkCrypto.hash("sha256", signed.headers.getValue("X-Medusa").toByteArray())))
    }
}
