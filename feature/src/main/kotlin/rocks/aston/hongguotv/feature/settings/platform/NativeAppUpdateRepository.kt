package rocks.aston.hongguotv.feature.settings.platform

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rocks.aston.hongguotv.core.model.*
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

class NativeAppUpdateRepository(context: Context, private val scope: CoroutineScope) : AppUpdateRepository {
    private val context = context.applicationContext
    private val manager = this.context.packageManager
    private val installed = manager.getPackageInfo(this.context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
    private val preferences = this.context.getSharedPreferences(UPDATE_PREFERENCES, Context.MODE_PRIVATE)
    private val directory = File(this.context.cacheDir, "updates")
    private val exporter = NativeApkExporter(this.context.contentResolver)
    private val http = PublicUpdateHttp(installed.versionName.orEmpty())
    private val lock = Mutex()
    private val generation = AtomicLong()
    private var downloadJob: Job? = null
    private val mutable = MutableStateFlow(AppUpdateState(installed.versionName.orEmpty(), installed.longVersionCode, "mpv", canRequestPackageInstalls = manager.canRequestPackageInstalls()))
    override val state = mutable.asStateFlow()
    private val initialized = scope.launch(Dispatchers.IO) {
        directory.mkdirs()
        directory.listFiles()?.filter { it.extension == "part" }?.forEach { it.delete() }
        val cached = preferences.getString("manifest", null)
        if (cached != null) runCatching {
            val release = parse(cached.toByteArray())
            if (release.versionCode > installed.longVersionCode) {
                val file = apkFile(release)
                val previous = File(this@NativeAppUpdateRepository.context.cacheDir, "app-updates/update.apk")
                if (!file.exists() && previous.isFile && runCatching { verify(previous, release) }.isSuccess) {
                    FileInputStream(previous).use { input -> FileOutputStream(file).use { output -> input.copyTo(output); output.fd.sync() } }
                }
                val verified = if (file.isFile) runCatching { verify(file, release); VerifiedApk(file.absolutePath, release, System.currentTimeMillis()) }.getOrNull() else null
                mutable.update { it.copy(release = release, phase = if (verified != null) AppUpdatePhase.READY else AppUpdatePhase.AVAILABLE, verifiedApk = verified) }
            }
        }
        directory.listFiles()?.filter { it.extension == "apk" && it.absolutePath != mutable.value.verifiedApk?.path }?.forEach { it.delete() }
        val pendingTarget = preferences.getLong("native_install_target", -1)
        if (pendingTarget <= installed.longVersionCode || pendingTarget != state.value.verifiedApk?.release?.versionCode) {
            preferences.edit().remove("native_install_target").remove("native_waiting_permission").remove("install_result").commit()
        }
        // Old Java pending intents must not resume through the replacement application shell.
        preferences.edit().remove("waiting_permission").remove("waiting_installer").remove("install_status").remove("install_message").commit()
    }
    init {
        scope.launch {
            initialized.join()
            if (this@NativeAppUpdateRepository.context.packageName == NativeUpdatePolicy.PACKAGE && NativeUpdatePolicy.automaticCheckDue(System.currentTimeMillis(), preferences.getLong("last_auto_attempt", 0))) {
                preferences.edit().putLong("last_auto_attempt", System.currentTimeMillis()).commit()
                try { check() } catch (cancel: CancellationException) { throw cancel } catch (_: AppException) { /* state exposes the safe error; never interrupt playback. */ }
            }
        }
    }
    override suspend fun check() {
        initialized.join()
        lock.withLock {
            if (state.value.phase == AppUpdatePhase.INSTALLING) return@withLock
            if (context.packageName != NativeUpdatePolicy.PACKAGE) fail(FailureKind.PERMISSION, "调试版不覆盖更新，请使用正式版")
            mutable.update { it.copy(phase = AppUpdatePhase.CHECKING, failure = null) }
            withContext(Dispatchers.IO) {
                var release: AppRelease? = null
                var document: ByteArray? = null
                for (source in NativeUpdatePolicy.sources(NativeUpdatePolicy.MANIFEST + "?check=" + System.currentTimeMillis())) {
                    try { val bytes = http.read(source, 65536); release = parse(bytes); document = bytes; break }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { currentCoroutineContext().ensureActive() }
                }
                val target = release ?: fail(FailureKind.NETWORK, "暂时无法连接更新服务，请稍后重试")
                if (!preferences.edit().putString("manifest", document!!.toString(Charsets.UTF_8)).commit()) fail(FailureKind.STORAGE, "版本信息未能保存，请重试")
                val verified = state.value.verifiedApk?.takeIf { it.release == target && File(it.path).isFile }
                mutable.update { it.copy(phase = when { target.versionCode <= installed.longVersionCode -> AppUpdatePhase.CURRENT; verified != null -> AppUpdatePhase.READY; else -> AppUpdatePhase.AVAILABLE }, release = target, verifiedApk = verified, failure = null) }
            }
        }
    }
    override suspend fun download() {
        initialized.join()
        lock.withLock {
            val release = state.value.release ?: fail(FailureKind.INVALID_INPUT, "请先检查更新")
            if (release.versionCode <= installed.longVersionCode) fail(FailureKind.INVALID_INPUT, "当前版本无需更新")
            val epoch = generation.incrementAndGet()
            downloadJob = currentCoroutineContext()[Job]
            mutable.update { it.copy(phase = AppUpdatePhase.DOWNLOADING, downloadedBytes = 0, totalBytes = release.sizeBytes, failure = null, verifiedApk = null) }
            val partial = File(directory, "download.part")
            try {
                withContext(Dispatchers.IO) {
                    directory.mkdirs()
                    val apk = apkFile(release)
                    if (apk.isFile && runCatching { verify(apk, release) }.isSuccess) {
                        mutable.update { it.copy(phase = AppUpdatePhase.READY, verifiedApk = VerifiedApk(apk.absolutePath, release, System.currentTimeMillis()), downloadedBytes = apk.length()) }
                        return@withContext
                    }
                    var complete = false
                    for (source in NativeUpdatePolicy.sources(release.downloadUrl)) {
                        currentCoroutineContext().ensureActive()
                        if (epoch != generation.get()) throw CancellationException()
                        partial.delete()
                        try {
                            http.open(source).use { response ->
                                val body = response.body ?: throw IOException("安装包响应为空")
                                val expected = release.sizeBytes ?: throw IOException("安装包大小无效")
                                if (body.contentLength() > expected) throw IOException("安装包大小不匹配")
                                body.byteStream().use { input -> FileOutputStream(partial).use { output ->
                                    val digest = MessageDigest.getInstance("SHA-256")
                                    val buffer = ByteArray(32768)
                                    var bytes = 0L
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        if (epoch != generation.get()) throw CancellationException()
                                        val count = input.read(buffer)
                                        if (count == -1) break
                                        bytes += count
                                        if (bytes > expected) throw IOException("安装包超过大小限制")
                                        output.write(buffer, 0, count); digest.update(buffer, 0, count)
                                        mutable.update { it.copy(downloadedBytes = bytes) }
                                    }
                                    if (bytes != expected || digest.digest().hex() != release.sha256) throw IOException("安装包完整性校验失败")
                                    output.fd.sync()
                                } }
                            }
                            mutable.update { it.copy(phase = AppUpdatePhase.VERIFYING) }
                            verify(partial, release)
                            if (!partial.renameTo(apk)) throw IOException("安装包未能保存")
                            complete = true
                            break
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { currentCoroutineContext().ensureActive(); mutable.update { it.copy(phase = AppUpdatePhase.DOWNLOADING, downloadedBytes = 0) } }
                    }
                    if (!complete) fail(FailureKind.SIGNATURE, "下载或校验失败，请重试")
                    if (epoch != generation.get()) throw CancellationException()
                    mutable.update { it.copy(phase = AppUpdatePhase.READY, verifiedApk = VerifiedApk(apk.absolutePath, release, System.currentTimeMillis()), downloadedBytes = apk.length(), failure = null) }
                }
            } catch (cancel: CancellationException) {
                if (epoch == generation.get()) mutable.update { it.copy(phase = AppUpdatePhase.AVAILABLE, downloadedBytes = 0) }
                throw cancel
            } finally { partial.delete(); downloadJob = null }
        }
    }
    override suspend fun cancelDownload() {
        generation.incrementAndGet()
        http.cancel()
        downloadJob?.cancel()
        mutable.update { if (it.phase in setOf(AppUpdatePhase.DOWNLOADING, AppUpdatePhase.VERIFYING)) it.copy(phase = AppUpdatePhase.AVAILABLE, downloadedBytes = 0, failure = null) else it }
    }
    override suspend fun refreshInstallPermission() {
        initialized.join()
        val permissionReturn = preferences.getBoolean("native_waiting_permission", false)
        val allowed = manager.canRequestPackageInstalls()
        if (permissionReturn) {
            preferences.edit().remove("native_waiting_permission").commit()
            if (allowed && state.value.verifiedApk != null) {
                install()
                return
            }
        }
        val result = preferences.getInt("install_result", Int.MIN_VALUE)
        mutable.update { old ->
            val resting = when {
                old.verifiedApk != null -> AppUpdatePhase.READY
                (old.release?.versionCode ?: 0) > old.currentVersionCode -> AppUpdatePhase.AVAILABLE
                old.release != null -> AppUpdatePhase.CURRENT
                else -> AppUpdatePhase.IDLE
            }
            when {
                result != Int.MIN_VALUE && result != PackageInstaller.STATUS_SUCCESS && result != PackageInstaller.STATUS_PENDING_USER_ACTION -> old.copy(canRequestPackageInstalls = allowed, phase = resting, failure = AppFailure(FailureKind.PERMISSION, "系统未完成安装，可重试或保存安装包"))
                old.phase == AppUpdatePhase.INSTALLING -> old.copy(canRequestPackageInstalls = allowed, phase = resting)
                else -> old.copy(canRequestPackageInstalls = manager.canRequestPackageInstalls())
            }
        }
        preferences.edit().remove("install_result").commit()
    }
    override suspend fun install(): InstallResult {
        initialized.join()
        return lock.withLock {
            val verified = state.value.verifiedApk ?: fail(FailureKind.INVALID_INPUT, "请先下载并校验安装包")
            val file = File(verified.path)
            withContext(Dispatchers.IO) { verify(file, verified.release) }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", file)
            val allowed = manager.canRequestPackageInstalls()
            for (action in listOf(Intent.ACTION_VIEW, Intent.ACTION_INSTALL_PACKAGE)) {
                try {
                    rememberHandoff(verified.release)
                    withContext(Dispatchers.Main) { context.startActivity(Intent(action).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT, true)) }
                    mutable.update { it.copy(phase = AppUpdatePhase.INSTALLING, failure = null) }
                    return@withLock InstallResult.INSTALLER_STARTED
                } catch (_: Exception) { currentCoroutineContext().ensureActive() }
            }
            if (!allowed) {
                preferences.edit().putBoolean("native_waiting_permission", true).commit()
                return@withLock InstallResult.PERMISSION_REQUIRED
            }
            try {
                rememberHandoff(verified.release)
                withContext(Dispatchers.IO) {
                    val installer = manager.packageInstaller
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(context.packageName); setSize(file.length()); setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED) }
                    val id = installer.createSession(params)
                    try {
                        installer.openSession(id).use { session ->
                            session.openWrite("update.apk", 0, file.length()).use { output -> FileInputStream(file).use { it.copyTo(output) }; session.fsync(output) }
                            val callback = Intent(context, SettingsUpdateInstallReceiver::class.java).setAction(UPDATE_INSTALL_ACTION).putExtra("target_code", verified.release.versionCode)
                            session.commit(PendingIntent.getBroadcast(context, id, callback, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
                        }
                    } catch (error: Exception) { installer.abandonSession(id); throw error }
                }
                mutable.update { it.copy(phase = AppUpdatePhase.INSTALLING, failure = null) }
                InstallResult.INSTALLER_STARTED
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { fail(FailureKind.PERMISSION, "无法打开安装界面，可保存安装包后手动安装") }
        }
    }
    override suspend fun save(destinationUri: String): SavedApk {
        val uri = Uri.parse(destinationUri)
        if (uri.scheme != "content") fail(FailureKind.INVALID_INPUT, "请选择系统文件保存位置")
        try {
            initialized.join()
            return lock.withLock { withContext(Dispatchers.IO) {
                val verified = state.value.verifiedApk ?: fail(FailureKind.INVALID_INPUT, "请先下载并校验安装包")
                val file = File(verified.path)
                verify(file, verified.release)
                exporter.save(file, verified.release, uri)
            } }
        } catch (cancel: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { exporter.discard(uri) }
            throw cancel
        } catch (_: Exception) {
            withContext(NonCancellable + Dispatchers.IO) { exporter.discard(uri) }
            fail(FailureKind.STORAGE, "安装包未能保存，请重试")
        }
    }
    private fun parse(bytes: ByteArray) = NativeUpdatePolicy.parse(bytes, context.packageName, installed.longVersionCode, installed.versionName.orEmpty(), Build.VERSION.SDK_INT)
    private fun rememberHandoff(release: AppRelease) {
        if (!preferences.edit().putLong("native_install_target", release.versionCode).remove("install_result").commit()) fail(FailureKind.STORAGE, "安装状态未能保存，请重试")
    }
    private fun apkFile(release: AppRelease) = File(directory, "hongguo-tv-mpv-${release.versionName}.apk")
    private fun verify(file: File, release: AppRelease) {
        if (!file.isFile || file.length() != release.sizeBytes) throw IOException("安装包大小不匹配")
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input -> val buffer = ByteArray(32768); while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) } }
        if (digest.digest().hex() != release.sha256) throw IOException("安装包完整性校验失败")
        val archive = manager.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())) ?: throw IOException("安装包格式无效")
        if (!NativeUpdatePolicy.matchingArchive(installed.packageName, installed.longVersionCode, archive.packageName, archive.longVersionCode, archive.versionName, release, signers(installed), signers(archive)) || (archive.applicationInfo?.minSdkVersion ?: Int.MAX_VALUE) > Build.VERSION.SDK_INT) throw IOException("安装包的应用、版本或签名不匹配")
    }
    private fun signers(info: PackageInfo) = info.signingInfo?.apkContentsSigners?.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }?.toSet().orEmpty()
    private fun fail(kind: FailureKind, message: String): Nothing {
        val failure = AppFailure(kind, message, retryable = kind == FailureKind.NETWORK)
        mutable.update { it.copy(phase = AppUpdatePhase.FAILED, failure = failure) }
        throw AppException(failure)
    }
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }
private const val UPDATE_PREFERENCES = "HongguoTVUpdates"
private const val UPDATE_INSTALL_ACTION = "rocks.aston.hongguotv.UPDATE_INSTALL_RESULT"

/** Explicit non-exported receiver for the PackageInstaller fallback; no credential or file URI is persisted. */
class SettingsUpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UPDATE_INSTALL_ACTION) return
        val preferences = context.getSharedPreferences(UPDATE_PREFERENCES, Context.MODE_PRIVATE)
        if (intent.getLongExtra("target_code", 0) != preferences.getLong("native_install_target", -1)) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        preferences.edit().putInt("install_result", status).commit()
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            if (confirmation != null) runCatching { context.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}
