package rocks.aston.hongguotv.core.media

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class MediaDiskTest {
    @Test fun `stale cleanup respects live locks markers and symlinks`() {
        val cache = Files.createTempDirectory("media-disk-test-").toFile()
        val outside = Files.createTempDirectory("media-disk-outside-").toFile()
        val base = File(cache, "native-media-v1").apply { mkdir() }
        val keep = File(outside, "keep.txt").apply { writeText("durable unrelated file") }
        val stale = File(base, "session-stale").apply { mkdir(); File(this, ".lease").writeBytes(ByteArray(0)) }
        Files.createSymbolicLink(File(stale, "link").toPath(), outside.toPath())
        val unmarked = File(base, "session-unmarked").apply { mkdir(); File(this, "keep.txt").writeText("unmarked") }
        val first = MediaDisk(cache)
        val second = MediaDisk(cache)
        try {
            val live = requireNotNull(first.directory("first").parentFile)
            assertFalse(stale.exists())
            second.directory("second")
            assertTrue(live.exists())
            assertTrue(unmarked.exists())
            assertTrue(keep.exists())
        } finally {
            first.close(); second.close(); deleteMediaDirectory(cache); deleteMediaDirectory(outside)
        }
    }

    @Test fun `cache root symlink never writes or deletes outside the selected cache`() {
        val cache = Files.createTempDirectory("media-disk-root-").toFile()
        val outside = Files.createTempDirectory("media-disk-root-outside-").toFile()
        Files.createSymbolicLink(File(cache, "native-media-v1").toPath(), outside.toPath())
        val disk = MediaDisk(cache)
        try {
            try { disk.directory("test"); fail("symlink cache accepted") } catch (_: IOException) { }
            assertTrue(outside.listFiles()!!.isEmpty())
        } finally { disk.close(); deleteMediaDirectory(cache); deleteMediaDirectory(outside) }
    }
}
