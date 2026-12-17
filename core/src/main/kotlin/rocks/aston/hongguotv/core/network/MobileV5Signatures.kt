// SPDX-License-Identifier: GPL-3.0-only
// Native port of playback_v5_sign.go; N3urda/hongguoTV 18c37c2 / drpys 22261ad.
package rocks.aston.hongguotv.core.network

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.Locale

/** Immutable mobile fallback profile, independent of downloaded repair profiles and account state. */
object MobileV5Signatures {
    const val LICENSE_ID = "646637794"
    val DEFAULT_KEYS: List<String> = listOf("aid", "app_name", "version_code", "version_name", "manifest_version_code", "channel", "device_platform", "device_type", "os_version", "update_version_code", "iid", "cdid", "device_id", "_rticket")
    data class TunedQuery(val query: String, val queryHash: ByteArray, val bodyHash: ByteArray)
    private data class Process(val nonce: String, val startedMs: Long)
    private val process: Process by lazy { Process(Base64.getUrlEncoder().withoutPadding().encodeToString(NetworkCrypto.random(18)), System.currentTimeMillis()) }

    fun tune(values: Map<String, List<String>>, body: ByteArray?, stampMs: Long, keys: List<String> = DEFAULT_KEYS): TunedQuery {
        repeat(1024) { offset ->
            val query = keys.joinToString("&") { key ->
                val value = if (key == "_rticket") (stampMs + offset).toString() else values[key]?.firstOrNull().orEmpty()
                "$key=${WireEncoding.escape(value).replace("+", "%20") }"
            }
            val branch = PassportPrimitives.branch(query, body ?: byteArrayOf(), (stampMs / 1000).toInt())
            if (branch.iv and 15 == 12) return TunedQuery(query, branch.queryHash, branch.bodyHash)
        }
        throw NetworkException(NetworkFailure.SIGNATURE, "V5_SIGNATURE_BRANCH")
    }

