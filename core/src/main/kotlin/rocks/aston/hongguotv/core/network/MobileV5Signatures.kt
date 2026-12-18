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
    /** Query order used by the MyDouyin Android V5 profile. */
    val MYDOUYIN_KEYS: List<String> = listOf(
        "device_platform", "os", "ssmix", "_rticket", "cdid", "channel", "aid", "app_name",
        "version_code", "version_name", "manifest_version_code", "update_version_code", "resolution",
        "dpi", "device_type", "device_brand", "language", "os_api", "os_version", "ac", "host_abi",
        "dragon_device_type", "pv_player", "compliance_status", "need_personal_recommend", "player_so_load",
        "is_android_pad_screen", "iid", "device_id"
    )
    data class TunedQuery(val query: String, val queryHash: ByteArray, val bodyHash: ByteArray)
    private data class Process(val nonce: String, val startedMs: Long)
    private val process: Process by lazy { Process(Base64.getUrlEncoder().withoutPadding().encodeToString(NetworkCrypto.random(18)), System.currentTimeMillis()) }

    /** Mutable process values mirrored by the MyDouyin profile. */
    internal data class MyDouyinProcess(
        val nonce: String,
        val startedMs: Long,
        val launch: Int,
        val pid: Int,
        val ppid: Int,
        var counter: Int
    )

    private val myDouyinProcess: MyDouyinProcess by lazy {
        fun randomUInt32(): Long = ByteBuffer.wrap(NetworkCrypto.random(4)).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
        MyDouyinProcess(
            nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(NetworkCrypto.random(18)),
            startedMs = System.currentTimeMillis(),
            launch = 100 + (randomUInt32() % 21).toInt(),
            pid = 3000 + (randomUInt32() % 25000).toInt(),
            ppid = 500 + (randomUInt32() % 700).toInt(),
            counter = 20 + (randomUInt32() % 100).toInt()
        )
    }

    fun tune(values: Map<String, List<String>>, body: ByteArray?, stampMs: Long, keys: List<String> = DEFAULT_KEYS): TunedQuery {
        return tuneInternal(values, body, stampMs, keys, preserveStar = false)
    }

    /** MyDouyin keeps `*` literal while signing the exact Android query. */
    fun tuneMyDouyin(values: Map<String, List<String>>, body: ByteArray?, stampMs: Long, keys: List<String> = MYDOUYIN_KEYS): TunedQuery {
        return tuneInternal(values, body, stampMs, keys, preserveStar = true)
    }

    private fun tuneInternal(values: Map<String, List<String>>, body: ByteArray?, stampMs: Long, keys: List<String>, preserveStar: Boolean): TunedQuery {
        repeat(1024) { offset ->
            val query = keys.joinToString("&") { key ->
                val value = if (key == "_rticket") (stampMs + offset).toString() else values[key]?.firstOrNull().orEmpty()
                val escaped = WireEncoding.escape(value).replace("+", "%20")
                "$key=${if (preserveStar) escaped.replace("%2A", "*") else escaped}"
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

    /** MyDouyin's v04.10.03 profile with its real-device envelope and message layout. */
    fun signMyDouyinV5(
        values: Map<String, List<String>>,
        body: ByteArray?,
        stampMs: Long,
        keys: List<String> = MYDOUYIN_KEYS,
        random: (Int) -> ByteArray = NetworkCrypto::random
    ): PassportSigner.SignedRequest = synchronized(myDouyinProcess) {
        signMyDouyinV5(values, body, stampMs, keys, random, myDouyinProcess)
    }

    /** Deterministic process injection for wire tests. The supplied process is mutated only by its counter. */
    internal fun signMyDouyinV5(
        values: Map<String, List<String>>,
        body: ByteArray?,
        stampMs: Long,
        keys: List<String>,
        random: (Int) -> ByteArray,
        process: MyDouyinProcess
    ): PassportSigner.SignedRequest {
        val tuned = tuneMyDouyin(values, body, stampMs, keys)
        val bytes = random(16).also { require(it.size == 16) }
        val n = IntArray(4) { ByteBuffer.wrap(bytes, it * 4, 4).order(ByteOrder.LITTLE_ENDIAN).int }
        val ts = (stampMs / 1000).toInt()
        val masked = intArrayOf(n[0] and Int.MAX_VALUE, n[1] and Int.MAX_VALUE, n[2] and Int.MAX_VALUE, n[3])
        val stub = if (body?.isNotEmpty() == true) NetworkCrypto.hash("md5", body) else tuned.bodyHash
        return PassportSigner.SignedRequest(
            tuned.query,
            mapOf(
                "X-Khronos" to Integer.toUnsignedString(ts),
                "X-Helios" to ProfilePrimitives.helios(ts, n[3], LICENSE_ID),
                "X-Medusa" to myDouyinMedusa(values, ts, tuned.queryHash, tuned.bodyHash, masked, process),
                "X-SS-STUB" to NetworkCrypto.hex(stub).uppercase(Locale.ROOT)
            )
        )
    }

    private fun myDouyinMedusa(
        values: Map<String, List<String>>,
        ts: Int,
        queryHash: ByteArray,
        bodyHash: ByteArray,
        nonces: IntArray,
        process: MyDouyinProcess
    ): String {
        require(nonces.size == 4 && queryHash.size == 32 && bodyHash.size == 16)
        val f13 = ProfilePrimitives.f13(queryHash, bodyHash, ts)
        val message = myDouyinProto(values, ts, nonces[0], queryHash, f13, process)
        val signKey = PlaybackV5Constants.key
        val key = NetworkCrypto.hash("sm3", signKey + PassportPrimitives.le(nonces[1]) + signKey)
        val high = (nonces[1] ushr 16) and 255
        val seed = PassportPrimitives.le((((high shl 11) or (nonces[1] ushr 24)) xor (high ushr 5) xor high).inv())
        val transformed = (ByteArray(8) + PassportPrimitives.xmXor(message, key)).reversedArray()
        for (i in transformed.indices) transformed[i] = (transformed[i].toInt() xor seed[i.inv() and 3].toInt()).toByte()
        val check = 0x18000001 or ((queryHash[0].toInt() and 63) shl 14) or ((f13[0].toInt() and 63) shl 8)
        val packed = byteArrayOf(-54) + PassportPrimitives.le(nonces[2]) + PassportPrimitives.le(check) + transformed + PassportPrimitives.le(nonces[1]).copyOfRange(2, 4)
        val encrypted = ProfilePrimitives.aes(
            packed,
            ts,
            NetworkCrypto.hash("md5", signKey.copyOfRange(0, 16)),
            NetworkCrypto.hash("md5", signKey.copyOfRange(16, 32)),
            PlaybackV5Constants.sBox
        )
        val header = PassportPrimitives.le(5) + PlaybackV5Constants.magic
        val timestamp = PassportPrimitives.le(ts)
        for (i in header.indices) header[i] = (header[i].toInt() xor timestamp[i and 3].toInt()).toByte()
        return Base64.getEncoder().encodeToString(header + PassportPrimitives.le(nonces[1]).copyOf(2) + byteArrayOf(0, 1) + encrypted)
    }

    private fun myDouyinProto(
        values: Map<String, List<String>>,
        ts: Int,
        nonce: Int,
        queryHash: ByteArray,
        f13: ByteArray,
        process: MyDouyinProcess
    ): ByteArray {
        fun value(key: String) = values[key]?.firstOrNull().orEmpty()
        fun pick(digest: ByteArray, index: Int, bound: Int): Int = (ByteBuffer.wrap(digest, index * 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL).mod(bound.toLong()).toInt()
        val digest = NetworkCrypto.hash("sha256", ("medusa-device\u0000" + value("device_id")).toByteArray())
        fun f32(n: Double) = n.toFloat()
        val storage = f32(doubleArrayOf(106.83, 108.57, 229.36, 233.91, 487.62)[pick(digest, 0, 5)] + f32(pick(digest, 1, 400) / 1000.0).toDouble())
        val memory = f32(doubleArrayOf(5.37, 7.42, 11.18, 15.07)[pick(digest, 2, 4)] + f32(pick(digest, 3, 90) / 1000.0).toDouble())
        val install = 1795440816000L - 86400000L - pick(digest, 4, 20 * 86400000).toLong()
        val ratio = f32(0.25 + f32(pick(digest, 5, 500) / 1000.0).toDouble())
        val device = Proto().apply {
            sint(1, 1); text(3, "8662"); text(4, value("device_id")); text(5, "!notset!"); text(6, "!noperm!")
            sint(7, -888888); sint(8, -888888); sint(9, 2); sint(10, -888888); text(11, "!notset!")
            text(12, "Asia/Shanghai,8"); text(13, "zh_CN"); sint(14, 8)
            float(16, storage); float(17, f32((storage * ratio).toDouble())); float(18, memory); float(19, f32(0.35 + f32(pick(digest, 6, 900) / 1000.0).toDouble()))
            float(20, f32(storage * 2.0)); float(21, f32((f32((storage * ratio).toDouble()) * 2.0f).toDouble()))
            text(22, value("os_version")); sint(23, 60); sint(24, 10); sint(25, install); sint(26, process.startedMs + 540)
            sint(27, install); sint(28, ts.toLong() * 1000L + (nonce.toLong() % 1000L)); sint(29, 1)
            text(30, value("device_type")); text(31, value("device_brand")); text(32, "!notset!"); text(33, "!notset!"); text(34, "!notset!")
            text(35, value("device_brand")); text(36, "!notset!"); sint(38, 3); sint(40, process.startedMs)
        }.bytes()
        val uptime = maxOf(1L, ts.toLong() - process.startedMs / 1000L)
        val env = Proto().apply {
            sint(1, uptime); text(6, "v04.10.03.04-bugfix"); sint(7, process.pid.toLong()); text(8, value("channel")); blob(12, device); empty(13)
            text(14, value("version_name")); sint(15, process.ppid.toLong()); sint(18, ts.toLong() + 766353820L); sint(19, ts.toLong() + 16L); sint(20, ts.toLong() - 1072050540L)
        }.bytes()
        val counters = Proto().apply { sint(1, (++process.counter).toLong()); sint(2, 5); sint(3, 694367); sint(5, 694367) }.bytes()
        return Proto().apply {
            blob(1, PlaybackV5Constants.magic); sint(2, 5); sint(3, nonce.toLong() and 0x7fffffffL); text(4, "8662"); text(5, value("device_id")); text(6, LICENSE_ID)
            text(7, value("version_name")); text(8, "v04.10.03-ml-android"); sint(9, 0x040a0300); blob(10, ByteArray(8)); sint(12, ts.toLong()); blob(13, f13); blob(14, queryHash.copyOf(6)); blob(15, counters)
            sint(17, ts.toLong()); text(20, "none"); sint(21, 369); blob(23, env); text(24, "{\"cmr\":16777216,\"cmr2\":16777216,\"un_h\":2398682137,\"vpn\":0,\"sts\":27,\"kd\":0,\"fkd\":1963693275,\"pd\":1442983616,\"lp\":\"2|520830913092|521433182354|2078052786776|1081701896\",\"fl\":\"0|0|2523408538|2586339478|997724116|0|0|0|0|606600138\",\"dyn\":\"\",\"do\":0,\"tk\":true}")
        }.bytes()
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
        fun empty(field: Int) { varint(((field shl 3) or 2).toLong()); out.write(0) }
        fun text(field: Int, text: String) = blob(field, text.toByteArray())
        fun bytes() = out.toByteArray()
    }
}
