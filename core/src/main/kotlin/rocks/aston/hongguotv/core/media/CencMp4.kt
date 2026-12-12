package rocks.aston.hongguotv.core.media

import java.io.IOException
import java.io.RandomAccessFile
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Byte-for-byte port of the existing minireel MP4/CENC path. Offsets never change. */
internal object CencMp4 {
    const val MAX_SAMPLES = 1_000_000
    const val MAX_MOOV = 16 * 1024 * 1024
    const val MAX_FILE = 512L * 1024 * 1024

    data class Box(val start: Int, val size: Int, val header: Int, val type: String) {
        val payload: Int get() = start + header
        val end: Int get() = start + size
    }
    data class Sample(val offset: Long, val size: Int, val iv: ByteArray)
    data class Index(val patchedPrefix: ByteArray, val samples: List<Sample>)
    data class MoovEnd(val offset: Int, val complete: Boolean)

    fun boxes(data: ByteArray, start: Int = 0, end: Int = data.size): List<Box> {
        checkMedia(start >= 0 && end in start..data.size, "invalid MP4 bounds")
        val result = mutableListOf<Box>()
        var offset = start
        while (end - offset >= 8) {
            val size32 = uint32(data, offset)
            val header = if (size32 == 1L) 16 else 8
            val size = when (size32) {
                0L -> (end - offset).toLong()
                1L -> {
                    checkMedia(end - offset >= 16, "truncated MP4 extended box")
                    uint64(data, offset + 8)
                }
                else -> size32
            }
            checkMedia(size >= header && size <= end.toLong() - offset, "invalid MP4 box size")
            result += Box(offset, size.toInt(), header, fourcc(data, offset + 4))
            offset += size.toInt()
        }
        checkMedia(offset == end, "unaligned MP4 box table")
        return result
    }

    private fun child(data: ByteArray, parent: Box, type: String): Box? =
        try { boxes(data, parent.payload, parent.end).firstOrNull { it.type == type } }
        catch (_: MediaFormatException) { null }

    private fun path(data: ByteArray, parent: Box, vararg types: String): Box? {
        var current = parent
        for (type in types) current = child(data, current, type) ?: return null
        return current
    }

    /** Partial probe only accepts initialization before mdat; returned offset can exceed probe size. */
    fun findMoovEnd(data: ByteArray, total: Long): MoovEnd {
        checkMedia(total in 1..MAX_FILE, "invalid MP4 length")
        var offset = 0L
        while (offset + 8 <= data.size) {
            val size32 = uint32(data, offset.toInt())
            val header = if (size32 == 1L) 16 else 8
            if (size32 == 1L && offset + 16 > data.size) return MoovEnd(0, false)
            val size = when (size32) {
                0L -> total - offset
                1L -> uint64(data, offset.toInt() + 8)
                else -> size32
            }
            checkMedia(size >= header && size <= total - offset, "invalid top-level MP4 box")
            when (fourcc(data, offset.toInt() + 4)) {
                "moov" -> {
                    checkMedia(size <= MAX_MOOV && offset + size <= MAX_MOOV, "MP4 moov exceeds limit")
                    return MoovEnd((offset + size).toInt(), offset + size <= data.size)
                }
                "mdat" -> throw MediaFormatException("MP4 moov follows media data")
            }
            if (offset + size > data.size) return MoovEnd(0, false)
            offset += size
        }
        checkMedia(data.size.toLong() < total, "MP4 has no complete moov box")
        return MoovEnd(0, false)
    }

