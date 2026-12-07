package rocks.aston.hongguotv.feature.player

import android.graphics.Bitmap
import android.view.Surface
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.flow.*
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.playback.*
import java.lang.reflect.Proxy

/** Exercises real TV focus and lazy composition without loading or decoding a media source. */
@OptIn(ExperimentalTestApi::class)
class PlayerFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test fun menuRestoresLastControlAfterChromeWasRemoved() {
        val vm = model()
        val store = ViewModelStore().apply { put("player",vm) }
        lateinit var registry: TvFocusRegistry
        try {
            compose.setContent {
                HongguoTheme(referenceViewportWidth = 1280) {
                    registry = rememberTvFocusRegistry()
                    CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                        SharedPlayerStage(vm)
                    }
                }
            }
            compose.onNodeWithTag("player-controls").performScrollToNode(hasContentDescription("全屏"))
            val fullscreen = compose.onNodeWithContentDescription("全屏")
            fullscreen.assertWidthIsEqualTo(44.dp).assertHeightIsEqualTo(44.dp)
            compose.runOnIdle { registry.request("player-controls:fullscreen") }
            fullscreen.assertIsFocused()
            compose.runOnIdle { vm.back() }
            val surface = compose.onNodeWithContentDescription("推荐视频")
            surface.assertIsFocused().performKeyInput { pressKey(Key.Menu) }
            fullscreen.assertIsFocused()
        } finally { compose.runOnIdle { store.clear() } }
    }

    @Test fun inactivePlayerCannotTakeFocusFromTheCurrentPage() {
        val vm = model()
        val store = ViewModelStore().apply { put("player",vm) }
        val active = mutableStateOf(true)
        lateinit var registry: TvFocusRegistry
        try {
            compose.setContent {
                HongguoTheme(referenceViewportWidth = 1280) {
                    registry = rememberTvFocusRegistry()
                    CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                        Box {
                            SharedPlayerStage(vm,active = active.value)
                            if (!active.value) TvButton("Current page",{},focusKey = "test:page")
                        }
                    }
                }
            }
            compose.runOnIdle { active.value = false }
            compose.runOnIdle { registry.request("test:page"); vm.revealControls(true) }
            val page = compose.onNodeWithText("Current page")
            page.assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
            page.assertIsFocused()
            compose.onNodeWithTag("player-controls").assertDoesNotExist()
        } finally { compose.runOnIdle { store.clear() } }
    }

    private fun model(): PlayerViewModel {
        val context = RequestContext("",0)
        val account = repository<AccountRepository>(mapOf("getState" to MutableStateFlow(AccountState(context))))
        val settings = repository<SettingsRepository>(mapOf("getPreferences" to MutableStateFlow(AppPreferences())))
        val library = repository<LibraryRepository>(mapOf("getState" to MutableStateFlow(LibraryState(context)),"observeStatistics" to flowOf(WatchStatistics(context,"",0,null,emptyList()))))
        val input = repository<PhoneInputRepository>(mapOf("getState" to MutableStateFlow(PhoneInputState()),"getSubmissions" to MutableSharedFlow<PhoneInputSubmission>()))
        return PlayerViewModel(Engine(),repository(),repository(),repository(),library,repository(),settings,account,input,repository(),repository())
    }

    private inline fun <reified T> repository(values: Map<String,Any?> = emptyMap()): T =
        Proxy.newProxyInstance(T::class.java.classLoader,arrayOf(T::class.java)) { _,method,_ ->
            if (values.containsKey(method.name)) values[method.name] else error("Unexpected call ${method.name}")
        } as T

    private class Engine: PlaybackController {
        override val state = MutableStateFlow(PlaybackSnapshot(null))
        override val events = MutableSharedFlow<PlaybackEvent>()
        override fun attachSurface(surface: Surface,epoch: Long,width: Int,height: Int) {}
        override fun detachSurface(epoch: Long) {}
        override fun bindSurfaceView(view: SurfaceView?) {}
        override fun play(identity: PlaybackIdentity,source: PreparedMedia,startMs: Long,playWhenReady: Boolean) { error("No media requested") }
        override fun pause() {}
        override fun resume() {}
        override fun seekTo(positionMs: Long) {}
        override fun setSpeed(speed: Double) {}
        override fun setDecodeMode(mode: DecodeMode) {}
        override fun setVolume(volume: Double) {}
        override fun setMuted(muted: Boolean) {}
        override fun setForeground(foreground: Boolean) {}
        override fun setVideoVisible(visible: Boolean) {}
        override fun requestDiagnostics() {}
        override suspend fun captureBackdrop(): Bitmap? = null
        override fun prepareCandidate(ticket: String,source: PreparedMedia) {}
        override fun cancelCandidate(ticket: String?) {}
        override suspend fun stop() {}
        override suspend fun close() {}
    }
}
