package rocks.aston.hongguotv.feature.settings.platform

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import rocks.aston.hongguotv.core.model.AppRelease
import rocks.aston.hongguotv.core.model.SavedApk
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** The repository verifies package/version/signers first; every exported byte is checked again here. */
internal class NativeApkExporter(private val resolver: ContentResolver) {
    suspend fun save(source: File, release: AppRelease, destination: Uri): SavedApk {
        require(destination.scheme == "content") { "请选择系统文件保存位置" }
        try {
            currentCoroutineContext().ensureActive()
            val expected = release.sizeBytes ?: throw IOException("安装包大小无效")
            if (!source.isFile || source.length() != expected) throw IOException("安装包大小不匹配")
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            val output = resolver.openOutputStream(destination, "w") ?: throw IOException("保存位置不可用")
            output.use { target -> FileInputStream(source).use { input ->
                val buffer = ByteArray(32768)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    bytes += count
                    if (bytes > expected) throw IOException("安装包大小不匹配")
                    target.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                }
                if (bytes != expected || digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } != release.sha256) throw IOException("保存校验失败")
                target.flush()
                (target as? FileOutputStream)?.fd?.sync()
            } }
            currentCoroutineContext().ensureActive()
            val name = resolver.query(destination, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }?.takeIf { it.isNotBlank() } ?: "hongguo-tv-mpv-${release.versionName}.apk"
            currentCoroutineContext().ensureActive()
            return SavedApk(name, destination.toString(), bytes)
        } catch (failure: Exception) {
            discard(destination)
            throw failure
        }
    }

    fun discard(destination: Uri) { runCatching { resolver.delete(destination, null, null) } }
}
