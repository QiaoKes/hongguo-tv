package rocks.aston.hongguotv.core.media

import org.junit.Assert.*
import org.junit.Test

class ByteRangesTest {
    @Test fun `single open suffix and clipped ranges preserve Go semantics`() {
        val cases = mapOf("" to ByteRange(0, 99, false), "bytes=5-9" to ByteRange(5, 9, true),
            "bytes=90-" to ByteRange(90, 99, true), "bytes=-10" to ByteRange(90, 99, true),
            "bytes=0-999" to ByteRange(0, 99, true), "bytes=-999" to ByteRange(0, 99, true),
            "bytes=+5-+9" to ByteRange(5, 9, true))
        for ((text, expected) in cases) assertEquals(text, expected, ByteRange.parse(text, 100))
        for (text in listOf("bytes=100-", "bytes=1-2,4-5", "bytes=2-1", "bytes=-0", "bytes=-", "bytes= 1-2", "bytes=9223372036854775808-")) {
            try { ByteRange.parse(text, 100); fail(text) } catch (_: UnsatisfiableRange) { }
        }
        assertEquals(ContentRange(0, 5, 6), ContentRange.parse(" bytes 0-5/6 "))
        for (text in listOf("bytes */10", "bytes 0-6/6", "bytes 2-1/6", "items 0-5/6", "bytes 0-5/*")) assertNull(text, ContentRange.parse(text))
    }
}
