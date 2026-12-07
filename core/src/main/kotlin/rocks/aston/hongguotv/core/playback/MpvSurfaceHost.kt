package rocks.aston.hongguotv.core.playback

import android.content.Context
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import java.util.concurrent.atomic.AtomicLong

/** Retain this host above source/overlay recompositions; it contains the sole SurfaceView. */
class MpvSurfaceHost(context: Context, private val controller: PlaybackController) : FrameLayout(context), SurfaceHolder.Callback {
    val videoSurface = SurfaceView(context).apply { isFocusable = false; isFocusableInTouchMode = false }
    private var epoch = nextEpoch.incrementAndGet()
    init {
        isFocusable = false
        addView(videoSurface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        videoSurface.holder.addCallback(this)
        controller.bindSurfaceView(videoSurface)
    }
    override fun surfaceCreated(holder: SurfaceHolder) {
        epoch = nextEpoch.incrementAndGet()
        controller.attachSurface(holder.surface, epoch, holder.surfaceFrame.width(), holder.surfaceFrame.height())
    }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = controller.attachSurface(holder.surface, epoch, width, height)
    override fun surfaceDestroyed(holder: SurfaceHolder) = controller.detachSurface(epoch)
    fun release() {
        videoSurface.holder.removeCallback(this)
        controller.detachSurface(epoch)
        controller.bindSurfaceView(null)
    }
    companion object { private val nextEpoch = AtomicLong() }
}
