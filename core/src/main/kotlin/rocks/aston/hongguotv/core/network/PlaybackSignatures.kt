package rocks.aston.hongguotv.core.network

import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** Playback's 551 and registered-single envelopes are separate from account Medusa. */
object PlaybackSignatures {
    const val LICENSE_ID = "1611921764"
    private fun le64(bytes: ByteArray, at: Int = 0) = ByteBuffer.wrap(bytes, at, 8).order(ByteOrder.LITTLE_ENDIAN).long
    private fun put64(bytes: ByteArray, at: Int, value: Long) { ByteBuffer.wrap(bytes, at, 8).order(ByteOrder.LITTLE_ENDIAN).putLong(value) }
    private fun pad(bytes: ByteArray): ByteArray { val n = 16 - bytes.size % 16; return bytes + ByteArray(n) { n.toByte() } }
    private fun queryValues(query: String): Map<String, String> = query.split('&').filter { it.isNotEmpty() }.map { it.split('=', limit = 2) }.groupBy({ URLDecoder.decode(it[0], "UTF-8") }, { URLDecoder.decode(it.getOrElse(1) { "" }, "UTF-8") }).mapValues { it.value.first() }

    private fun simonKeys(raw: ByteArray): LongArray {
        val keys = LongArray(72)
        repeat(4) { keys[it] = le64(raw, it * 8) }
        for (i in 4 until keys.size) {
            val x = java.lang.Long.rotateRight(keys[i - 1], 3) xor keys[i - 3]
            keys[i] = keys[i - 4].inv() xor x xor java.lang.Long.rotateRight(x, 1) xor ((0x3dc94c3a046d678bL ushr ((i - 4) % 62)) and 1) xor 3
        }
        return keys
    }

    private fun simon(data: ByteArray, keys: LongArray): ByteArray {
        val plain = pad(data)
        for (at in plain.indices step 16) {
            var a = le64(plain, at); var b = le64(plain, at + 8)
            for (key in keys) {
                val next = a xor (java.lang.Long.rotateLeft(b, 1) and java.lang.Long.rotateLeft(b, 8)) xor java.lang.Long.rotateLeft(b, 2) xor key
                a = b; b = next
            }
            put64(plain, at, a); put64(plain, at + 8, b)
        }
        return plain
    }

    fun argus(query: String, body: ByteArray?, ts: Int, nonce: Int): String {
        val q = queryValues(query)
        val aid = q["aid"].orEmpty().ifEmpty { "1967" }
        val counters = Proto().apply { uint(1, 1); uint(2, 1); uint(3, 1); uint(7, 0xc792eccc.toInt()) }
        val device = Proto().apply { text(1, "NX551J"); uint(2, 8196); uint(4, 0x80e0d800.toInt()) }
        val m = if (body == null || body.isEmpty()) ByteArray(16) else NetworkCrypto.hash("md5", body)
        val qh = NetworkCrypto.hash("sm3", if (query.isEmpty()) ByteArray(16) else query.toByteArray())
        val p = Proto().apply {
            uint(1, 1077940818); uint(2, 2); uint(3, nonce); text(4, aid); text(5, q["device_id"].orEmpty()); text(6, LICENSE_ID); text(7, q["version_name"].orEmpty()); text(8, "v04.04.05-ov-android")
            uint(9, 134744640); blob(10, ByteArray(8)); uint(11, 0); uint(12, ts shl 1); blob(13, NetworkCrypto.hash("sm3", m).copyOf(6)); blob(14, qh.copyOf(6)); blob(15, counters.bytes()); text(16, q["iid"].orEmpty()); text(20, "none"); uint(21, 738); blob(23, device.bytes()); uint(25, 2)
        }
        val plain = simon(p.bytes(), simonKeys(NetworkCrypto.hex("fc78e0a9657a0c748ce51559903ccf03510e51d3cff232d71343e88a321c5304")))
        val mask = NetworkCrypto.hex("f2f7fcfff2f7fcff")
        val frame = mask + plain + NetworkCrypto.hex("eafb2cfe8568519154")
        for (i in mask.size until frame.size) frame[i] = (frame[i].toInt() xor mask[i % mask.size].toInt()).toByte()
        val encrypted = NetworkCrypto.cipher("aes-128-cbc", NetworkCrypto.hex("d31e3718288a1027baab59f146a09a9c"), NetworkCrypto.hex("ea180a0336ed352fcd24e4d50018ae54"), frame.reversedArray() + byteArrayOf(0x61, 0x6f), false, true)
        return Base64.getEncoder().encodeToString(byteArrayOf(-14, -127) + encrypted)
    }