    fun index(prefix: ByteArray, key: ByteArray, total: Long, fullFile: Boolean = false): Index {
        checkMedia(total in 1..MAX_FILE, "invalid MP4 length")
        val data = if (fullFile) prefix else prefix.copyOf()
        val moov = boxes(data).firstOrNull { it.type == "moov" }
            ?: throw MediaFormatException("MP4 has no moov box")
        val samples = mutableListOf<Sample>()
        var tracks = 0
        for (track in boxes(data, moov.payload, moov.end)) {
            if (track.type != "trak") continue
            val stbl = path(data, track, "mdia", "minf", "stbl") ?: continue
            val senc = child(data, stbl, "senc") ?: continue
            checkMedia(key.size == 16, "encrypted track has no CENC key")
            val next = trackSamples(data, stbl, senc)
            if (fullFile && next.isEmpty()) continue
            checkMedia(next.size <= MAX_SAMPLES - samples.size, "MP4 sample limit exceeded")
            for (sample in next) checkMedia(
                sample.offset >= 0 && (if (fullFile) sample.size >= 0 else sample.size > 0) &&
                    sample.offset <= total && sample.size <= total - sample.offset,
                "MP4 sample is outside the source file",
            )
            samples += next
            patchSampleEntries(data, stbl)
            tracks++
        }
        checkMedia(key.isEmpty() || tracks > 0, "MP4 has no supported senc samples")
        return Index(data, samples.sortedBy { it.offset })
    }

    /** Full mode uses bounded random access rather than allocating a second 512MiB copy. */
    fun decryptFile(file: File, key: ByteArray, checkCancelled: () -> Unit = {}) {
        checkMedia(key.size == 16, "CENC key must be 16 bytes")
        RandomAccessFile(file, "rw").use { media ->
            checkMedia(media.length() in 1..MAX_FILE, "invalid MP4 length")
            var offset = 0L
            var moovOffset = -1L
            var moov: ByteArray? = null
            while (offset + 8 <= media.length()) {
                checkCancelled()
                media.seek(offset)
                val headerBytes = ByteArray(16)
                media.readFully(headerBytes, 0, 8)
                val size32 = uint32(headerBytes, 0)
                val header = if (size32 == 1L) 16 else 8
                checkMedia(media.length() - offset >= header, "truncated MP4 extended box")
                if (header == 16) media.readFully(headerBytes, 8, 8)
                val size = when (size32) {
                    0L -> media.length() - offset
                    1L -> uint64(headerBytes, 8)
                    else -> size32
                }
                checkMedia(size >= header && size <= media.length() - offset, "invalid MP4 box size")
                if (fourcc(headerBytes, 4) == "moov" && moov == null) {
                    // The 16MiB prefix cap belongs to Range. Whole-file fallback
                    // retains the old 512MiB file limit for larger valid moov boxes.
                    checkMedia(size <= MAX_FILE, "MP4 moov exceeds file limit")
                    moov = ByteArray(size.toInt())
                    media.seek(offset)
                    media.readFully(moov)
                    moovOffset = offset
                }
                offset += size
            }
            checkMedia(offset == media.length(), "unaligned MP4 box table")
            val metadata = moov ?: throw MediaFormatException("MP4 has no moov box")
            val index = index(metadata, key, media.length(), fullFile = true)
            checkMedia(index.samples.isNotEmpty(), "MP4 has no supported senc samples")
            for (sample in index.samples) {
                var done = 0
                while (done < sample.size) {
                    checkCancelled()
                    val buffer = ByteArray(minOf(512 * 1024, sample.size - done))
                    media.seek(sample.offset + done)
                    media.readFully(buffer)
                    decryptFragment(buffer, key, sample.iv, done.toLong())
                    media.seek(sample.offset + done)
                    media.write(buffer)
                    done += buffer.size
                }
            }
            checkCancelled()
            media.seek(moovOffset)
            media.write(index.patchedPrefix)
            media.fd.sync()
        }
    }

