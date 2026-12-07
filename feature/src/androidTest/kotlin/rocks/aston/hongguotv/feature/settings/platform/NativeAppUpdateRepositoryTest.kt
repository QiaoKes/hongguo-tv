package rocks.aston.hongguotv.feature.settings.platform

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import rocks.aston.hongguotv.core.model.*
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/** Real Android storage/permission/receiver paths; no network or installer acceptance is simulated. */
@RunWith(AndroidJUnit4::class)
class NativeAppUpdateRepositoryTest {
    private lateinit var context: Context
    private lateinit var source: File
    private lateinit var release: AppRelease
    private lateinit var exporter: NativeApkExporter
    private lateinit var prefix: String
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val collection get() = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    @Before fun prepareRealInstalledApk() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        // Library instrumentation has a disposable host; never clear a user's production update state.
        assertNotEquals(NativeUpdatePolicy.PACKAGE, context.packageName)
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        prefix = "hongguo-native-export-check-${UUID.randomUUID()}"
        source = File(context.applicationInfo.sourceDir)
        assertTrue(source.isFile)
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        val installed = context.packageManager.getPackageInfo(context.packageName, flags)
        val archive = context.packageManager.getPackageArchiveInfo(source.absolutePath, flags)
        assertNotNull(archive)
        assertEquals(installed.packageName, archive!!.packageName)
        assertEquals(installed.longVersionCode, archive.longVersionCode)
        assertTrue(installed.signingInfo!!.apkContentsSigners.isNotEmpty())
        assertEquals(installed.signingInfo!!.apkContentsSigners.map { it.toCharsString() }.toSet(), archive.signingInfo!!.apkContentsSigners.map { it.toCharsString() }.toSet())
        release = AppRelease("0.0.999", 999, "mpv", "", source.inputStream().use(::hash), source.length(), "", null)
        exporter = NativeApkExporter(context.contentResolver)
    }

    @After fun cleanupRealDownloads() {
        scope.cancel()
        runBlocking { scope.coroutineContext[Job]?.join() }
        if (::context.isInitialized && ::prefix.isInitialized) {
            context.contentResolver.delete(MediaStore.setIncludePending(collection), "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?", arrayOf("$prefix%"))
            context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @Test fun sameNameExportsKeepCheckedBytesAndReportProviderChosenNames() = runBlocking {
        val firstUri = createDocument("$prefix.apk")
        val first = exporter.save(source, release, firstUri)
        val secondUri = createDocument("$prefix.apk")
        val second = exporter.save(source, release, secondUri)
        assertNotEquals(firstUri, secondUri)
        assertNotEquals("MediaStore must resolve the public Downloads filename collision", first.displayName, second.displayName)
        listOf(first to firstUri, second to secondUri).forEach { (saved, uri) ->
            assertEquals(uri.toString(), saved.destinationUri)
            assertEquals(source.length(), saved.sizeBytes)
            assertEquals(providerName(uri), saved.displayName)
            assertEquals(release.sha256, context.contentResolver.openInputStream(uri)!!.use(::hash))
            context.contentResolver.query(uri, arrayOf(MediaStore.Downloads.IS_PENDING, MediaStore.Downloads.RELATIVE_PATH), null, null, null)!!.use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
                assertEquals(Environment.DIRECTORY_DOWNLOADS + "/", cursor.getString(1))
            }
        }
        assertEquals(2, countDownloads())
        assertEquals(release.sha256, source.inputStream().use(::hash))
    }

    @Test fun hashAndSizeFailuresDeleteTheCreatedDocumentWithoutDeletingCachedApk() = runBlocking {
        for (invalid in listOf(release.copy(sha256 = "0".repeat(64)), release.copy(sizeBytes = source.length() + 1))) {
            val uri = createDocument("$prefix-invalid.apk")
            try {
                exporter.save(source, invalid, uri)
                fail("Invalid bytes were published")
            } catch (_: java.io.IOException) { }
            assertFalse(documentExists(uri))
        }
        assertEquals(0, countDownloads())
        assertTrue(source.isFile)
        assertEquals(release.sha256, source.inputStream().use(::hash))
    }

    @Test fun cancellationRevokesTheDocumentRatherThanPublishingAnEmptyApk() = runBlocking {
        val repository = NativeAppUpdateRepository(context, scope)
        repository.refreshInstallPermission()
        val uri = createDocument("$prefix-cancel.apk")
        val operation = launch(Dispatchers.IO) {
            currentCoroutineContext().cancel(CancellationException("Export canceled"))
            // The call still enters its cleanup boundary before checking cancellation.
            repository.save(uri.toString())
        }
        operation.join()
        assertTrue(operation.isCancelled)
        assertFalse(documentExists(uri))
        assertEquals(0, countDownloads())
        assertTrue(source.isFile)
    }

    @Test fun repositoryRejectsUnverifiedExportAndCleansTheNewDocument() = runBlocking {
        val repository = NativeAppUpdateRepository(context, scope)
        repository.refreshInstallPermission()
        val uri = createDocument("$prefix-unverified.apk")
        try {
            repository.save(uri.toString())
            fail("An unverified install candidate was exported")
        } catch (failure: AppException) {
            assertEquals(FailureKind.STORAGE, failure.failure.kind)
        }
        assertFalse(documentExists(uri))
        assertNull(repository.state.value.verifiedApk)
        assertTrue(source.isFile)
    }

    @Test fun permissionReturnQueriesTheRealSystemAndDoesNotResurrectAMissingCandidate() = runBlocking {
        val repository = NativeAppUpdateRepository(context, scope)
        repository.refreshInstallPermission()
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        assertTrue(preferences.edit().putBoolean("native_waiting_permission", true).commit())
        repository.refreshInstallPermission()
        assertFalse(preferences.contains("native_waiting_permission"))
        assertEquals(context.packageManager.canRequestPackageInstalls(), repository.state.value.canRequestPackageInstalls)
        assertEquals(AppUpdatePhase.IDLE, repository.state.value.phase)
        assertNull(repository.state.value.verifiedApk)
    }

    @Test fun installerCallbackIsTargetFencedAndPermissionFailureIsConsumedOnce() = runBlocking {
        val repository = NativeAppUpdateRepository(context, scope)
        repository.refreshInstallPermission()
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val receiver = SettingsUpdateInstallReceiver()
        assertTrue(preferences.edit().putLong("native_install_target", 999).commit())
        fun result(target: Long, action: String = RESULT_ACTION) = Intent(action)
            .putExtra("target_code", target)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED)
        receiver.onReceive(context, result(998))
        receiver.onReceive(context, result(999, "unrelated.action"))
        assertFalse(preferences.contains("install_result"))
        receiver.onReceive(context, result(999))
        assertEquals(PackageInstaller.STATUS_FAILURE_ABORTED, preferences.getInt("install_result", Int.MIN_VALUE))
        repository.refreshInstallPermission()
        assertEquals(FailureKind.PERMISSION, repository.state.value.failure?.kind)
        assertEquals(AppUpdatePhase.IDLE, repository.state.value.phase)
        assertFalse(preferences.contains("install_result"))
        assertNull(repository.state.value.verifiedApk)
    }

    private fun createDocument(name: String): Uri = context.contentResolver.insert(collection, ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name)
        put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
        put(MediaStore.Downloads.IS_PENDING, 0)
    }) ?: error("The real Downloads provider did not create a document")

    private fun documentExists(uri: Uri): Boolean = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { it.moveToFirst() } ?: false
    private fun providerName(uri: Uri): String = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)!!.use { cursor -> assertTrue(cursor.moveToFirst()); cursor.getString(0) }
    private fun countDownloads(): Int = context.contentResolver.query(MediaStore.setIncludePending(collection), arrayOf(MediaStore.Downloads._ID), "${MediaStore.Downloads.DISPLAY_NAME} LIKE ?", arrayOf("$prefix%"), null)!!.use { it.count }
    private fun hash(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32768)
        while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private companion object {
        const val PREFERENCES = "HongguoTVUpdates"
        const val RESULT_ACTION = "rocks.aston.hongguotv.UPDATE_INSTALL_RESULT"
    }
}
