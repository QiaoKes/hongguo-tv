package rocks.aston.hongguotv.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.view.descendants
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private fun surface() = (compose.activity.window.decorView as android.view.ViewGroup)
        .descendants.filterIsInstance<DanmakuSurface>().firstOrNull()
    private fun screenshot() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        .uiAutomation.takeScreenshot().copy(android.graphics.Bitmap.Config.ARGB_8888,false).asImageBitmap()
    private val message = "边界弹幕测试"
    private val identity = PlaybackIdentity(1,2)
    private val source = PlaybackSourceIdentity(identity,3,"media")
    private fun presented() = PlayerUiState(
        context = RequestContext("owner",1),
        preferences = PlaybackPreferences(danmaku = DanmakuPreferences(enabled = true,textScalePercent = 125)),
        playback = PlaybackSnapshot(identity,source,PlaybackPhase.PLAYING,positionMs = 5_000,firstFrameReady = true),
        presentationSource = source,
        danmaku = listOf(DiscussionItem("1",message,"author",createdAtMs = 0,offsetMs = 5_000)),
    )

    @Test fun leavingThePlayingPageRemovesDanmakuUntilACurrentPresentationIsVisible() {
        val state = mutableStateOf(presented())
        val active = mutableStateOf(true)
        compose.setContent {
            HongguoTheme {
                DanmakuLayer(state.value,active.value,Modifier.size(220.dp,280.dp))
            }
        }
        fun exists() = compose.runOnIdle { surface() != null }
        assertTrue(exists())
        compose.runOnIdle { active.value = false }
        compose.waitForIdle()
        assertFalse(exists())
        compose.runOnIdle { state.value = state.value.copy(playback = state.value.playback.copy(positionMs = 5_100)) }
        compose.waitForIdle()
        assertFalse(exists())
        compose.runOnIdle { active.value = true; state.value = state.value.copy(presentationSource = source.copy(sourceRevision = 2)) }
        compose.waitForIdle()
        assertFalse(exists())
        compose.runOnIdle { state.value = state.value.copy(presentationSource = source) }
        compose.waitForIdle()
        assertTrue(exists())
    }

    @Test fun messagesMoveBetweenProgressSamplesAndFreezeWhenBuffering() {
        val state = mutableStateOf(presented())
        compose.setContent {
            HongguoTheme { DanmakuLayer(state.value,true,Modifier.size(640.dp,360.dp).background(Color.Black).testTag("stage")) }
        }
        val bounds = compose.runOnIdle {
            android.graphics.Rect().also { requireNotNull(surface()).getGlobalVisibleRect(it) }
        }
        fun left(): Int {
            val pixels = screenshot().toPixelMap()
            return (bounds.left until bounds.right).firstOrNull { x ->
                (bounds.top until bounds.bottom).any { y -> pixels[x,y].red > .8f }
            } ?: bounds.right
        }
        val width = bounds.right
        compose.waitUntil(3000) { left() < width }
        val first = left()
        compose.waitUntil(3000) { left() < first - 5 }
        state.value = state.value.copy(playback = state.value.playback.copy(phase = PlaybackPhase.BUFFERING))
        compose.waitForIdle()
        android.os.SystemClock.sleep(100)
        val paused = left()
        android.os.SystemClock.sleep(200)
        assertEquals(paused, left())
    }

    @Test fun transparentOverlayPreservesVideoSurface() {
        val enabled = mutableStateOf(true)
        val state = presented()
        compose.setContent {
            HongguoTheme {
                Box(Modifier.size(640.dp,360.dp)) {
                    androidx.compose.ui.viewinterop.AndroidView(
                        modifier = Modifier.matchParentSize(),
                        factory = { context ->
                            android.view.SurfaceView(context).apply {
                                holder.addCallback(object : android.view.SurfaceHolder.Callback {
                                    override fun surfaceCreated(holder: android.view.SurfaceHolder) = Unit
                                    override fun surfaceDestroyed(holder: android.view.SurfaceHolder) = Unit
                                    override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, w: Int, h: Int) {
                                        val canvas = holder.lockCanvas()
                                        canvas.drawColor(android.graphics.Color.BLUE)
                                        holder.unlockCanvasAndPost(canvas)
                                    }
                                })
                            }
                        }
                    )
                    DanmakuLayer(state, enabled.value, Modifier.matchParentSize())
                    Box(Modifier.offset(x = 24.dp).size(16.dp,360.dp).background(Color.Red))
                }
            }
        }
        val area = compose.runOnIdle {
            android.graphics.Rect().also { requireNotNull(surface()).getGlobalVisibleRect(it) }
        }
        android.os.SystemClock.sleep(1200)
        fun whitePixels(): Int {
            val pixels = screenshot().toPixelMap()
            var count = 0
            for (y in area.top until area.bottom) for (x in area.left until area.right) {
                val pixel = pixels[x,y]
                if (pixel.red > .8f && pixel.green > .8f) count++
            }
            assertTrue(pixels[area.left+5,area.centerY()].blue > .95f)
            val x = area.left + (32 * compose.density.density).roundToInt()
            for (y in area.top until area.bottom) {
                assertTrue("Foreground clipped at x=$x y=$y color=${pixels[x,y]}", pixels[x,y].red > .95f && pixels[x,y].blue < .05f)
            }
            return count
        }
        compose.waitUntil(3000) { whitePixels() > 10 }
        compose.runOnIdle { enabled.value = false }
        compose.waitForIdle()
        compose.waitUntil(3000) { whitePixels() == 0 }
    }

    @Test fun denseMessagesRespectTheEightLineBudget() {
        val queue = DanmakuQueue(8)
        val items = List(100) { index ->
            DiscussionItem(index.toString(), "密集弹幕$index", "author", createdAtMs = 0, offsetMs = index * 100L)
        }
        for (i in 0..70) queue.tick(i * 100L, true, items, i * 100L)
        assertEquals((0..7).toList(), queue.lines.map { it.lane })
        assertEquals((0..7).map { it * 700L }, queue.lines.map { it.started })
        queue.tick(7000, false, items, 7000)
        queue.tick(7000, true, items, 17000)
        assertEquals(8, queue.lines.size)
        queue.tick(9000, true, emptyList(), 19000)
        assertEquals(7, queue.lines.size)
        queue.tick(0, true, items, 20000)
        assertEquals("0", queue.lines.single().item.id)
    }

    @Test fun scrollingContinuesWhileUiThreadIsBusy() {
        lateinit var root: android.view.View
        compose.setContent {
            root = androidx.compose.ui.platform.LocalView.current.rootView
            HongguoTheme { DanmakuLayer(presented(),true,Modifier.size(640.dp,360.dp).background(Color.Black)) }
        }
        compose.waitForIdle()
        val window = compose.runOnIdle { requireNotNull(surface()) }
        val worker = android.os.HandlerThread("DanmakuSampler").apply { start() }
        val handler = android.os.Handler(worker.looper)
        val image = android.graphics.Bitmap.createBitmap(960, 270, android.graphics.Bitmap.Config.ARGB_8888)
        val pixels = IntArray(image.width * image.height)
        fun left(): Int {
            val done = java.util.concurrent.CountDownLatch(1)
            android.view.PixelCopy.request(window, image, { if (it == 0) done.countDown() }, handler)
            assertTrue(done.await(1,java.util.concurrent.TimeUnit.SECONDS))
            image.getPixels(pixels,0,image.width,0,0,image.width,image.height)
            var x = image.width
            for (i in pixels.indices) if (pixels[i] and 0xffffff == 0xffffff) x = minOf(x,i % image.width)
            assertTrue(x < image.width)
            return x
        }
        try {
            android.os.SystemClock.sleep(1600)
            left()
            val start = java.util.concurrent.CountDownLatch(1)
            root.post {
                start.countDown()
                android.os.SystemClock.sleep(320)
            }
            assertTrue(start.await(1,java.util.concurrent.TimeUnit.SECONDS))
            val t = android.os.SystemClock.uptimeMillis()
            val samples = List(5) { i ->
                val delay = t + i * 65L - android.os.SystemClock.uptimeMillis()
                if (delay > 0) android.os.SystemClock.sleep(delay)
                left()
            }
            val dt = android.os.SystemClock.uptimeMillis() - t
            android.util.Log.i("DanmakuSampler","x=$samples over $dt ms")
            assertTrue("x=$samples over $dt ms",dt < 320 && samples.zipWithNext().all { (a,b) -> a - b in 2..15 })
        } finally {
            worker.quitSafely()
            image.recycle()
        }
    }

    @Test fun movingDanmakuCannotPaintOutsideThePlayerBounds() {
        compose.setContent {
            HongguoTheme {
                Box(Modifier.size(360.dp,320.dp).background(Color.Magenta).testTag("player-danmaku-viewport")) {
                            DanmakuLayer(presented(),true,Modifier.offset(x = 100.dp,y = 20.dp).size(220.dp,280.dp).background(Color.Black))
                }
            }
        }
        compose.waitForIdle()
        android.os.SystemClock.sleep(950)
        val pixels = screenshot().toPixelMap()
        val scale = compose.density.density
        val left = (100*scale).roundToInt()
        val top = (20*scale).roundToInt()
        val right = (320*scale).roundToInt()
        val bottom = (300*scale).roundToInt()
        var escapedPixel: Pair<Int,Int>? = null
        var visibleText = false
        for (y in 2 until (320*scale).toInt()-2) for (x in 2 until (360*scale).toInt()-2) {
            val color = pixels[x,y]
            if (x < left-2 || x >= right+2 || y < top-2 || y >= bottom+2) {
                if (color.red < .98f || color.green > .02f || color.blue < .98f) escapedPixel = escapedPixel ?: (x to y)
            } else if (color.red > .8f && color.green > .8f && color.blue > .8f) visibleText = true
        }
        assertTrue("The fixture must draw a visible message inside the player",visibleText)
        assertNull("Danmaku escaped the player at $escapedPixel",escapedPixel)
    }
}
