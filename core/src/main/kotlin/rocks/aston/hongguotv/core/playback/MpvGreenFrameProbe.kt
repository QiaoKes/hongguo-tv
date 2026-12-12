package rocks.aston.hongguotv.core.playback

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView

/** Optional bounded sampling never fails playback or inspects the protected direct path. */
internal class MpvGreenFrameProbe {
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0L
    private var sequence = 0L
    private var activeRequest = 0L
    private var pending: Runnable? = null
    private var timeout: Runnable? = null
    private var probes = 0
    fun cancel() {
        generation++; pending?.let(main::removeCallbacks); timeout?.let(main::removeCallbacks)
        pending = null; timeout = null; activeRequest = 0; probes = 0
    }
    fun start(surface: SurfaceView?, valid: () -> Boolean, sample: (success: Boolean, green: Boolean, number: Int) -> Unit) {
        cancel()
        if (surface == null || !valid()) return
        val token = ++generation
        fun schedule(delay: Long) {
            if (token != generation || !valid() || probes >= MpvGreenFramePolicy.MAX_PROBES) return
            pending = Runnable { request(surface, token, valid, sample) { schedule(MpvGreenFramePolicy.PROBE_INTERVAL_MS) } }.also { main.postDelayed(it, delay) }
        }
        schedule(MpvGreenFramePolicy.FIRST_PROBE_DELAY_MS)
    }
    private fun request(surface: SurfaceView, token: Long, valid: () -> Boolean, sample: (Boolean, Boolean, Int) -> Unit, again: () -> Unit) {
        pending = null
        if (token != generation || !valid() || probes >= MpvGreenFramePolicy.MAX_PROBES) return
        if (activeRequest != 0L) { again(); return }
        if (!surface.holder.surface.isValid) return
        val frame = surface.holder.surfaceFrame
        if (frame.width() < 2 || frame.height() < 2) return
        val bitmap = try { Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888) } catch (_: RuntimeException) { return } catch (_: OutOfMemoryError) { return }
        val request = ++sequence
        activeRequest = request; probes++
        timeout = Runnable {
            if (activeRequest == request) { activeRequest = 0; timeout = null; again() }
        }.also { main.postDelayed(it, 2000) }
        fun finished(): Boolean {
            val current = activeRequest == request
            if (current) { activeRequest = 0; timeout?.let(main::removeCallbacks); timeout = null }
            return current && token == generation && valid()
        }
        try {
            PixelCopy.request(surface, Rect(0, 0, frame.width(), frame.height()), bitmap, { result ->
                if (!finished()) { bitmap.recycle(); return@request }
                try {
                    val success = result == PixelCopy.SUCCESS
                    val pixels = if (success) IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) } else null
                    sample(success, MpvGreenFramePolicy.isBrokenFrame(pixels), probes)
                } catch (_: RuntimeException) { /* Disposable diagnostic. */ } catch (_: OutOfMemoryError) { /* Disposable diagnostic. */ }
                finally { bitmap.recycle() }
                again()
            }, main)
        } catch (_: RuntimeException) { finished(); bitmap.recycle(); again() }
        catch (_: OutOfMemoryError) { finished(); bitmap.recycle(); again() }
    }
}
