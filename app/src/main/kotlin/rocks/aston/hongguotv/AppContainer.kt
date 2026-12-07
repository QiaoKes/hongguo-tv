package rocks.aston.hongguotv

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import rocks.aston.hongguotv.core.data.account.*
import rocks.aston.hongguotv.core.data.catalog.*
import rocks.aston.hongguotv.core.data.input.NativePhoneInputRepository
import rocks.aston.hongguotv.core.data.library.*
import rocks.aston.hongguotv.core.data.migration.LegacyDataMigration
import rocks.aston.hongguotv.core.data.notifications.NotificationStore
import rocks.aston.hongguotv.core.data.settings.NativeSettingsRepository
import rocks.aston.hongguotv.core.data.statistics.WatchStatisticsStore
import rocks.aston.hongguotv.core.data.storage.AtomicJsonStore
import rocks.aston.hongguotv.core.media.NativeMediaRepository
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*
import rocks.aston.hongguotv.core.playback.MpvPlaybackController
import rocks.aston.hongguotv.core.rules.*
import rocks.aston.hongguotv.feature.settings.platform.*
import rocks.aston.hongguotv.platform.tvhome.TvHomeChannelManager

data class StartupState(val loading: Boolean = true, val ready: Boolean = false, val migration: MigrationReport? = null, val failure: AppFailure? = null)

