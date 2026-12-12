package rocks.aston.hongguotv.core.network

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** Fixed, locally executed v2 wire algorithms. Int values deliberately wrap as uint32. */
object PassportPrimitives {
    data class SignatureBranch(val iv: Int, val queryHash: ByteArray, val bodyHash: ByteArray)
    data class TunedQuery(val raw: String, val ticket: String, val branch: SignatureBranch)

    fun le(n: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array()
    private fun u(b: Byte) = b.toInt() and 255
    private fun leInt(b: ByteArray, offset: Int = 0): Int = ByteBuffer.wrap(b, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
    private fun leLong(b: ByteArray, offset: Int = 0): Long = ByteBuffer.wrap(b, offset, 8).order(ByteOrder.LITTLE_ENDIAN).long
    private fun rol8(b: Int, n: Int) = ((b shl n) or (b ushr (8 - n))) and 255
    private fun reverse8(b: Int) = Integer.reverse(b and 255) ushr 24

    fun iv(data: ByteArray, initial: Int): Int {
        var v = initial
        for ((i, byte) in data.withIndex()) {
            val x = u(byte)
            v = if (i and 1 == 0) (v ushr 4) xor v xor (v shl 6) xor x else ((v ushr 7) xor v xor (x or (v shl 12))).inv()
        }
        return v
    }

    fun branch(query: String, body: ByteArray, ts: Int): SignatureBranch {
        val q = NetworkCrypto.hash("sm3", query.toByteArray())
        val m = if (body.isEmpty()) ByteArray(16) else NetworkCrypto.hash("md5", body)
        return SignatureBranch(iv(le(ts), iv(m, iv(q, 0x20230928))), q, m)
    }

    fun tune(query: Map<String, List<String>>, body: ByteArray, stampMs: Long): TunedQuery {
        val q = query.toMutableMap()
        repeat(256) { i ->
            val ticket = (stampMs + i).toString()
            q["_rticket"] = listOf(ticket)
            val raw = WireEncoding.query(q)
            val branch = branch(raw, body, (stampMs / 1000).toInt())
            if ((branch.iv and 15) % 3 == 2) return TunedQuery(raw, ticket, branch)
        }
        throw NetworkException(NetworkFailure.SIGNATURE, "SIGNATURE_BRANCH")
    }

    fun f13(iv: Int, ts: Int, q: ByteArray, m: ByteArray): ByteArray {
        require(q.size == 32 && m.size == 16)
        val group = ((iv and 15) - 2) / 3
        require(group in 0..4 && (iv and 15) % 3 == 2)
        val seeds = intArrayOf(0x8980f29b.toInt(), 0xeb549c7f.toInt(), 0xb08726db.toInt(), 0xd40cb5e6.toInt(), 0xe8f559e4.toInt())
        val count = seeds[group] + ts
        val shift = (count + 5) and 7
        val msg = q + m + le(ts) + NetworkCrypto.hex("8496779dd4150bf8").map { ((u(it) * 257) ushr shift).toByte() }.toByteArray() + byteArrayOf(-96, 1, 0, 0)
        val start = intArrayOf(0x79e0f2fb, 0xc8b52570.toInt(), 0xebc2f8cd.toInt(), 0x7c104d93)
        val end = intArrayOf(0x19be4866, 0xe85986b4.toInt(), 0xe19b326e.toInt(), 0x71d1d7d4)
        repeat(4) { start[it] = Integer.rotateRight(start[it], count and 31); end[it] = Integer.rotateRight(end[it], (count + 6) and 31) }
        var a = start[0]; var b = start[1]; var c = start[2]; var d = start[3]
        val shifts = arrayOf(intArrayOf(7, 12, 17, 22), intArrayOf(5, 9, 14, 20), intArrayOf(4, 11, 16, 23), intArrayOf(6, 10, 15, 21))
        repeat(64) { i ->
            val f = when (i / 16) { 0 -> (b and c) or (b.inv() and d); 1 -> (b and d) or (c and d.inv()); 2 -> b xor c xor d; else -> c xor (b or d.inv()) }
            val word = leInt(msg, u(PassportConstants.orders[group * 64 + i]) * 4)
            val x = b + Integer.rotateLeft(a + f + word + Integer.rotateRight(PassportConstants.md5[i], (count + 1) and 31), shifts[i / 16][i % 4])
            a = d; d = c; c = b; b = x
        }
        val out = ByteArrayOutputStream()
        intArrayOf(a, b, c, d).forEachIndexed { i, x -> out.write(le((start[i] + x) xor end[i])) }
        var check = 0x20220420
        out.toByteArray().take(12).forEachIndexed { i, x ->
            check = if (i and 1 == 0) (check ushr 3) xor check xor u(x) xor (check shl 7) else (check ushr 5) xor check xor (u(x) or (check shl 11)).inv()
        }
        out.write(le((check or 4) xor 0x1000000))
        return out.toByteArray()
    }

    fun helios(ts: Int, nonce: Int): String {
        val raw = NetworkCrypto.hex(NetworkCrypto.hash("md5", le(nonce) + "8662".toByteArray())).toByteArray()
        var k = leLong(raw)
        val pending = longArrayOf(leLong(raw, 8), leLong(raw, 16), leLong(raw, 24))
        val rounds = LongArray(34)
        rounds[0] = k
        repeat(33) { i ->
            val x = (java.lang.Long.rotateRight(pending[0], 8) + k) xor i.toLong()
            pending[0] = pending[1]; pending[1] = pending[2]; pending[2] = x
            k = x xor java.lang.Long.rotateLeft(k, 3); rounds[i + 1] = k
        }
        val unpadded = "${Integer.toUnsignedString(ts)}-1588093228-8662".toByteArray()
        val padding = 16 - unpadded.size % 16
        val plain = unpadded + ByteArray(padding) { padding.toByte() }
        val out = ByteArrayOutputStream().also { it.write(le(nonce)) }
        for (offset in plain.indices step 16) {
            var a = leLong(plain, offset); var b = leLong(plain, offset + 8)
            for (r in rounds) { b = r xor (a + java.lang.Long.rotateRight(b, 8)); a = b xor java.lang.Long.rotateLeft(a, 3) }
            out.write(ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putLong(a).putLong(b).array())
        }
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }

    fun gorgon(query: String, body: ByteArray, ts: Int, nonce: Int, international: Boolean = false): String {
        val q = NetworkCrypto.hash("md5", query.toByteArray())
        val m = if (body.isEmpty()) ByteArray(16) else NetworkCrypto.hash("md5", body)
        val data = ByteArray(20)
        q.copyInto(data, 0, 0, 4); m.copyInto(data, 4, 0, 4)
        le(67503104).copyInto(data, 12)
        ByteBuffer.wrap(data, 16, 4).order(ByteOrder.BIG_ENDIAN).putInt(ts)
        val key = intArrayOf(0x4a, 0x40, 0x16, (nonce ushr 8) and 255, 0x47, 0x6c, 1, nonce and 255)
        val s = IntArray(256) { it }; var j = 0
        repeat(256) { i ->
            j = (j + s[i] + key[i % 8]) and 255
            if (international) { val t = s[i]; s[i] = s[j]; s[j] = t } else s[i] = s[j]
        }
        j = 0; var pos = 0
        for (i in data.indices) {
            if (international) {
                pos = (pos + 1) and 255; j = (j + s[pos]) and 255
                val t = s[pos]; s[pos] = s[j]; s[j] = t
                data[i] = (u(data[i]) xor s[(s[pos] + s[j]) and 255]).toByte()
            } else {
                j += s[i + 1]; val y = s[j and 255]; s[i + 1] = y
                data[i] = (u(data[i]) xor s[(y * 2) and 255]).toByte()
            }
        }
        for (i in data.indices) {
            val rotated = rol8(u(data[i]), 4)
            val next = u(if (i < data.lastIndex) data[i + 1] else data[0])
            data[i] = (reverse8(rotated xor next) xor 20).inv().toByte()
        }
        return NetworkCrypto.hex(byteArrayOf(-124, 4, nonce.toByte(), (nonce ushr 8).toByte(), 0x40, 1) + data)
    }

    fun proto(query: String, ts: Int, nonce: Int, deviceId: String, q: ByteArray, m: ByteArray, f13: ByteArray, version: String = "7.3.5.32"): ByteArray {
        val device = Proto().apply {
            sint(1, 1); sint(2, 2); text(3, "8662"); text(4, deviceId); text(5, "Ai6svO3PyrwDOUSmO6ZcResxu"); text(6, "!noperm!")
            sint(7, -888888); sint(8, -888888); sint(9, 3); sint(10, -888888); text(11, "!notset!"); text(12, "Asia/Shanghai,8"); text(13, "zh_CN"); sint(14, 4)
            floatArrayOf(255.24993896484375f, 35.58599090576172f, 3.467449188232422f, 3.467449188232422f, 255.1754913330078f, 42.17544174194336f).forEachIndexed { i, x -> float(i + 16, x) }
            text(22, "16"); sint(23, 41); sint(24, 36)
            for (i in 25..28) sint(i, 1728388016635L + if (i == 28) 2 else 0)
            sint(29, -1)
            listOf("25053RT47C", "Redmi", "25053RT47C", "25053RT47C", "Redmi", "Redmi", "Redmi").forEachIndexed { i, x -> text(i + 30, x) }
            sint(38, 31)
        }
        val report = Proto().apply { sint(1, ts.toLong() and 0xffffffffL); sint(2, -2); sint(4, 200) }
        val env = Proto().apply { sint(1, 110); sint(2, 146331399); sint(3, 146331396); sint(5, 7); text(6, "v04.06.04.03-bugfix"); sint(7, 11001); blob(12, device.bytes()); blob(13, report.bytes()); text(14, version) }
        val count = Proto().apply { sint(1, 111); sint(2, 10); sint(3, 694367); sint(5, 586952199) }
        return Proto().apply {
            blob(1, NetworkCrypto.hex("f7e85ffad7d7dc3bd62ac87057cf6118")); sint(2, 3); sint(3, nonce.toLong() and 0xffffffffL); text(4, "8662"); text(5, deviceId); text(6, "1588093228"); text(7, version); text(8, "v04.06.04-ml-android"); sint(9, 67503104)
            blob(10, NetworkCrypto.hex("4001000000000000")); sint(12, ts.toLong() and 0xffffffffL); blob(13, f13); blob(14, q.copyOf(6)); blob(15, count.bytes()); text(16, "AXYQOS6n2m60x1fVZHIrH3iol"); sint(17, ts.toLong() and 0xffffffffL)
            blob(19, NetworkCrypto.hash("sm3", query.toByteArray() + m + "none".toByteArray())); text(20, "none"); sint(21, 312); blob(23, env.bytes())
            text(24, """{"cmr":16777216,"cmr2":16777216,"un_h":1879194040,"vpn":0,"kd":0,"fkd":3672518972,"pd":-1872573247,"dyn":"","do":0,"tk":true}""")
        }.bytes()
    }

    fun xmXor(data: ByteArray, key: ByteArray): ByteArray {
        require(data.size >= 4 && key.size == 32)
        val out = IntArray(data.size)
        for ((i, x) in data.withIndex()) {
            val k = (i * 4) and 28; val a = u(key[k]); val b = u(key[k + 1])
            var v = (rol8(u(x), 4) + a).inv() xor b
            v = rol8(v and 255, 3) + b
            out[data.lastIndex - i] = (v xor a).inv() and 255
        }
        val flag = out.last() xor out[out.lastIndex - 1]; val old = out[0]
        out[0] = (out[0] + flag.inv()) and 255
        out[1] = (out[1] + (out[0] xor out.last() xor 254)) and 255
        out[2] = (out[2] + (((flag - old) and 255) xor rol8(out[1], 3) xor 2)) and 255
        repeat(out.size - 4) { i -> out[i + 3] = (out[i + 3] + (rol8(out[i + 2], 3) xor out[i + 1] xor ((i + 3) and 255)).inv()) and 255 }
        out[out.lastIndex] = out.last() xor out[out.lastIndex - 1]
        out[0] = ((out[0] xor out[1]) + out.drop(1).sum()) and 255
        return out.map(Int::toByte).toByteArray()
    }

    fun aesV3(data: ByteArray, ts: Int): ByteArray {
        require(data.size >= 248) { "Signature payload is too short" }
        val branch = ts and 3
        val box = PassportConstants.sBox.copyOfRange(branch * 256, (branch + 1) * 256)
        val con = arrayOf(intArrayOf(1, 0, 2, 3), intArrayOf(2, 0, 3, 1), intArrayOf(0, 1, 3, 2), intArrayOf(1, 0, 2, 3))[branch]
        val order = arrayOf(intArrayOf(0, 9, 14, 11, 4, 13, 2, 7, 8, 1, 6, 15, 12, 5, 10, 3), intArrayOf(0, 9, 14, 15, 4, 13, 2, 7, 8, 1, 6, 3, 12, 5, 10, 11), intArrayOf(0, 9, 14, 7, 4, 13, 2, 11, 8, 1, 6, 3, 12, 5, 10, 15), intArrayOf(0, 9, 14, 11, 4, 13, 2, 7, 8, 1, 6, 15, 12, 5, 10, 3))[branch]
        val init = intArrayOf(0xca025ddc.toInt(), 0x823dc546.toInt(), 0xc9420583.toInt(), 0xc298225f.toInt())[branch]
        val key = NetworkCrypto.hex("f1593376766ea98d34f31b057a9d5be4"); val mk = IntArray(48)
        repeat(16) { mk[it] = u(key[it]) xor ((init ushr ((it % 4) * 8)) and 255) }
        var r = 8
        for (j in 4 until 12) {
            var prev = mk.copyOfRange(j * 4 - 4, j * 4)
            if (j % 4 == 0) prev = intArrayOf(((init ushr (r and 24)) and 255) xor u(box[prev[1]]), u(box[prev[2]]), u(box[prev[3]]), u(box[prev[0]]))
            r += 2
            repeat(4) { k -> mk[j * 4 + k] = prev[k] xor mk[j * 4 + k - 16] }
        }
        fun block(src: IntArray): IntArray {
            val b = src.copyOf()
            fun add(base: Int) { for (j in b.indices) b[j] = b[j] xor mk[base + (j / 4) * 4 + con[j % 4]] }
            add(0)
            for (round in 1..2) {
                var prev = b.copyOf()
                for (j in b.indices) { val index = order[j]; b[j] = u(box[prev[con[index / 4] * 4 + index % 4]]) }
                if (round == 1) {
                    prev = b.copyOf(); for (j in b.indices) b[j] = prev[(j / 4) * 4 + con[j % 4]]
                    fun xt(x: Int): Int = ((x shl 1) xor if (x and 128 != 0) 0x1b else 0) and 255
                    repeat(4) { col ->
                        val a = b[col]; val c = b[4 + col]; val d = b[8 + col]; val e = b[12 + col]; val t = a xor c xor d xor e
                        b[col] = a xor t xor xt(a xor c); b[4 + col] = c xor t xor xt(c xor d); b[8 + col] = d xor t xor xt(d xor e); b[12 + col] = e xor t xor xt(e xor a)
                    }
                }
                add(round * 16)
            }
            for (j in b.indices) b[j] = b[j] xor mk[16 + j]
            return b
        }
        val plain = IntArray(32)
        repeat(31) { j ->
            val d = data.copyOfRange(j * 8, j * 8 + 8).map(::u)
            plain[j] = ((d[0] ushr 4) and 2) or (d[1] and 64) or ((d[2] ushr 2) and 1) or ((d[3] shl 3) and 128) or ((d[4] ushr 1) and 4) or ((d[5] shl 3) and 16) or ((d[6] shl 5) and 32) or ((d[7] ushr 4) and 8)
        }
        plain[31] = 1
        var previous = NetworkCrypto.hex("1fe109a4125283f418de9e051a969e12").map(::u).toIntArray()
        val encrypted = IntArray(32)
        for (j in 0 until 32 step 16) { repeat(16) { k -> plain[j + k] = plain[j + k] xor previous[k] }; previous = block(plain.copyOfRange(j, j + 16)); previous.copyInto(encrypted, j) }
        val out = byteArrayOf(encrypted[31].toByte()) + data
        repeat(31) { j ->
            val offset = 1 + j * 8; val k = encrypted[j]
            val masks = intArrayOf(32, 64, 4, 16, 8, 2, 1, 128)
            val bits = intArrayOf((k shl 4) and 32, k and 64, (k shl 2) and 4, (k ushr 3) and 16, (k shl 1) and 8, (k ushr 3) and 2, (k ushr 5) and 1, (k shl 4) and 128)
            repeat(8) { n -> out[offset + n] = ((u(out[offset + n]) and masks[n].inv()) or bits[n]).toByte() }
        }
        return out
    }

    fun medusa(query: String, ts: Int, nonce: Int, hashRand: Int, xmRand: Int, deviceId: String, branch: SignatureBranch, version: String = "7.3.5.32"): String {
        val f13 = f13(branch.iv, ts, branch.queryHash, branch.bodyHash)
        val proto = proto(query, ts, nonce, deviceId, branch.queryHash, branch.bodyHash, f13, version)
        val signKey = NetworkCrypto.hex("8ebdfa3806ecc5cee79423e6029ed82540bc2218bb7eaef71cb691f7aa8aa2f5")
        val key = NetworkCrypto.hash("sm3", signKey + le(hashRand) + signKey)
        val d1 = (hashRand ushr 16) and 255
        val seed = le((((d1 shl 11) or (hashRand ushr 24)) xor (d1 ushr 5) xor d1).inv())
        val p = (NetworkCrypto.hex("4001000000000000") + xmXor(proto, key)).reversedArray()
        for (i in p.indices) p[i] = (u(p[i]) xor u(seed[i.inv() and 3])).toByte()
        val check = 0x18000001 or ((u(branch.queryHash[0]) and 63) shl 14) or ((u(f13[0]) and 63) shl 8)
        val body = byteArrayOf(0x35) + le(xmRand) + le(check) + p + le(hashRand).copyOfRange(2, 4)
        val encrypted = aesV3(body, ts)
        val header = NetworkCrypto.hex("03000000f7e85ffad7d7dc3bd62ac87057cf6118")
        for (j in 0 until 20 step 4) le(leInt(header, j) xor ts).copyInto(header, j)
        return Base64.getEncoder().encodeToString(header + le(hashRand).copyOf(2) + byteArrayOf(0, 1) + encrypted)
    }

    private class Proto {
        private val out = ByteArrayOutputStream()
        private fun varint(input: Long) { var n = input; while (n and -128L != 0L) { out.write((n.toInt() and 127) or 128); n = n ushr 7 }; out.write(n.toInt()) }
        fun sint(field: Int, n: Long) { varint((field shl 3).toLong()); varint((n shl 1) xor (n shr 63)) }
        fun blob(field: Int, b: ByteArray) { if (b.isEmpty()) return; varint(((field shl 3) or 2).toLong()); varint(b.size.toLong()); out.write(b) }
        fun text(field: Int, s: String) = blob(field, s.toByteArray())
        fun float(field: Int, n: Float) { varint(((field shl 3) or 5).toLong()); out.write(le(n.toRawBits())) }
        fun bytes(): ByteArray = out.toByteArray()
    }
}