    fun medusa(values: Map<String, List<String>>, ts: Int, queryHash: ByteArray, bodyHash: ByteArray, nonces: IntArray, processNonce: String, processStartedMs: Long): String {
        require(nonces.size == 3 && queryHash.size == 32 && bodyHash.size == 16)
        fun value(key: String) = values[key]?.firstOrNull().orEmpty()
        val f13 = ProfilePrimitives.f13(queryHash, bodyHash, ts)
        val brand = value("device_brand").ifEmpty { "HONOR" }
        val type = value("device_type")
        val launch = 100 + (processStartedMs % 21).toInt()
        val pid = 10001 + (processStartedMs % 2000).toInt()
        val device = Proto().apply {
            sint(1, 1); sint(2, 2); text(3, "8662"); text(4, value("device_id")); text(5, processNonce); text(6, "!noperm!")
            sint(7, -888888); sint(8, -888888); sint(9, 3); sint(10, -888888); text(11, "!notset!")
            text(12, "Asia/Shanghai,8"); text(13, "zh_CN"); sint(14, 4)
            for (field in 16..21) float(field, 0f)
            text(22, value("os_version")); sint(23, 41); sint(24, 36)
            sint(25, processStartedMs); sint(26, processStartedMs); sint(27, processStartedMs); sint(28, processStartedMs + 1)
            sint(29, -1); text(30, type); text(31, brand); text(32, type); text(33, type); text(34, brand); text(35, brand); text(36, brand); sint(38, 31)
        }
        val env = Proto().apply {
            sint(1, launch.toLong()); sint(2, 247235599L); sint(3, 247235596L); sint(5, 7L); text(6, "v04.10.03.04-bugfix"); sint(7, pid.toLong())
            text(8, value("channel")); blob(12, device.bytes()); blob(13, Proto().apply { sint(1, ts.toLong()); sint(2, -2L); sint(4, 200L) }.bytes()); text(14, value("version_name"))
        }
        val count = Proto().apply { sint(1, 305); sint(2, 4); sint(3, 694367); sint(5, 1621072674) }
        val message = Proto().apply {
            blob(1, PlaybackV5Constants.magic); sint(2, 5); sint(3, nonces[0].toLong() and 0xffffffffL); text(4, "8662"); text(5, value("device_id")); text(6, LICENSE_ID); text(7, value("version_name")); text(8, "v04.10.03-ml-android"); sint(9, 0x040a0300); blob(10, ByteArray(8)); sint(12, ts.toLong() and 0xffffffffL); blob(13, f13); blob(14, queryHash.copyOf(6)); blob(15, count.bytes()); text(16, processNonce); sint(17, ts.toLong() and 0xffffffffL); text(20, "none"); sint(21, 369); blob(23, env.bytes()); text(24, """{"cmr":16777216,"cmr2":16777216,"un_h":11,"vpn":0,"kd":0,"dyn":"","do":1,"tk":true}""")
        }.bytes()
        val signKey = PlaybackV5Constants.key
        val key = NetworkCrypto.hash("sm3", signKey + PassportPrimitives.le(nonces[1]) + signKey)
        val high = (nonces[1] ushr 16) and 255
        val seed = PassportPrimitives.le((((high shl 11) or (nonces[1] ushr 24)) xor (high ushr 5) xor high).inv())
        val p = (ByteArray(8) + PassportPrimitives.xmXor(message, key)).reversedArray()
        for (i in p.indices) p[i] = (p[i].toInt() xor seed[i.inv() and 3].toInt()).toByte()
        val check = 0x18000001 or (((queryHash[0].toInt() and 63)) shl 14) or ((f13[0].toInt() and 63) shl 8)
        val packed = byteArrayOf(-54) + PassportPrimitives.le(nonces[2]) + PassportPrimitives.le(check) + p + PassportPrimitives.le(nonces[1]).copyOfRange(2, 4)
        val encrypted = ProfilePrimitives.aes(packed, ts, NetworkCrypto.hash("md5", signKey.copyOfRange(0, 16)), NetworkCrypto.hash("md5", signKey.copyOfRange(16, 32)), PlaybackV5Constants.sBox)
        val header = PassportPrimitives.le(5) + PlaybackV5Constants.magic
        val timestamp = PassportPrimitives.le(ts)
        for (i in header.indices) header[i] = (header[i].toInt() xor timestamp[i and 3].toInt()).toByte()
        return Base64.getEncoder().encodeToString(header + PassportPrimitives.le(nonces[1]).copyOf(2) + byteArrayOf(0, 1) + encrypted)
    }

    fun sign(values: Map<String, List<String>>, body: ByteArray?, stampMs: Long, keys: List<String> = DEFAULT_KEYS, random: (Int) -> ByteArray = NetworkCrypto::random): PassportSigner.SignedRequest {
        val tuned = tune(values, body, stampMs, keys)
        val bytes = random(16).also { require(it.size == 16) }
        val n = IntArray(4) { ByteBuffer.wrap(bytes, it * 4, 4).order(ByteOrder.LITTLE_ENDIAN).int }
        val ts = (stampMs / 1000).toInt()
        return PassportSigner.SignedRequest(tuned.query, mapOf("X-Khronos" to Integer.toUnsignedString(ts), "X-Helios" to ProfilePrimitives.helios(ts, n[3], LICENSE_ID), "X-Medusa" to medusa(values, ts, tuned.queryHash, tuned.bodyHash, n.copyOf(3), process.nonce, process.startedMs), "X-SS-STUB" to NetworkCrypto.hex(tuned.bodyHash).uppercase(Locale.ROOT)))
    }

    private class Proto {
        private val out = ByteArrayOutputStream()
        private fun varint(input: Long) { var n = input; while (n and -128L != 0L) { out.write((n.toInt() and 127) or 128); n = n ushr 7 }; out.write(n.toInt()) }
        fun sint(field: Int, n: Long) { varint((field shl 3).toLong()); varint((n shl 1) xor (n shr 63)) }
        fun float(field: Int, n: Float) { varint(((field shl 3) or 5).toLong()); out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(n).array()) }
        fun blob(field: Int, bytes: ByteArray) { if (bytes.isEmpty()) return; varint(((field shl 3) or 2).toLong()); varint(bytes.size.toLong()); out.write(bytes) }
        fun text(field: Int, text: String) = blob(field, text.toByteArray())
        fun bytes() = out.toByteArray()
    }
}
