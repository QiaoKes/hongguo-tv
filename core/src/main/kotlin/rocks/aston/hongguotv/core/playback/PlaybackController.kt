package rocks.aston.hongguotv.core.playback

import android.view.Surface
import android.view.SurfaceView
import android.graphics.Bitmap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import rocks.aston.hongguotv.core.model.AppFailure
import rocks.aston.hongguotv.core.model.DecodeMode
import rocks.aston.hongguotv.core.model.PlaybackIdentity
import rocks.aston.hongguotv.core.model.PlaybackSnapshot
import rocks.aston.hongguotv.core.model.PlaybackSourceIdentity
import rocks.aston.hongguotv.core.model.PreparedMedia

sealed interface PlaybackEvent {
    val source: PlaybackSourceIdentity
    /** Configured presentation readiness; libmpv has no optical first-frame callback. */
    data class PresentationReady(override val source: PlaybackSourceIdentity, val width: Int, val height: Int) : PlaybackEvent
    data class Ended(override val source: PlaybackSourceIdentity) : PlaybackEvent
    data class Failed(override val source: PlaybackSourceIdentity, val failure: AppFailure) : PlaybackEvent
    data class SoftwareFallback(override val source: PlaybackSourceIdentity, val reason: String) : PlaybackEvent
}

/** A controller owns exactly one MPV client/decoder. All mutators reduce on main. */
interface PlaybackController {
    val state: StateFlow<PlaybackSnapshot>
    val events: Flow<PlaybackEvent>
    fun attachSurface(surface: Surface, epoch: Long, width: Int, height: Int)
    fun detachSurface(epoch: Long)
    /** Optional view binding supplies bounded green-frame probes and direct-output view fitting. */
    fun bindSurfaceView(view: SurfaceView?)
    fun play(identity: PlaybackIdentity, source: PreparedMedia, startMs: Long = 0, playWhenReady: Boolean = true)
    fun pause()
    fun resume()
    fun seekTo(positionMs: Long)
    fun setSpeed(speed: Double)
    fun setDecodeMode(mode: DecodeMode)
    fun setVolume(volume: Double)
    fun setMuted(muted: Boolean)
    fun setForeground(foreground: Boolean)
    fun setVideoVisible(visible: Boolean)
    fun requestDiagnostics()
    /** Optional portrait artwork, captured from the current source only. Caller owns the bitmap. */
    suspend fun captureBackdrop(): Bitmap?
    /** Demux only. A candidate never means a decoded frame is ready. */
    fun prepareCandidate(ticket: String, source: PreparedMedia)
    fun cancelCandidate(ticket: String? = null)
    /** Returns only after native use of the old source has ended. Keep its media lease until then. */
    suspend fun stop()
    suspend fun close()
}
