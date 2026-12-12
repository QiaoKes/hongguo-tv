package rocks.aston.hongguotv.core.playback

import android.view.View.MeasureSpec
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MpvSurfaceHostTest {
    @Test fun surfaceFollowsHostAcrossSidebarAndAspectChanges() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val controller = MpvPlaybackController(context)
            val host = MpvSurfaceHost(context, controller)
            val surface = host.videoSurface
            fun checkLayout(width: Int, expectedWidth: Int, expectedHeight: Int) {
                host.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY))
                host.layout(0, 0, width, 1080)
                assertSame(surface, host.getChildAt(0))
                assertEquals(expectedWidth, surface.width)
                assertEquals(expectedHeight, surface.height)
                assertEquals((width - expectedWidth) / 2, surface.left)
                assertEquals((1080 - expectedHeight) / 2, surface.top)
            }
            try {
                host.setVideoSize(1920, 1080)
                checkLayout(1520, 1520, 855)
                checkLayout(1920, 1920, 1080)
                checkLayout(1520, 1520, 855)
                host.setVideoSize(1080, 1920)
                checkLayout(1520, 608, 1080)
                host.setVideoSize(0, 0)
                checkLayout(1520, 1520, 1080)
            } finally {
                host.release()
                runBlocking { controller.close() }
            }
        }
    }
}
