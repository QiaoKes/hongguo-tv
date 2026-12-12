package rocks.aston.hongguotv.core.network

import java.security.MessageDigest
import rocks.aston.hongguotv.core.model.PassportDevice
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object PassportDeviceCrypto {
    private val prefix = byteArrayOf(0x74, 0x63, 5, 0x10, 0, 0)
    private val salt = NetworkCrypto.hex("4dd4c2e6b83162090e52b3c7a6733ba41cb2462b829ab58a196b39db57177524f49baf7f08e8d68d26a72e37c1a95a2f1f05a51892aef2949732b62a38aadd58")
    fun deriveKey(seed: ByteArray): ByteArray = NetworkCrypto.hash("sha512", NetworkCrypto.hash("sha512", seed) + salt)

    fun encrypt(plain: ByteArray, seed: ByteArray = NetworkCrypto.random(32)): ByteArray {
        require(seed.size == 32)
        val compressed = NetworkCrypto.gzip(plain, 9)
        byteArrayOf(31, -117, 8, 0, 0, 0, 0, 0, 0, 0).copyInto(compressed)
        val key = deriveKey(seed)
        val encrypted = NetworkCrypto.cipher("aes-128-cbc", key.copyOfRange(0, 16), key.copyOfRange(16, 32), NetworkCrypto.hash("sha512", compressed) + compressed, decrypt = false, padding = true)
        return prefix + seed + encrypted
    }

    fun decrypt(bytes: ByteArray): ByteArray {
        if (bytes.size < 118 || !bytes.copyOf(6).contentEquals(prefix) || (bytes.size - 38) % 16 != 0) invalid()
        val key = deriveKey(bytes.copyOfRange(6, 38))
        val plain = try { NetworkCrypto.cipher("aes-128-cbc", key.copyOfRange(0, 16), key.copyOfRange(16, 32), bytes.copyOfRange(38, bytes.size), decrypt = true, padding = true) } catch (_: Exception) { invalid() }
        if (plain.size < 64 || !MessageDigest.isEqual(plain.copyOf(64), NetworkCrypto.hash("sha512", plain.copyOfRange(64, plain.size)))) invalid()
        return try { NetworkCrypto.gunzip(plain.copyOfRange(64, plain.size), 4 * 1024 * 1024) } catch (_: Exception) { invalid() }
    }

    fun isEncrypted(bytes: ByteArray): Boolean = bytes.size >= prefix.size && bytes.copyOf(prefix.size).contentEquals(prefix)
    private fun invalid(): Nothing = throw NetworkException(NetworkFailure.SCHEMA, "DEVICE_ENCRYPTED_RESPONSE_INVALID")

    fun newDevice(stampMs: Long = System.currentTimeMillis()): PassportDevice = PassportDevice("", "", uuid(), uuid(), NetworkCrypto.hex(NetworkCrypto.random(8)), stampMs)
    fun randomId(): String {
        val value = java.nio.ByteBuffer.wrap(NetworkCrypto.random(8)).order(java.nio.ByteOrder.BIG_ENDIAN).long
        return (java.lang.Long.remainderUnsigned(value, 8000000000000000000L) + 1000000000000000000L).toString()
    }
    private fun uuid(): String {
        val bytes = NetworkCrypto.random(16)
        bytes[6] = ((bytes[6].toInt() and 15) or 64).toByte()
        bytes[8] = ((bytes[8].toInt() and 63) or 128).toByte()
        val h = NetworkCrypto.hex(bytes)
        return "${h.take(8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20)}"
    }

    fun payload(device: PassportDevice, stampMs: Long): ByteArray {
        val header = buildJsonObject {
            put("aid", 8662); put("access", "wifi"); put("app_version", "7.3.5.32"); put("app_version_minor", ""); put("channel", "update_64")
            put("device_brand", "Redmi"); put("device_manufacturer", "Redmi"); put("device_model", "25053RT47C"); put("device_category", "phone"); put("device_platform", "android")
            put("os", "Android"); put("os_api", 36); put("os_version", "16"); put("density_dpi", 520); put("display_density", "xxxhdpi"); put("resolution", "2772x1280")
            put("language", "zh"); put("timezone", 8); put("tz_name", "Asia/Shanghai"); put("tz_offset", 28800); put("region", "CN"); put("package", "com.phoenix.read")
            put("version_code", 73532); put("manifest_version_code", 73532); put("update_version_code", 73532); put("apk_first_install_time", device.createdAtMs)
            put("cdid", device.cdid); put("clientudid", device.clientUdid); put("openudid", device.openUdid); put("cpu_abi", "arm64-v8a"); put("display_name", "红果短剧")
            put("sdk_version", "3.7.2"); put("sdk_target_version", 29); put("sdk_flavor", "china"); put("guest_mode", 0); put("is_system_app", 0); put("not_request_sender", 0); put("oaid_may_support", true)
            put("ipv6_list", buildJsonArray {}); put("sim_serial_number", buildJsonArray {})
            put("custom", buildJsonObject { put("is_android_fold", 0); put("filter_warn", 0); put("web_ua", ""); put("is_android_pad", 0); put("client_ipv4", "") })
        }
        return buildJsonObject { put("magic_tag", "ss_app_log"); put("header", header); put("_gen_time", stampMs) }.toString().toByteArray()
    }
}
