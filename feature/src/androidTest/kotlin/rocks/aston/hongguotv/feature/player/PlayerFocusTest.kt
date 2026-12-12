package rocks.aston.hongguotv.feature.player

import android.graphics.Bitmap
import android.view.Surface
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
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

    @Test fun menuRightConfirmDoesNotPauseBeforeChromeIsComposed() {
        val vm = model()
        val store = ViewModelStore().apply { put("player",vm) }
        lateinit var registry: TvFocusRegistry
        lateinit var view: android.view.View
        try {
            compose.setContent {
                HongguoTheme(referenceViewportWidth = 1280) {
                    registry = rememberTvFocusRegistry()
                    view = androidx.compose.ui.platform.LocalView.current
                    CompositionLocalProvider(LocalTvFocusRegistry provides registry) {
                        Box(Modifier.playerMenuKeys(vm,true)) { SharedPlayerStage(vm) }
                    }
                }
            }
            compose.runOnIdle { vm.back() }
            compose.onNodeWithContentDescription("推荐视频").assertIsFocused()
            compose.runOnIdle {
                for (key in listOf(android.view.KeyEvent.KEYCODE_MENU, android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_DPAD_CENTER)) {
                    view.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,key))
                    view.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,key))
                }
            }
            compose.runOnIdle { org.junit.Assert.assertEquals("player-controls:episodes",registry.lastKey("player-controls")) }
        } finally { compose.runOnIdle { store.clear() } }
    }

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

    @Test fun speedOptionsKeepTheOriginalCompactTwoColumnLayout() {
        val vm = model(); val store = ViewModelStore().apply { put("player",vm) }
        try {
            compose.setContent {
                HongguoTheme(referenceViewportWidth = 1280) {
                    PlayerPanelWindow(PlayerUiState(RequestContext("",0),panel = PlayerPanel.SPEED),vm,960.dp,{}, {}, {})
                }
            }
            compose.onNodeWithTag("player-options").assertWidthIsEqualTo(320.dp)
            val half = compose.onNodeWithText("0.5×").getUnclippedBoundsInRoot()
            val threeQuarters = compose.onNodeWithText("0.75×").getUnclippedBoundsInRoot()
            val normal = compose.onNodeWithText("1.0×").getUnclippedBoundsInRoot()
            org.junit.Assert.assertEquals(half.top.value,threeQuarters.top.value,.5f)
            org.junit.Assert.assertTrue(threeQuarters.left > half.left)
            org.junit.Assert.assertTrue(normal.top > half.top)
            compose.awaitPlayerDialogFocus("1.0×")
            listOf("0.5×","0.75×","1.0×").forEach { label ->
                val button = compose.onNode(hasText(label) and isFocusable()).fetchSemanticsNode().boundsInRoot
                val text = compose.onNode(hasText(label) and hasAnyAncestor(isFocusable()),useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                org.junit.Assert.assertEquals("$label horizontal center",button.center.x,text.center.x,1.5f)
                org.junit.Assert.assertEquals("$label vertical center",button.center.y,text.center.y,1.5f)
            }
        } finally { compose.runOnIdle { store.clear() } }
    }

    @Test fun discussionKeepsTheOriginalRightDrawerWidthWithoutMoreButtons() {
        val vm = model(); val store = ViewModelStore().apply { put("player",vm) }
        try {
            compose.setContent {
                HongguoTheme(referenceViewportWidth = 1280) {
                    PlayerPanelWindow(PlayerUiState(RequestContext("",0),panel = PlayerPanel.COMMENTS),vm,960.dp,{}, {}, {})
                }
            }
            compose.onNodeWithTag("player-discussion").assertWidthIsEqualTo(384.dp)
            compose.onNodeWithText("加载更多").assertDoesNotExist()
            compose.onNodeWithText("扫码输入").assertDoesNotExist()
            compose.onNodeWithText("发送").assertExists()
        } finally { compose.runOnIdle { store.clear() } }
    }

    @Test fun shortScreenSpeedOptionsKeepTheirLastRowAndCloseReachableByDpad() {
        val vm = model(); val store = ViewModelStore().apply { put("player",vm) }
        try {
            compose.setContent {
                HongguoTheme(referenceViewportWidth = 640) {
                    // Constrain inside the independent Dialog owner; an outer density override is not inherited.
                    PlayerPanelWindow(PlayerUiState(RequestContext("",0),panel = PlayerPanel.SPEED),vm,440.dp,{}, {}, {},
                        modifier = Modifier.size(640.dp,360.dp).testTag("short-player-viewport"))
                }
            }
            compose.onNodeWithTag("short-player-viewport").assertWidthIsEqualTo(640.dp).assertHeightIsEqualTo(360.dp)
            val viewport = compose.onNodeWithTag("short-player-viewport").fetchSemanticsNode().boundsInRoot
            val pixelsPerDp = viewport.width/640f
            val panel = compose.onNodeWithTag("player-options").fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertEquals("The real Dialog must use the short-screen height limit",208f,panel.height/pixelsPerDp,1f)
            compose.awaitPlayerDialogFocus("1.0×").performKeyInput { pressKey(Key.DirectionDown) }
            val lastLeft = compose.onNodeWithText("1.5×")
            lastLeft.assertIsFocused().assertIsDisplayed()
            org.junit.Assert.assertTrue("The last speed row must keep its complete 44dp height",lastLeft.fetchSemanticsNode().boundsInRoot.height >= 44f*pixelsPerDp-1f)
            lastLeft.performKeyInput { pressKey(Key.DirectionRight) }
            compose.onNodeWithText("2.0×").assertIsFocused().assertIsDisplayed().performKeyInput { pressKey(Key.DirectionUp) }
            compose.onNodeWithText("1.25×").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
            compose.onNodeWithText("0.75×").assertIsFocused().assertIsDisplayed().performKeyInput { pressKey(Key.DirectionUp) }
            compose.onNodeWithContentDescription("关闭").assertIsFocused().assertIsDisplayed()
        } finally { compose.runOnIdle { store.clear() } }
    }

    private fun model(): PlayerViewModel {
        val context = RequestContext("",0)
        val account = repository<AccountRepository>(mapOf("getState" to MutableStateFlow(AccountState(context))))
        val settings = repository<SettingsRepository>(mapOf("getPreferences" to MutableStateFlow(AppPreferences())))
        val library = repository<LibraryRepository>(mapOf("getState" to MutableStateFlow(LibraryState(context)),"observeStatistics" to flowOf(WatchStatistics(context,"",0,null,emptyList()))))
        val input = repository<PhoneInputRepository>(mapOf("getState" to MutableStateFlow(PhoneInputState()),"getSubmissions" to MutableSharedFlow<PhoneInputSubmission>()))
        return PlayerViewModel(Engine(),repository(),repository(),repository(),library,repository(),settings,account,input,repository())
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
