package rocks.aston.hongguotv.core.media

/** A single inclusive byte range. Multiple ranges are intentionally unsupported. */
internal data class ByteRange(val start: Long, val end: Long, val partial: Boolean) {
    val size: Long get() = end - start + 1

    companion object {
        fun parse(value: String?, length: Long): ByteRange {
            if (value.isNullOrBlank()) return ByteRange(0, length - 1, false)
            if (length <= 0 || !value.startsWith("bytes=") || ',' in value) throw UnsatisfiableRange()
            val parts = value.removePrefix("bytes=").split('-')
            if (parts.size != 2) throw UnsatisfiableRange()
            fun number(s: String): Long = s.takeIf { it.matches(Regex("[+]?[0-9]+")) }?.toLongOrNull()
                ?: throw UnsatisfiableRange()
            if (parts[0].isEmpty()) {
                val suffix = number(parts[1]).takeIf { it > 0 } ?: throw UnsatisfiableRange()
                return ByteRange(length - minOf(suffix, length), length - 1, true)
            }
            val start = number(parts[0]).takeIf { it in 0 until length } ?: throw UnsatisfiableRange()
            val end = if (parts[1].isEmpty()) length - 1 else number(parts[1])
            if (end < start) throw UnsatisfiableRange()
            return ByteRange(start, minOf(end, length - 1), true)
        }
    }
}

internal data class ContentRange(val start: Long, val end: Long, val total: Long) {
    companion object {
        private val pattern = Regex("bytes ([+]?[0-9]+)-([+]?[0-9]+)/([+]?[0-9]+)")
        fun parse(value: String?): ContentRange? {
            val match = pattern.matchEntire(value?.trim().orEmpty()) ?: return null
            val values = match.groupValues.drop(1).map { it.toLongOrNull() ?: return null }
            return ContentRange(values[0], values[1], values[2]).takeIf { it.start >= 0 && it.end >= it.start && it.total > it.end }
        }
    }
}

internal class UnsatisfiableRange : IllegalArgumentException("invalid byte range")
