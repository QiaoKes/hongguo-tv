package rocks.aston.hongguotv

import android.content.ClipData
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import rocks.aston.hongguotv.core.designsystem.TvViewport
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.feature.account.AccountViewModel
import rocks.aston.hongguotv.feature.detail.*
import rocks.aston.hongguotv.feature.discover.*
import rocks.aston.hongguotv.feature.home.HomeViewModel
import rocks.aston.hongguotv.feature.library.LibraryViewModel
import rocks.aston.hongguotv.feature.player.PlayerViewModel
import rocks.aston.hongguotv.feature.settings.SettingsViewModel
import rocks.aston.hongguotv.platform.tvhome.TvHomeChannelManager
import rocks.aston.hongguotv.platform.display.StartupDisplayPolicy

class MainActivity : ComponentActivity() {
    override fun dump(prefix: String, fd: java.io.FileDescriptor?, writer: java.io.PrintWriter, args: Array<out String>?) {
        if (args?.contains("switch-times") == true) {
            rocks.aston.hongguotv.core.playback.SwitchTiming.dump(writer)
            return
        }
        super.dump(prefix, fd, writer, args)
    }
    private val container get() = (application as HongguoApplication).container
    private val navigation by lazy { ViewModelProvider(this)[AppNavigation::class.java] }
    private val displayStartup by lazy { ViewModelProvider(this)[StartupDisplayState::class.java] }
    private val displayPolicy = StartupDisplayPolicy()
    private var displayReady by mutableStateOf(false)
    private var displayViewport by mutableStateOf<StartupDisplayActivation?>(null)
    private var screens: ScreenModels? = null
    private var launchIntent: Intent? = null
    private var externalLaunchConsumed = false
    private val saveApk = registerForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")) { uri ->
        if (uri != null) screens?.settings?.saveApk(uri.toString())
    }
    private val permission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        screens?.settings?.refreshInstallPermission()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        externalLaunchConsumed = savedInstanceState?.getBoolean("external_launch_consumed", false) == true
        launchIntent = if (externalLaunchConsumed) null else intent
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        lifecycleScope.launch {
            navigation.platformEffects.collect { effect ->
                when (effect) {
                    NavigationEffect.OpenInstallPermission -> permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                    is NavigationEffect.ChooseApkSaveDestination -> saveApk.launch(effect.suggestedName)
                    else -> Unit
                }
            }
        }
        lifecycleScope.launch {
            container.startup.first { it.ready }
            val config = resources.configuration
            val activation = displayStartup.capture(container.settings.preferences.value.highResolutionUi,
                config.screenWidthDp, config.screenHeightDp)
            if (displayPolicy.apply(window, display, activation.enabled) != null) displayViewport = activation
            displayReady = true
        }
        lifecycleScope.launch { container.initialize() }
        setContent {
          TvViewport(displayViewport?.widthDp, displayViewport?.heightDp) {
            AppRoot(container, navigation, screenModels = {
                screens ?: ScreenModels(this, container, navigation).also { model ->
                    screens = model
                    navigation.start(container.settings.preferences.value.startupPage)
                    model.player.setForeground(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                    container.beforeAccountChange = { model.player.beforeAccountChange() }
                    lifecycleScope.launch {
                        consumeLaunchIntent()
                        container.tvHome.ensureDefaultChannel(requestBrowsable = true)
                    }
                }
            }, onExit = ::confirmExit, onExportDiagnostics = ::exportDiagnostics, platformReady = displayReady)
          }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        externalLaunchConsumed = false
        launchIntent = intent
        if (displayReady && screens != null) consumeLaunchIntent()
    }

    private fun consumeLaunchIntent() {
        val launch = TvHomeChannelManager.parseLaunchIntent(launchIntent) ?: return
        launchIntent = null
        externalLaunchConsumed = true
        navigation.play(PlayIntent(seriesId = launch.seriesId, drama = Drama(launch.seriesId, launch.title)))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("external_launch_consumed", externalLaunchConsumed)
        super.onSaveInstanceState(outState)
    }

    private var exiting = false

    private fun confirmExit() {
        if (exiting) return
        exiting = true
        container.scope.launch {
            try {
                withTimeoutOrNull(3_000) { screens?.player?.closeAndFlush() }
            } finally {
                try {
                    finishAndRemoveTask()
                } finally {
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        displayPolicy.clearInvalidRequest(window, display)
        screens?.player?.setForeground(true)
        lifecycleScope.launch { container.updates.refreshInstallPermission() }
    }

    override fun onStop() {
        screens?.player?.setForeground(false)
        container.scope.launch { container.accounts.cancelLogin() }
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        displayPolicy.clearInvalidRequest(window, display)
    }

    private fun exportDiagnostics(text: String) {
        val directory = File(cacheDir, "diagnostics").apply { mkdirs() }
        val output = File(directory, "hongguo-tv-diagnostics.txt").apply { writeText(text) }
        val uri = FileProvider.getUriForFile(this, "$packageName.updates", output)
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("diagnostics", uri) }
        startActivity(Intent.createChooser(share, "导出诊断"))
    }
}

/** Activity ViewModelStore owns these instances, including the single shared player coordinator. */
class ScreenModels(activity: ComponentActivity, container: AppContainer, navigator: Navigator) {
    private val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = with(container) {
            when (modelClass) {
                HomeViewModel::class.java -> HomeViewModel(catalog, accounts, settings)
                PlayerViewModel::class.java -> PlayerViewModel(createPlayerController(), media, series, catalog, library, engagement, settings, accounts, phoneInput, navigator)
                SearchViewModel::class.java -> SearchViewModel(catalog, settings, accounts, phoneInput, navigator)
                DiscoveryViewModel::class.java -> DiscoveryViewModel(catalog, library, accounts, navigator)
                DetailViewModel::class.java -> DetailViewModel(series, library, accounts, navigator)
                ActorViewModel::class.java -> ActorViewModel(actors, accounts, navigator)
                LibraryViewModel::class.java -> LibraryViewModel(accounts, library, navigator)
                AccountViewModel::class.java -> AccountViewModel(accounts, library, phoneInput, settings, navigator)
                SettingsViewModel::class.java -> SettingsViewModel(settings, rules, updates, announcements, information, navigator)
                else -> throw IllegalArgumentException("Unknown native ViewModel")
            } as T
        }
    }
    private val provider = ViewModelProvider(activity, factory)
    val home = provider[HomeViewModel::class.java]
    val player = provider[PlayerViewModel::class.java]
    val search = provider[SearchViewModel::class.java]
    val discovery = provider[DiscoveryViewModel::class.java]
    val detail = provider[DetailViewModel::class.java]
    val actor = provider[ActorViewModel::class.java]
    val library = provider[LibraryViewModel::class.java]
    val account = provider[AccountViewModel::class.java]
    val settings = provider[SettingsViewModel::class.java]
}
