package rocks.aston.hongguotv.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import rocks.aston.hongguotv.core.designsystem.HongguoTheme
import rocks.aston.hongguotv.core.model.*
import kotlin.math.roundToInt

/** Exercises the real Compose draw boundary without allocating an MPV client or decoder. */
@OptIn(ExperimentalTestApi::class)
class PlayerDanmakuTest {
    @get:Rule val compose = createComposeRule()
    private val message = "边界弹幕测试"
    private val identity = PlaybackIdentity(1,2)
    private val source = PlaybackSourceIdentity(identity,3,"media")
    private fun presented() = PlayerUiState(
        context = RequestContext("owner",1),
        preferences = PlaybackPreferences(danmaku = DanmakuPreferences(enabled = true,textScalePercent = 125)),
        playback = PlaybackSnapshot(identity,source,PlaybackPhase.PLAYING,positionMs = 5_000,firstFrameReady = true),
        presentationSource = source,
        danmaku = listOf(DiscussionItem("1",message,"author",createdAtMs = 0,offsetMs = 0)),
    )

    @Test fun leavingThePlayingPageRemovesDanmakuUntilACurrentPresentationIsVisible() {
        val state = mutableStateOf(presented())
        val active = mutableStateOf(true)
        compose.setContent {
            HongguoTheme {
                DanmakuLayer(state.value,active.value,Modifier.size(220.dp,280.dp))
            }
        }
        compose.onNodeWithText(message).assertExists()
        compose.runOnIdle { active.value = false }
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(playback = state.value.playback.copy(positionMs = 5_100)) }
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.runOnIdle { active.value = true; state.value = state.value.copy(presentationSource = source.copy(sourceRevision = 2)) }
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(presentationSource = source) }
        compose.onNodeWithText(message).assertExists()
    }

    @Test fun movingDanmakuCannotPaintOutsideThePlayerBounds() {
        compose.setContent {
            HongguoTheme {
                Box(Modifier.size(360.dp,320.dp).background(Color.Magenta).testTag("player-danmaku-viewport")) {
                    // At 5s the 125%-sized message has moved left of this player's x=100 edge.
                    DanmakuLayer(presented(),true,Modifier.offset(x = 100.dp,y = 20.dp).size(220.dp,280.dp).background(Color.Black))
                }
            }
        }
        val pixels = compose.onNodeWithTag("player-danmaku-viewport").captureToImage().toPixelMap()
        val scale = pixels.width/360f
        val left = (100*scale).roundToInt()
        val top = (20*scale).roundToInt()
        val right = (320*scale).roundToInt()
        val bottom = (300*scale).roundToInt()
        var escapedPixel: Pair<Int,Int>? = null
        var visibleText = false
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val color = pixels[x,y]
            if (x < left-2 || x >= right+2 || y < top-2 || y >= bottom+2) {
                if (color.red < .98f || color.green > .02f || color.blue < .98f) escapedPixel = escapedPixel ?: (x to y)
            } else if (color.red > .8f && color.green > .8f && color.blue > .8f) visibleText = true
        }
        assertTrue("The fixture must draw a visible message inside the player",visibleText)
        assertNull("Danmaku escaped the player at $escapedPixel",escapedPixel)
    }
}