    fun decryptFragment(data: ByteArray, key: ByteArray, iv: ByteArray, offset: Long) {
        checkMedia(key.size == 16 && offset >= 0 && (iv.size == 8 || iv.size == 16), "unsupported CENC range IV/key")
        val counter = ByteArray(16)
        iv.copyInto(counter)
        var blocks = offset / 16
        for (i in counter.lastIndex downTo 0) {
            if (blocks == 0L) break
            val value = (counter[i].toInt() and 255) + (blocks and 255).toInt()
            counter[i] = value.toByte()
            blocks = (blocks ushr 8) + (value ushr 8)
        }
        checkMedia(blocks == 0L, "CENC counter overflow")
        val skip = (offset % 16).toInt()
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(counter))
        // Some JCE providers buffer a short update. Consume the skipped keystream
        // and the fragment together, then discard only the synthetic prefix.
        val input = ByteArray(skip + data.size)
        data.copyInto(input, skip)
        val output = cipher.doFinal(input)
        output.copyInto(data, 0, skip, output.size)
    }

    fun transform(data: ByteArray, absoluteStart: Long, index: Index, key: ByteArray): ByteArray {
        val end = absoluteStart + data.size
        val prefixEnd = minOf(end, index.patchedPrefix.size.toLong())
        if (prefixEnd > absoluteStart) index.patchedPrefix.copyInto(
            data, 0, absoluteStart.toInt(), prefixEnd.toInt(),
        )
        var low = 0
        var high = index.samples.size
        while (low < high) {
            val mid = (low + high) ushr 1
            val sample = index.samples[mid]
            if (sample.offset + sample.size <= absoluteStart) low = mid + 1 else high = mid
        }
        for (i in low until index.samples.size) {
            val sample = index.samples[i]
            if (sample.offset >= end) break
            val from = maxOf(absoluteStart, sample.offset)
            val to = minOf(end, sample.offset + sample.size)
            if (to <= from) continue
            val fragment = data.copyOfRange((from - absoluteStart).toInt(), (to - absoluteStart).toInt())
            decryptFragment(fragment, key, sample.iv, from - sample.offset)
            fragment.copyInto(data, (from - absoluteStart).toInt())
        }
        return data
    }

    private fun trackSamples(data: ByteArray, stbl: Box, senc: Box): List<Sample> {
        val stsc = child(data, stbl, "stsc") ?: throw MediaFormatException("MP4 track has no stsc")
        val stsz = child(data, stbl, "stsz") ?: throw MediaFormatException("MP4 track has no stsz")
        val offsetsBox = child(data, stbl, "stco") ?: child(data, stbl, "co64")
            ?: throw MediaFormatException("MP4 track has no chunk offsets")
        val offsetsCount = tableCount(data, offsetsBox, 4)
        val offsetWidth = if (offsetsBox.type == "co64") 8 else 4
        bounds(offsetsBox, offsetsBox.payload + 8, offsetsCount.toLong() * offsetWidth)
        val offsets = LongArray(offsetsCount) { i ->
            if (offsetWidth == 8) uint64(data, offsetsBox.payload + 8 + i * 8)
            else uint32(data, offsetsBox.payload + 8 + i * 4)
        }
        bounds(stsz, stsz.payload, 12)
        val constant = uint32(data, stsz.payload + 4)
        val count = boundedCount(uint32(data, stsz.payload + 8))
        if (constant == 0L) bounds(stsz, stsz.payload + 12, count.toLong() * 4)
        val sizes = IntArray(count) { i ->
            val size = if (constant != 0L) constant else uint32(data, stsz.payload + 12 + i * 4)
            checkMedia(size <= Int.MAX_VALUE, "MP4 sample is too large")
            size.toInt()
        }
        val entriesCount = tableCount(data, stsc, 4)
        checkMedia(entriesCount > 0, "empty stsc")
        bounds(stsc, stsc.payload + 8, entriesCount.toLong() * 12)
        val entries = List(entriesCount) { i ->
            val at = stsc.payload + 8 + i * 12
            uint32(data, at) to uint32(data, at + 4)
        }
        val positions = LongArray(count)
        var sampleIndex = 0
        for ((chunkIndex, chunkOffset) in offsets.withIndex()) {
            if (sampleIndex == count) break
            var entry = entries.last()
            for (candidate in entries) if (candidate.first <= chunkIndex + 1L) entry = candidate
            var position = chunkOffset
            var inChunk = 0L
            while (inChunk < entry.second && sampleIndex < count) {
                positions[sampleIndex] = position
                checkMedia(position <= Long.MAX_VALUE - sizes[sampleIndex], "MP4 sample offset overflow")
                position += sizes[sampleIndex]
                sampleIndex++
                inChunk++
            }
        }
        checkMedia(sampleIndex == count, "MP4 stsc sample count mismatch")
        bounds(senc, senc.payload, 8)
        val flags = uint32(data, senc.payload).toInt() and 0xffffff
        val ivCount = boundedCount(uint32(data, senc.payload + 4))
        checkMedia(ivCount == count, "senc count does not match samples")
        val ivSize = if (count > 0 && senc.end - senc.payload - 8L == count.toLong() * 16) 16 else 8
        var at = senc.payload + 8
        return List(count) { i ->
            bounds(senc, at, ivSize.toLong())
            val iv = data.copyOfRange(at, at + ivSize)
            at += ivSize
            if (flags and 2 != 0) throw MediaFormatException("subsample encrypted MP4 is not supported")
            Sample(positions[i], sizes[i], iv)
        }
    }

    private fun patchSampleEntries(data: ByteArray, stbl: Box) {
        val stsd = child(data, stbl, "stsd") ?: throw MediaFormatException("encrypted track has no stsd")
        val count = tableCount(data, stsd, 4)
        var position = stsd.payload + 8
        repeat(count) {
            bounds(stsd, position, 8)
            val size = uint32(data, position)
            checkMedia(size in 8..(stsd.end.toLong() - position), "invalid stsd entry")
            val type = fourcc(data, position + 4)
            val header = when (type) { "encv" -> 78; "enca" -> 28; else -> -1 }
            if (header >= 0) {
                val entry = Box(position, size.toInt(), 8, type)
                val children = if (entry.payload + header <= entry.end) {
                    try { boxes(data, entry.payload + header, entry.end) } catch (_: MediaFormatException) { emptyList() }
                } else emptyList()
                val sinf = children.firstOrNull { it.type == "sinf" }
                val frma = sinf?.let { child(data, it, "frma") }
                val original = if (frma != null && frma.end - frma.payload >= 4) fourcc(data, frma.payload) else ""
                val format = if (type == "enca") "mp4a" else original.takeIf { it in setOf("avc1", "hvc1", "hev1") } ?: "hvc1"
                format.toByteArray(Charsets.ISO_8859_1).copyInto(data, position + 4)
                for (box in children.filter { it.type == "sinf" }) {
                    "free".toByteArray().copyInto(data, box.start + 4)
                    data.fill(0, box.payload, box.end)
                }
            }
            position += size.toInt()
        }
    }

    private fun tableCount(data: ByteArray, box: Box, skip: Int): Int {
        bounds(box, box.payload + skip, 4)
        return boundedCount(uint32(data, box.payload + skip))
    }
    private fun boundedCount(count: Long): Int {
        checkMedia(count <= MAX_SAMPLES, "MP4 table exceeds sample limit")
        return count.toInt()
    }
    private fun bounds(box: Box, at: Int, size: Long) =
        checkMedia(at >= box.payload && size >= 0 && at <= box.end && size <= box.end.toLong() - at, "truncated ${box.type}")
    internal fun uint32(data: ByteArray, at: Int): Long {
        checkMedia(at >= 0 && data.size - at >= 4, "truncated MP4 integer")
        return (0..3).fold(0L) { acc, i -> (acc shl 8) or (data[at + i].toLong() and 255) }
    }
    private fun uint64(data: ByteArray, at: Int): Long {
        checkMedia(at >= 0 && data.size - at >= 8 && data[at] >= 0, "MP4 integer exceeds supported range")
        return (0..7).fold(0L) { acc, i -> (acc shl 8) or (data[at + i].toLong() and 255) }
    }
    private fun fourcc(data: ByteArray, at: Int) = String(data, at, 4, Charsets.ISO_8859_1)
    private fun checkMedia(condition: Boolean, message: String) {
        if (!condition) throw MediaFormatException(message)
    }
}

internal class MediaFormatException(message: String) : IOException(message)
