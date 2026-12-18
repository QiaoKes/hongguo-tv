package rocks.aston.hongguotv.core.network

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.digests.SM3Digest

/** Bounded, byte-oriented primitives shared by the fixed protocol and signed rules host. */
object NetworkCrypto {
    private val secureRandom = SecureRandom()

    fun hash(name: String, data: ByteArray): ByteArray = when (name.lowercase(Locale.ROOT).replace("-", "")) {
        "sm3" -> SM3Digest().run {
            update(data, 0, data.size)
            ByteArray(digestSize).also { doFinal(it, 0) }
        }
        "md5" -> MessageDigest.getInstance("MD5").digest(data)
        "sha1" -> MessageDigest.getInstance("SHA-1").digest(data)
        "sha256" -> MessageDigest.getInstance("SHA-256").digest(data)
        "sha512" -> MessageDigest.getInstance("SHA-512").digest(data)
        else -> throw IllegalArgumentException("Unsupported hash")
    }

    fun cipher(name: String, key: ByteArray, iv: ByteArray, data: ByteArray, decrypt: Boolean, padding: Boolean): ByteArray {
        require(key.size == 16 && iv.size == 16) { "AES key and IV must be 16 bytes" }
        val mode = when (name.lowercase(Locale.ROOT)) {
            "aes-128-ctr", "aes-ctr" -> "CTR"
            "aes-128-cbc", "aes-cbc" -> "CBC"
            else -> throw IllegalArgumentException("Unsupported cipher")
        }
        // The retained host ABI ignores its padding flag for CTR.
        val blockPadding = mode == "CBC" && padding
        require(mode != "CBC" || blockPadding || data.size % 16 == 0) { "Invalid CBC block length" }
        return Cipher.getInstance("AES/$mode/${if (blockPadding) "PKCS5Padding" else "NoPadding"}").run {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            doFinal(data)
        }
    }

    fun random(count: Int): ByteArray {
        require(count in 0..4096) { "Random byte count outside limit" }
        return ByteArray(count).also(secureRandom::nextBytes)
    }

    /** RFC1952 stream with the same deterministic header policy as Go compress/gzip. */
    fun gzip(data: ByteArray, level: Int = -1): ByteArray {
        require(level in -2..9) { "Invalid compression level" }
        val deflater = Deflater(if (level == -2) 1 else level, true)
        if (level == -2) deflater.setStrategy(Deflater.HUFFMAN_ONLY)
        val out = ByteArrayOutputStream()
        // Node's zlib.gzipSync, used by the reference client, emits OS=19.
        // The marker is part of the signed body and must remain stable across
        // the Android and JavaScript implementations.
        out.write(byteArrayOf(31, -117, 8, 0, 0, 0, 0, 0, when (level) { 9 -> 2; 1 -> 4; else -> 0 }.toByte(), 19))
        try {
            deflater.setInput(data)
            deflater.finish()
            val buffer = ByteArray(8192)
            while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        } finally { deflater.end() }
        val crc = CRC32().also { it.update(data) }.value
        for (value in longArrayOf(crc, data.size.toLong())) repeat(4) { out.write((value ushr (it * 8)).toInt() and 255) }
        return out.toByteArray()
    }

    fun gunzip(data: ByteArray, maxBytes: Int = 5 * 1024 * 1024): ByteArray {
        require(maxBytes in 0..16 * 1024 * 1024)
        return GZIPInputStream(ByteArrayInputStream(data)).use { input ->
            val out = ByteArrayOutputStream(minOf(maxBytes, 8192))
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer, 0, minOf(buffer.size, maxBytes - out.size() + 1))
                if (n == -1) break
                require(out.size() + n <= maxBytes) { "Decompressed content exceeds limit" }
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
    }

    fun hex(text: String): ByteArray {
        require(text.length % 2 == 0) { "Invalid hexadecimal data" }
        return ByteArray(text.length / 2) { i ->
            val a = text[i * 2].digitToIntOrNull(16) ?: throw IllegalArgumentException("Invalid hexadecimal data")
            val b = text[i * 2 + 1].digitToIntOrNull(16) ?: throw IllegalArgumentException("Invalid hexadecimal data")
            ((a shl 4) or b).toByte()
        }
    }

    fun hex(data: ByteArray): String = buildString(data.size * 2) {
        val alphabet = "0123456789abcdef"
        for (b in data) { append(alphabet[(b.toInt() ushr 4) and 15]); append(alphabet[b.toInt() and 15]) }
    }
}