/** Composition root: every feature shares one account fence, media cache and MPV client. */
class AppContainer(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val initialization = Mutex()
    private val mutableStartup = MutableStateFlow(StartupState())
    val startup = mutableStartup.asStateFlow()
    private val directory = File(context.filesDir, "hongguo-tv")
    private val disk = AtomicJsonStore(directory)
    private val api = HongguoApi()
    private var currentController: MpvPlaybackController? = null
    /** A controller belongs to one retained PlayerViewModel; a finished Activity cannot revive it. */
    fun createPlayerController() = MpvPlaybackController(context, mediaDiagnostics = media::diagnostics).also { currentController = it }
    var beforeAccountChange: suspend (RequestContext) -> Unit = { currentController?.stop(); Unit }
    private lateinit var libraryDelegate: NativeLibraryRepository
    private val bridge = object : AccountLibraryBridge {
        override suspend fun prepareOwner(ownerId: String) = libraryDelegate.prepareOwner(ownerId)
        override suspend fun onOwnerChanged(context: RequestContext) = libraryDelegate.onOwnerChanged(context)
        override suspend fun importGuestHistory(context: RequestContext) = libraryDelegate.importGuestHistory(context)
        override suspend fun guestHistoryAvailability(context: RequestContext) = libraryDelegate.guestHistoryAvailability(context)
    }
    val accounts = NativeAccountRepository(disk, api, bridge, beforeOwnerChange = { beforeAccountChange(it) })
    private val current = accounts::currentContext
    private val remote = LibraryRemote(api, accounts)
    val library = NativeLibraryRepository(LibraryStore(disk, current), remote, WatchStatisticsStore(disk, current), NotificationStore(disk, remote, current), current, scope).also { libraryDelegate = it }
    val phoneInput = NativePhoneInputRepository(disk)
    val rules = NativeRuleUpdateRepository(directory, { path -> context.assets.open(path).use { it.readBytes() } })
    private val resolver = NativePlaybackResolver(rules)
    val media = NativeMediaRepository(context.cacheDir, scope, resolver, NetworkClients.mediaClient())
    private val migration = LegacyDataMigration(context, disk, validateRules = {
        val report = rules.importExistingArtifacts()
        if (!report.complete) throw AppException(report.warnings.firstOrNull() ?: AppFailure(FailureKind.MIGRATION, "播放规则升级尚未完成"))
        report.importedStores
    })
    val settings = NativeSettingsRepository(context, disk, migrate = migration::run,
        readDecode = { if (context.getSharedPreferences("hongguo_mpv_playback", Context.MODE_PRIVATE).getString("mpv_decode_mode", null) == "mpv_software") DecodeMode.SOFTWARE else DecodeMode.AUTO },
        writeDecode = { value ->
            context.getSharedPreferences("hongguo_mpv_playback", Context.MODE_PRIVATE).edit()
                .putString("mpv_decode_mode", if (value == DecodeMode.SOFTWARE) "mpv_software" else "mpv_auto").apply()
            currentController?.setDecodeMode(value)
        })
    val catalog = NativeCatalogRepository(api, accounts, current, RadarRepository(api, File(directory, "radar-cache.json")))
    val series = NativeSeriesRepository(api, accounts, current)
    val actors = NativeActorRepository(api, accounts, current)
    val engagement = NativeEngagementRepository(api, accounts, current)
    val updates = NativeAppUpdateRepository(context, scope)
    val announcements = NativeAnnouncementRepository(BuildConfig.VERSION_NAME)
    val tvHome = TvHomeChannelManager(context, isCurrentRequest = accounts::isCurrent)
    val information: AppInformation by lazy {
        val index = org.json.JSONArray(context.assets.open("licenses/third-party-index.json").bufferedReader().use { it.readText() })
        val texts = mutableMapOf<String, String>()
        val licenses = (0 until index.length()).mapNotNull { position ->
            val entry = index.getJSONObject(position)
            if (!BuildConfig.DEBUG && entry.optString("scope") == "debug-only") return@mapNotNull null
            val path = entry.getString("textAssetPath")
            ThirdPartyLicense(entry.getString("name"), entry.optString("version").takeIf { it.isNotEmpty() },
                entry.getString("license"), entry.optString("source").takeIf { it.isNotEmpty() },
                texts.getOrPut(path) { context.assets.open(path).bufferedReader().use { it.readText() } })
        }
        AppInformation(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), BuildConfig.SOURCE_REVISION, licenses)
    }

    // Country selection and successful automatic playback settle ambiguous old UI preferences.
    // Retry after their durable writes without asking users to understand browser storage origins.
    private val upgradePreferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "phoneCountryCode" || key == "lastAutoRecommendationSeries") scope.launch {
            val state = mutableStartup.value
            if (state.ready && state.migration?.complete == false) retryMigration()
        }
    }
    init { context.getSharedPreferences("playback", Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(upgradePreferenceListener) }

    suspend fun initialize() = initialization.withLock {
        if (mutableStartup.value.ready) return@withLock
        mutableStartup.value = StartupState()
        try {
            val report = withStartupTimeoutFailure(AppFailure(FailureKind.TIMEOUT, "启动超时，请重试", "STARTUP_TIMEOUT", retryable = true)) {
                val report = settings.initialize()
                accounts.initialize()
                phoneInput.initialize()
                updates.refreshInstallPermission()
                report
            }
            mutableStartup.value = StartupState(loading = false, ready = true, migration = report)
            scope.launch { runCatching { rules.check() } }
            scope.launch { runCatching { tvHome.ensureDefaultChannel() } }
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) {
            val failure = (error as? AppException)?.failure ?: AppFailure(FailureKind.STORAGE, "启动未完成，请保留应用数据并重试", "STARTUP_FAILED")
            mutableStartup.value = StartupState(loading = false, failure = failure)
        }
    }

    suspend fun retryMigration() = initialization.withLock {
        try {
            val report = withStartupTimeoutFailure(AppFailure(FailureKind.MIGRATION, "旧数据升级超时，请重试", "MIGRATION_RETRY_TIMEOUT", retryable = true)) {
                settings.initialize()
            }
            mutableStartup.value = mutableStartup.value.copy(migration = report)
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) {
            val failure = (error as? AppException)?.failure ?: AppFailure(FailureKind.MIGRATION, "旧数据迁移尚未完成，原数据已保留", "MIGRATION_RETRY_FAILED")
            mutableStartup.value = mutableStartup.value.copy(migration = MigrationReport(false, mutableStartup.value.migration?.importedStores.orEmpty(), listOf(failure)))
        }
    }
}
