// SPDX-License-Identifier: GPL-3.0-only
// Port of core/internal/playbackprofile/primitives_generated.go, v2@dbe3517.
package rocks.aston.hongguotv.core.network

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** Fixed algorithms only. A downloaded profile supplies data, never executable instructions. */
object ProfilePrimitives {
    private fun rot(value: Int, bits: Int) = Integer.rotateLeft(value, bits)
    fun f13(q: ByteArray, m: ByteArray, ts: Int): ByteArray {
        require(q.size == 32 && m.size == 16)
        val seed = 0x9d4a97c2.toInt(); val count = seed + ts
        val data = q + m + PassportPrimitives.le(ts) + byteArrayOf(0xfa.toByte(), 0x45, 0x61, 0xd7.toByte()).map { (((it.toInt() and 255) * 257) ushr ((count + 2) and 7)).toByte() }.toByteArray() + byteArrayOf(0, 0, 0, 0, 0, 0, 1, 0xa0.toByte())
        val words = IntArray(128)
        val input = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        repeat(16) { words[it] = input.int }
        repeat(112) { i -> val x = words[i + 1]; val y = words[i + 14]; words[i + 16] = words[i] + words[i + 9] + (rot(x, 14) xor rot(x, 25) xor (x ushr 3)) + (rot(y, 13) xor rot(y, 15) xor (y ushr 10)) }
        val initial = intArrayOf(0x7aba4fc8, 0x67166507, 0x6403fa00, 0x340f512f, 984304912, 3005047866L.toInt(), 2874125293L.toInt(), 2152413264L.toInt()).map { Integer.rotateRight(it, count and 31) }.toIntArray()
        val d = initial.copyOf()
        repeat(96) { i ->
            val base = seed + i
            val n1 = ((d[4] xor d[0]) and d[1]) xor d[4]
            val n2 = rot(d[1], 26) xor rot(d[1], 21) xor rot(d[1], 7)
            val n4 = words[base and 127] + n1 + n2 + Integer.rotateRight(hashTable[base and 63], (count + 1) and 31) + d[6]
            val n5 = rot(d[3], 30) xor rot(d[3], 19) xor rot(d[3], 10)
            val n6 = (d[3] and d[5]) or ((d[3] or d[5]) and d[2])
            val old = d[7]
            for (j in 7 downTo 1) d[j] = d[j - 1]
            d[7] = n5 + n6 + n4; d[0] = old + n4
        }
        val result = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN)
        repeat(8) { result.putInt(d[it] + initial[it]) }
        val bytes = result.array(); val out = ByteArray(16) { (bytes[it].toInt() xor bytes[it + 16].toInt()).toByte() }
        var check = 0x20220420
        repeat(12) { i -> val x = out[i].toInt() and 255; check = if (i and 1 == 0) (check ushr 3) xor check xor x xor (check shl 7) else (check ushr 5) xor check xor (x or (check shl 11)).inv() }
        return out + PassportPrimitives.le(((check or 4) xor 0x1000000) or 0x20)
    }

    fun helios(ts: Int, nonce: Int, license: String): String {
        val raw = NetworkCrypto.hex(NetworkCrypto.hash("md5", PassportPrimitives.le(nonce) + "8662".toByteArray())).toByteArray()
        val input = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        var k = input.long; val pending = longArrayOf(input.long, input.long, input.long)
        val rounds = LongArray(34)
        repeat(34) { i -> rounds[i] = k; val x = (java.lang.Long.rotateRight(pending[0], 8) + k) xor i.toLong(); pending[0] = pending[1]; pending[1] = pending[2]; pending[2] = x; k = x xor java.lang.Long.rotateLeft(k, 3) }
        val source = "${Integer.toUnsignedString(ts)}-$license-8662".toByteArray()
        val padding = 16 - source.size % 16; val plain = source + ByteArray(padding) { padding.toByte() }
        val out = ByteBuffer.allocate(4 + plain.size).order(ByteOrder.LITTLE_ENDIAN).putInt(nonce)
        for (at in plain.indices step 16) {
            val b = ByteBuffer.wrap(plain, at, 16).order(ByteOrder.LITTLE_ENDIAN); var a = b.long; var value = b.long
            rounds.forEach { r -> value = r xor (a + java.lang.Long.rotateRight(value, 8)); a = value xor java.lang.Long.rotateLeft(a, 3) }
            out.putLong(a).putLong(value)
        }
        return Base64.getEncoder().encodeToString(out.array())
    }

    fun aes(data: ByteArray, ts: Int, key: ByteArray, iv: ByteArray, sbox: ByteArray): ByteArray {
        require(data.size >= 248 && key.size == 16 && iv.size == 16 && sbox.size == 1024)
        val variant = ts and 3
        val box = IntArray(256) { sbox[variant * 256 + it].toInt() and 255 }
        val con = arrayOf(intArrayOf(2,0,3,1), intArrayOf(1,3,2,0), intArrayOf(3,2,1,0), intArrayOf(2,3,1,0))[variant]
        val order = arrayOf(intArrayOf(0,9,14,15,4,13,2,7,8,1,6,3,12,5,10,11), intArrayOf(0,9,14,11,4,13,2,3,8,1,6,15,12,5,10,7), intArrayOf(0,9,14,3,4,13,2,15,8,1,6,11,12,5,10,7), intArrayOf(0,9,14,15,4,13,2,3,8,1,6,11,12,5,10,7))[variant]
        val init = intArrayOf(0xbbb5de72.toInt(),0xd4638d5b.toInt(),0x92a5f73b.toInt(),0x89f8a1c9.toInt())[variant]
        val mk = IntArray(48)
        repeat(16) { mk[it] = ((key[it].toInt() and 255) xor (init ushr ((it % 4) * 8))) and 255 }
        var r = 8
        for (j in 4 until 12) {
            var prev = IntArray(4) { mk[j * 4 - 4 + it] }
            if (j % 4 == 0) prev = intArrayOf(((init ushr (r and 24)) xor box[prev[1]]) and 255, box[prev[2]], box[prev[3]], box[prev[0]])
            r += 2; repeat(4) { mk[j * 4 + it] = prev[it] xor mk[j * 4 + it - 16] }
        }
        fun block(source: ByteArray): ByteArray {
            val b = IntArray(16) { source[it].toInt() and 255 }
            fun add(base: Int) { repeat(16) { b[it] = b[it] xor mk[base + (it / 4) * 4 + con[it % 4]] } }
            add(0)
            for (round in 1..2) {
                var prev = b.copyOf()
                repeat(16) { val index = order[it]; b[it] = box[prev[con[index / 4] * 4 + index % 4]] }
                if (round == 1) {
                    prev = b.copyOf(); repeat(16) { b[it] = prev[(it / 4) * 4 + con[it % 4]] }
                    fun xt(x: Int) = ((x shl 1) xor if (x and 128 != 0) 0x1b else 0) and 255
                    repeat(4) { col -> val a = b[col]; val c = b[4 + col]; val d = b[8 + col]; val e = b[12 + col]; val t = a xor c xor d xor e; b[col] = b[col] xor t xor xt(a xor c); b[4 + col] = b[4 + col] xor t xor xt(c xor d); b[8 + col] = b[8 + col] xor t xor xt(d xor e); b[12 + col] = b[12 + col] xor t xor xt(e xor a) }
                }
                add(round * 16)
            }
            return ByteArray(16) { (b[it] xor mk[16 + it]).toByte() }
        }
        val wire = intArrayOf(6,5,3,4,2,7,1,0); val compact = intArrayOf(1,7,3,6,2,0,4,5)
        val plain = ByteArray(32)
        repeat(31) { j -> repeat(8) { k -> plain[j] = (plain[j].toInt() or (((data[j * 8 + k].toInt() ushr wire[k]) and 1) shl compact[k])).toByte() } }; plain[31] = 1
        var previous = iv.copyOf(); val encrypted = ByteArray(32)
        for (j in 0 until 32 step 16) { repeat(16) { plain[j + it] = (plain[j + it].toInt() xor previous[it].toInt()).toByte() }; previous = block(plain.copyOfRange(j, j + 16)); previous.copyInto(encrypted, j) }
        val out = byteArrayOf(encrypted[31]) + data
        repeat(31) { j -> repeat(8) { k -> val at = 1 + j * 8 + k; out[at] = ((out[at].toInt() and (1 shl wire[k]).inv()) or (((encrypted[j].toInt() ushr compact[k]) and 1) shl wire[k])).toByte() } }
        return out
    }

    private val hashTable = intArrayOf(0xebb64faf.toInt(),0x7aadcc2.toInt(),0xcf3187bf.toInt(),0xe01138ff.toInt(),0x6d0bfcff.toInt(),0x5a30a3be.toInt(),0xb41ad638.toInt(),0x34180eb8.toInt(),0xf233eb6f.toInt(),0xb1a584cc.toInt(),0xccc30dc7.toInt(),0x47d1db51.toInt(),0xd55653de.toInt(),0x70a84fa1.toInt(),0x57473c12.toInt(),0xf76f0288.toInt(),0x2c077f0a.toInt(),0xda0dcad0.toInt(),0xfbb86f6c.toInt(),0xfdc4cf00.toInt(),0x688a020d.toInt(),0xe676c6a6.toInt(),0x8cd6338b.toInt(),0x1a3c8d0e.toInt(),0xcce8b06b.toInt(),0x6ad0ed0b.toInt(),0xa0522717.toInt(),0xdc71ac83.toInt(),0x2285db71.toInt(),0xd5b4dda6.toInt(),0x736f8650.toInt(),0x6560306c.toInt(),0x617ce2a6.toInt(),0xe423417e.toInt(),0xa40e143.toInt(),0x544e4032.toInt(),0x88dffb2a.toInt(),0x716c1ae0.toInt(),0x4c467a88.toInt(),0x5b23bb3.toInt(),0xe1d0b866.toInt(),0xbaa3dcb8.toInt(),0xae3374d3.toInt(),0xc3381a50.toInt(),0x1702f75b.toInt(),0xfe6da368.toInt(),0xf0b4cf48.toInt(),0x4e0ffbb8.toInt(),0x72aad10d.toInt(),0x26c53a3d.toInt(),0xf2bce0f6.toInt(),0xb4557581.toInt(),0x4a257fdd.toInt(),0x8c3182a2.toInt(),0xab0b3b86.toInt(),0x3d5dfb14.toInt(),0x4f103634.toInt(),0xd37b52d7.toInt(),0x444eff16.toInt(),0xeb0a33d1.toInt(),0x6ca86f6e.toInt(),0x284ba7.toInt(),0x8387cfa.toInt(),0x5fb37586.toInt())
}
