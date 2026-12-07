package rocks.aston.hongguotv.core.data.storage

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import rocks.aston.hongguotv.core.model.AppException
import rocks.aston.hongguotv.core.model.AppFailure
import rocks.aston.hongguotv.core.model.FailureKind

/** One serialized writer per private data directory, including independently constructed clients. */
class AtomicJsonStore(
    val directory: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val beforeReplace: (File) -> Unit = {},
) {
    enum class Durability { SYNC, ATOMIC }
    data class Change(val relativePath: String)

    private val root = directory.canonicalFile
    private val coordinator = coordinators.computeIfAbsent(root.path) { Coordinator() }
    private val gate = coordinator.gate
    private val mutableChanges = coordinator.changes
    val changes: SharedFlow<Change> = mutableChanges.asSharedFlow()

    suspend fun read(relativePath: String, missing: () -> JsonObject = { JsonObject(emptyMap()) }): JsonObject =
        withContext(dispatcher) { gate.withLock { readLocked(resolve(relativePath), missing) } }

    suspend fun write(
        relativePath: String,
        value: JsonObject,
        durability: Durability = Durability.SYNC,
        validate: (JsonObject) -> Unit = {},
    ): JsonObject = update(relativePath, durability = durability, validate = validate) { value }

    /** Transform, schema validation, outbox and membership changes commit as one atomic file. */
    suspend fun update(
        relativePath: String,
        missing: () -> JsonObject = { JsonObject(emptyMap()) },
        durability: Durability = Durability.SYNC,
        validate: (JsonObject) -> Unit = {},
        transform: (JsonObject) -> JsonObject,
    ): JsonObject = withContext(dispatcher) {
        gate.withLock {
            val path = resolve(relativePath)
            val before = readLocked(path, missing)
            val after = transform(before)
            validate(after)
            currentCoroutineContext().ensureActive()
            if (before != after || !path.exists()) {
                persistLocked(path, after, durability)
                mutableChanges.tryEmit(Change(relativePath))
            }
            after
        }
    }

    /** Reads a consistent set for migration or a guest/account merge; no disk writes in callback. */
    suspend fun readAll(paths: List<String>): Map<String, JsonObject?> = withContext(dispatcher) {
        gate.withLock {
            paths.associateWith { name -> resolve(name).let { if (it.exists()) readLocked(it) { JsonObject(emptyMap()) } else null } }
        }
    }

    fun exists(relativePath: String): Boolean = resolve(relativePath).isFile

    private fun resolve(relativePath: String): File {
        if (relativePath.isBlank() || relativePath.startsWith('/') || relativePath.contains('\\') ||
            relativePath.split('/').any { it.isEmpty() || it == "." || it == ".." }) invalidStorePath()
        val path = File(root, relativePath).canonicalFile
        if (!path.path.startsWith(root.path + File.separator)) invalidStorePath()
        return path
    }

    private fun readLocked(path: File, missing: () -> JsonObject): JsonObject {
        if (!path.exists()) return missing()
        return try {
            json.parseToJsonElement(path.readText(Charsets.UTF_8)) as? JsonObject ?: storageFailure()
        } catch (error: AppException) {
            throw error
        } catch (_: SerializationException) {
            storageFailure("保存的数据格式无效，请保留应用数据并重试")
        } catch (_: IllegalArgumentException) {
            storageFailure("保存的数据格式无效，请保留应用数据并重试")
        } catch (_: java.io.IOException) {
            storageFailure("读取本地记录失败")
        }
    }

    private fun persistLocked(path: File, value: JsonObject, durability: Durability) {
        var temporary: File? = null
        try {
            if (!path.parentFile!!.isDirectory && !path.parentFile!!.mkdirs()) storageFailure()
            val temp = File.createTempFile(".native-store-", ".tmp", path.parentFile)
            temporary = temp
            runCatching {
                Files.setPosixFilePermissions(temp.toPath(), setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
            }
            FileOutputStream(temp).use { output ->
                output.write(value.toString().toByteArray(Charsets.UTF_8))
                output.flush()
                if (durability == Durability.SYNC) output.fd.sync()
            }
            // Injected only by tests: simulate power/disk failure before the atomic commit.
            beforeReplace(temp)
            Files.move(temp.toPath(), path.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (error: AppException) {
            throw error
        } catch (_: java.io.IOException) {
            storageFailure()
        } finally {
            temporary?.delete()
        }
    }

    companion object {
        private class Coordinator {
            val gate = Mutex()
            val changes = MutableSharedFlow<Change>(extraBufferCapacity = 64)
        }
        private val coordinators = ConcurrentHashMap<String, Coordinator>()
        internal val json = Json { isLenient = false; ignoreUnknownKeys = false }
    }
}

fun storageFailure(message: String = "保存本地记录失败"): Nothing =
    throw AppException(AppFailure(FailureKind.STORAGE, message, code = "LOCAL_STORAGE"))

private fun invalidStorePath(): Nothing =
    throw AppException(AppFailure(FailureKind.INVALID_INPUT, "存储路径无效", code = "STORE_PATH"))
