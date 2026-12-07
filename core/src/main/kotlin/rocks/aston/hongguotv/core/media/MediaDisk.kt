package rocks.aston.hongguotv.core.media

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only this component's marked, unlocked process directories may be reclaimed. */
internal class MediaDisk(private val cacheDirectory: File) : AutoCloseable {
    private var root: File? = null
    private var channel: FileChannel? = null
    private var lock: FileLock? = null

    @Synchronized fun directory(token: String): File {
        val current = root ?: createRoot().also { root = it }
        return File(current, token).apply {
            if (!mkdir() && !isDirectory) throw IOException("cannot create media cache entry")
        }
    }

    private fun createRoot(): File {
        val base = File(cacheDirectory, "native-media-v1")
        if (!base.mkdirs() && !base.isDirectory) throw IOException("cannot create media cache")
        if (Files.isSymbolicLink(base.toPath()) || base.canonicalFile.parentFile != cacheDirectory.canonicalFile)
            throw IOException("invalid media cache root")
        val current = Files.createTempDirectory(base.toPath(), "session-").toFile()
        val lease = File(current, ".lease").toPath()
        val newChannel = FileChannel.open(lease, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        try {
            val newLock = newChannel.tryLock() ?: throw IOException("cannot lock media cache")
            channel = newChannel
            lock = newLock
        } catch (error: Exception) {
            newChannel.close()
            deleteMediaDirectory(current)
            throw error
        }
        base.listFiles()?.forEach { old ->
            if (old == current || !old.name.startsWith("session-") || Files.isSymbolicLink(old.toPath()) || !old.isDirectory)
                return@forEach
            val marker = File(old, ".lease").toPath()
            if (Files.isSymbolicLink(marker) || !Files.isRegularFile(marker)) return@forEach
            try {
                FileChannel.open(marker, StandardOpenOption.WRITE).use { oldChannel ->
                    val oldLock = try { oldChannel.tryLock() } catch (_: Exception) { null }
                    if (oldLock != null) oldLock.use { deleteMediaDirectory(old) }
                }
            } catch (_: IOException) { /* another live process or a removed directory */ }
        }
        return current
    }

    @Synchronized override fun close() {
        try { root?.let(::deleteMediaDirectory) }
        finally {
            lock?.release()
            channel?.close()
            root = null
            lock = null
            channel = null
        }
    }
}

internal fun deleteMediaDirectory(directory: File) {
    if (!Files.exists(directory.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
    Files.walkFileTree(directory.toPath(), object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            Files.deleteIfExists(file)
            return FileVisitResult.CONTINUE
        }
        override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
            if (error != null) throw error
            Files.deleteIfExists(dir)
            return FileVisitResult.CONTINUE
        }
    })
}

internal class FileMediaBytes(private val file: File) : MediaBytes {
    override val byteLength: Long = file.length()
    override val validator: String = "\"${UUID.randomUUID()}\""
    override val cachedBytes: Long get() = byteLength
    val available: Boolean get() = file.isFile && file.length() == byteLength
    override suspend fun read(start: Long, end: Long): ByteArray = withContext(Dispatchers.IO) {
        if (start < 0 || end < start || end >= byteLength || end - start >= RangeSource.CHUNK_BYTES)
            invalid(MediaStage.RANGE_READ)
        RandomAccessFile(file, "r").use { input ->
            if (input.length() != byteLength) invalid(MediaStage.RANGE_READ)
            input.seek(start)
            ByteArray((end - start + 1).toInt()).also(input::readFully)
        }
    }
}
