package rocks.aston.hongguotv.core.media

import java.nio.ByteBuffer
import java.nio.file.Files
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test

class CencMp4Test {
    @Test fun `full decrypt matches unchanged Go oracle byte for byte`() {
        for (name in GOLDENS) {
            val input = fixture(name)
            val file = Files.createTempFile("cenc-equivalence-", ".mp4").toFile()
            try {
                file.writeBytes(input)
                CencMp4.decryptFile(file, KEY)
                assertArrayEquals(name, fixture(name, clear = true), file.readBytes())
                assertEquals(input.size.toLong(), file.length())
            } finally { file.delete() }
        }
    }

    @Test fun `range prefix and arbitrary sample overlaps match Go full output`() {
        for (name in GOLDENS.filterNot { it.contains("tail") }) {
            val encrypted = fixture(name)
            val clear = fixture(name, clear = true)
            val moov = CencMp4.findMoovEnd(encrypted, encrypted.size.toLong())
            val index = CencMp4.index(encrypted.copyOf(moov.offset), KEY, encrypted.size.toLong())
            assertEquals(3, index.samples.size)
            for (start in encrypted.indices) {
                val end = minOf(encrypted.size, start + 19)
                val fragment = encrypted.copyOfRange(start, end)
                CencMp4.transform(fragment, start.toLong(), index, KEY)
                assertArrayEquals("$name byte $start", clear.copyOfRange(start, end), fragment)
            }
            assertFalse(String(index.patchedPrefix, Charsets.ISO_8859_1).contains("sinf"))
            assertTrue(String(index.patchedPrefix, Charsets.ISO_8859_1).contains("free"))
        }
    }