    fun ladon(ts: Int, aid: String, nonce: Int): String {
        val seed = PassportPrimitives.le(nonce)
        val raw = NetworkCrypto.hex(NetworkCrypto.hash("md5", seed + aid.toByteArray())).toByteArray()
        var k = le64(raw)
        val pending = longArrayOf(le64(raw, 8), le64(raw, 16), le64(raw, 24)); val keys = LongArray(34)
        for (i in keys.indices) {
            keys[i] = k
            val x = (java.lang.Long.rotateRight(pending[0], 8) + k) xor i.toLong()
            pending[0] = pending[1]; pending[1] = pending[2]; pending[2] = x
            k = x xor java.lang.Long.rotateLeft(k, 3)
        }
        val plain = pad("${Integer.toUnsignedString(ts)}-$LICENSE_ID-$aid".toByteArray())
        for (at in plain.indices step 16) {
            var a = le64(plain, at); var b = le64(plain, at + 8)
            for (key in keys) { b = key xor (a + java.lang.Long.rotateRight(b, 8)); a = b xor java.lang.Long.rotateLeft(a, 3) }
            put64(plain, at, a); put64(plain, at + 8, b)
        }
        return Base64.getEncoder().encodeToString(seed + plain)
    }

    fun singleRegisteredArgus(query: String, body: ByteArray?, ts: Int, nonce: Int): String {
        val q = queryValues(query)
        val m = if (body == null) ByteArray(16) else NetworkCrypto.hash("md5", body)
        val counters = Proto().apply { uint(1, 1); uint(2, 1); uint(3, 1); uint(7, 3348294860L.toInt()) }
        val env = Proto().apply { text(1, "25053RT47C"); text(2, "16"); text(3, "update_64"); uint(4, Int.MIN_VALUE) }
        val p = Proto().apply {
            uint(1, 1077940818); uint(2, 2); uint(3, nonce and Int.MAX_VALUE); text(4, "8662"); text(5, q["device_id"].orEmpty()); text(6, LICENSE_ID); text(7, "7.3.5.32"); text(8, "v04.07.01-ml-android")
            uint(9, 135135744); blob(10, ByteArray(8)); uint(11, 0); uint(12, ts shl 1); blob(13, NetworkCrypto.hash("sm3", m).copyOf(6)); blob(14, NetworkCrypto.hash("sm3", query.toByteArray()).copyOf(6)); blob(15, counters.bytes()); text(16, ""); text(20, "none"); uint(21, 738); blob(23, env.bytes()); uint(25, 2)
        }
        val key = NetworkCrypto.hex("ac1adaae95a7af94a5114ab3b3a97dd80050aa0a39314c40528caec95256c28c")
        val raw = NetworkCrypto.hash("sm3", key + NetworkCrypto.hex("3ccc567b") + key)
        val plain = simon(p.bytes(), simonKeys(raw))
        val mask = NetworkCrypto.hex("d04ffdffd04ffdff")
        for (i in plain.indices) plain[i] = (plain[i].toInt() xor mask[i % mask.size].toInt()).toByte()
        val frame = NetworkCrypto.hex("a6e783ee7001100918") + (mask + plain).reversedArray() + NetworkCrypto.hex("567b")
        val encrypted = NetworkCrypto.cipher("aes-128-cbc", NetworkCrypto.hash("md5", key.copyOfRange(0, 16)), NetworkCrypto.hash("md5", key.copyOfRange(16, 32)), frame, false, true)
        return Base64.getEncoder().encodeToString(NetworkCrypto.hex("3ccc") + encrypted)
    }

