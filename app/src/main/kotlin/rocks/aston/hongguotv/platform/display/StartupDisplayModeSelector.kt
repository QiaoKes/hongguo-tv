package rocks.aston.hongguotv.platform.display

import kotlin.math.abs

/** An enumerated output mode, not evidence of the UI buffer's resolution. */
data class DisplayModeRequest(
    val modeId: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Float,
)

/** Only the requested 4K/60 combination qualifies; fallback belongs to the system. */
object StartupDisplayModeSelector {
    private const val WIDTH = 3840
    private const val HEIGHT = 2160
    private const val REFRESH_RATE = 60f
    // Include real fractional 59.94Hz modes without accepting 50/90/120Hz modes.
    private const val MIN_REFRESH_RATE = 59.8f
    private const val MAX_REFRESH_RATE = 60.1f

    fun select(enabled: Boolean, modes: List<DisplayModeRequest>): DisplayModeRequest? {
        if (!enabled) return null
        return modes.asSequence().filter { mode ->
            mode.modeId > 0 && mode.width == WIDTH && mode.height == HEIGHT &&
                mode.refreshRate.isFinite() && mode.refreshRate in MIN_REFRESH_RATE..MAX_REFRESH_RATE
        }.minWithOrNull(compareBy<DisplayModeRequest> { abs(it.refreshRate - REFRESH_RATE) }.thenBy { it.modeId })
    }
}