    @Test fun `CTR arbitrary offsets and counter carry match NIST vector`() {
        val key = hex("2b7e151628aed2a6abf7158809cf4f3c")
        val iv = hex("f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff")
        val plain = hex("6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e5130c81c46a35ce411e5fbc1191a0a52eff69f2445df4f9b17ad2b417be66c3710")
        val encrypted = hex("874d6191b620e3261bef6864990db6ce9806f66b7970fdff8617187bb9fffdff5ae4df3edbd5d35e5b4f09020db03eab1e031dda2fbe03d1792170a0f3009cee")
        for (offset in 0..plain.size - 1) {
            val end = minOf(offset + 9, plain.size)
            val fragment = encrypted.copyOfRange(offset, end)
            CencMp4.decryptFragment(fragment, key, iv, offset.toLong())
            assertArrayEquals("NIST offset $offset", plain.copyOfRange(offset, end), fragment)
        }
        val shortIv = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(shortIv + ByteArray(8)))
        }
        val bytes = ByteArray(80) { (it * 3 + 7).toByte() }
        val ciphertext = cipher.doFinal(bytes)
        for (offset in listOf(0, 1, 15, 16, 17, 31, 63)) {
            val fragment = ciphertext.copyOfRange(offset, offset + 9)
            CencMp4.decryptFragment(fragment, key, shortIv, offset.toLong())
            assertArrayEquals(bytes.copyOfRange(offset, offset + 9), fragment)
        }
        expectFormat { CencMp4.decryptFragment(ByteArray(1), key, ByteArray(16) { 0xff.toByte() }, 16) }
    }

    @Test fun `bounded parser rejects unsupported and truncated tables`() {
        val encrypted = fixture("hevc-stco-iv8")
        expectFormat { CencMp4.boxes(encrypted + byteArrayOf(1)) }
        expectFormat { CencMp4.boxes(byteArrayOf(0, 0, 0, 1, 109, 111, 111, 118)) }
        expectFormat { CencMp4.boxes(ByteBuffer.allocate(16).putInt(1).put("moov".toByteArray()).putLong(-1).array()) }
        expectFormat { CencMp4.findMoovEnd(fixture("hevc-tail-moov"), fixture("hevc-tail-moov").size.toLong()) }
        expectFormat { CencMp4.index(encrypted, ByteArray(0), encrypted.size.toLong()) }
        val countOverflow = encrypted.copyOf()
        val stsz = locate(countOverflow, "stsz")
        ByteBuffer.wrap(countOverflow).putInt(stsz + 12, CencMp4.MAX_SAMPLES + 1)
        expectFormat { CencMp4.index(countOverflow, KEY, countOverflow.size.toLong()) }
        val subsample = encrypted.copyOf()
        val senc = locate(subsample, "senc")
        subsample[senc + 7] = 2
        expectFormat { CencMp4.index(subsample, KEY, subsample.size.toLong()) }
        val outside = encrypted.copyOf()
        val stco = locate(outside, "stco")
        ByteBuffer.wrap(outside).putInt(stco + 12, outside.size + 1)
        expectFormat { CencMp4.index(outside, KEY, outside.size.toLong()) }
    }

    @Test fun `full decrypt validates trailing top level boxes before touching bytes`() {
        val input = fixture("hevc-stco-iv8") + byteArrayOf(1)
        val file = Files.createTempFile("cenc-invalid-", ".mp4").toFile()
        try {
            file.writeBytes(input)
            expectFormat { CencMp4.decryptFile(file, KEY) }
            assertArrayEquals(input, file.readBytes())
        } finally { file.delete() }
    }

    @Test fun `full decrypt observes cancellation before mutating samples`() {
        val input = fixture("hevc-stco-iv8")
        val file = Files.createTempFile("cenc-cancel-", ".mp4").toFile()
        try {
            file.writeBytes(input)
            try { CencMp4.decryptFile(file, KEY) { throw java.util.concurrent.CancellationException() }; fail("not canceled") }
            catch (_: java.util.concurrent.CancellationException) { }
            assertArrayEquals(input, file.readBytes())
        } finally { file.delete() }
    }

    @Test fun `full fallback accepts moov beyond the Range prefix limit`() {
        val padding = ByteBuffer.allocate(CencMp4.MAX_MOOV + 8).putInt(CencMp4.MAX_MOOV + 8)
            .put("free".toByteArray()).array()
        fun padded(clear: Boolean): ByteArray {
            val input = fixture("hevc-stco-iv8", clear)
            val moov = CencMp4.boxes(input).first { it.type == "moov" }
            val result = input.copyOfRange(0, moov.end) + padding + input.copyOfRange(moov.end, input.size)
            val buffer = ByteBuffer.wrap(result)
            buffer.putInt(moov.start, moov.size + padding.size)
            val stco = locate(result, "stco")
            for (offset in listOf(stco + 12, stco + 16)) buffer.putInt(offset, buffer.getInt(offset) + padding.size)
            return result
        }
        val encrypted = padded(false)
        expectFormat { CencMp4.findMoovEnd(encrypted.copyOf(65536), encrypted.size.toLong()) }
        val file = Files.createTempFile("cenc-large-moov-", ".mp4").toFile()
        try {
            file.writeBytes(encrypted)
            CencMp4.decryptFile(file, KEY)
            assertArrayEquals(padded(true), file.readBytes())
        } finally { file.delete() }
    }

    companion object {
        val KEY = ByteArray(16) { 0x29 }
        val GOLDENS = listOf("hevc-stco-iv8", "avc-co64-iv16", "audio-stco-iv8", "hevc-tail-moov")
        fun fixture(name: String, clear: Boolean = false): ByteArray =
            checkNotNull(CencMp4Test::class.java.getResourceAsStream("/media/$name.${if (clear) "clear" else "encrypted"}.bin")).use { it.readBytes() }
        private fun hex(value: String) = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        private fun locate(bytes: ByteArray, type: String): Int = String(bytes, Charsets.ISO_8859_1).indexOf(type).also { check(it >= 0) }
        private fun expectFormat(action: () -> Unit) {
            try { action(); fail("unsupported MP4 accepted") } catch (_: MediaFormatException) { }
        }
    }
}