    fun singleRegisteredGorgon(query: String, body: ByteArray?, ts: Int): String {
        val data = ByteArray(20)
        NetworkCrypto.hash("md5", query.toByteArray()).copyInto(data, 0, 0, 4)
        if (body != null) NetworkCrypto.hash("md5", body).copyInto(data, 4, 0, 4)
        byteArrayOf(0, 6, 11, 28).copyInto(data, 12)
        ByteBuffer.wrap(data, 16, 4).order(ByteOrder.BIG_ENDIAN).putInt(ts)
        val key = NetworkCrypto.hex("44b9b9d9a4aef9fca493aa757ca3c2c4a496938f")
        for (i in data.indices) data[i] = (data[i].toInt() xor key[i].toInt()).toByte()
        for (i in data.indices) {
            val x = data[i].toInt() and 255
            val rotated = ((x shl 4) or (x ushr 4)) and 255
            data[i] = ((Integer.reverse(rotated xor (data[(i + 1) % 20].toInt() and 255)) ushr 24) xor 255 xor 20).toByte()
        }
        return NetworkCrypto.hex(NetworkCrypto.hex("8404401c0000") + data)
    }

    private class Proto {
        private val out = ByteArrayOutputStream()
        private fun varint(input: Long) { var n = input; while (n and -128L != 0L) { out.write((n.toInt() and 127) or 128); n = n ushr 7 }; out.write(n.toInt()) }
        fun uint(field: Int, n: Int) { varint((field shl 3).toLong()); varint(n.toLong() and 0xffffffffL) }
        fun blob(field: Int, bytes: ByteArray) { varint(((field shl 3) or 2).toLong()); varint(bytes.size.toLong()); out.write(bytes) }
        fun text(field: Int, text: String) = blob(field, text.toByteArray())
        fun bytes() = out.toByteArray()
    }
}

class PlaybackSigner(private val random: (Int) -> ByteArray = NetworkCrypto::random) {
    fun signMobileV5(values: Map<String, List<String>>, body: ByteArray?, stampMs: Long, keys: List<String>? = null): PassportSigner.SignedRequest = MobileV5Signatures.sign(values, body, stampMs, keys ?: MobileV5Signatures.DEFAULT_KEYS, random)

    fun signMyDouyinV5(values: Map<String, List<String>>, body: ByteArray?, stampMs: Long, keys: List<String>? = null): PassportSigner.SignedRequest =
        MobileV5Signatures.signMyDouyinV5(values, body, stampMs, keys ?: MobileV5Signatures.MYDOUYIN_KEYS, random)

    fun signLegacy(query: Map<String, List<String>>, body: ByteArray, stampMs: Long, deviceId: String): PassportSigner.SignedRequest {
        val q = query.toMutableMap().also { it["ts"] = listOf((stampMs / 1000).toString()) }
        val signed = PassportSigner(random).sign(q, body, stampMs, deviceId, q["version_name"]?.firstOrNull().orEmpty())
        val nonces = random(8).also { require(it.size == 8) }
        val a = ByteBuffer.wrap(nonces, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val l = ByteBuffer.wrap(nonces, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val ts = (stampMs / 1000).toInt()
        val h = signed.headers.toMutableMap()
        h["X-Argus"] = PlaybackSignatures.argus(signed.query, body, ts, a)
        h["X-Ladon"] = PlaybackSignatures.ladon(ts, q["aid"]?.firstOrNull().orEmpty().ifEmpty { "1967" }, l)
        h.remove("X-Medusa")
        h.putAll(mapOf("Sdk-Version" to "2", "X-Xs-From-Web" to "0", "X-Tt-Dt" to "", "X-Tt-Store-Region" to "cn", "X-Tt-Store-Region-Src" to "did"))
        return PassportSigner.SignedRequest(signed.query, h.toMap())
    }

    fun signSingleRegistered(query: Map<String, List<String>>, body: ByteArray?, stampMs: Long): PassportSigner.SignedRequest {
        val nonces = random(8).also { require(it.size == 8) }
        val a = ByteBuffer.wrap(nonces, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val l = ByteBuffer.wrap(nonces, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val q = query.toMutableMap().also { it["_rticket"] = listOf(stampMs.toString()) }
        val raw = WireEncoding.query(q); val ts = (stampMs / 1000).toInt()
        return PassportSigner.SignedRequest(raw, mapOf("X-Khronos" to Integer.toUnsignedString(ts), "X-SS-Req-Ticket" to stampMs.toString(), "X-Gorgon" to PlaybackSignatures.singleRegisteredGorgon(raw, body, ts), "X-Argus" to PlaybackSignatures.singleRegisteredArgus(raw, body, ts, a), "X-Ladon" to PlaybackSignatures.ladon(ts, "8662", l), "X-SS-STUB" to NetworkCrypto.hex(NetworkCrypto.hash("md5", body ?: byteArrayOf())).uppercase(java.util.Locale.ROOT)))
    }
}
