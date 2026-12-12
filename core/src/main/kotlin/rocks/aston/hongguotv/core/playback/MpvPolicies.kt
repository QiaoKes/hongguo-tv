package rocks.aston.hongguotv.core.playback

import java.util.Locale
import java.net.URI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Persisted values are compatible with the existing Android application. */
enum class MpvDecodeMode(@JvmField val id: String, @JvmField val hwdec: String) {
    AUTOMATIC("mpv_auto", "auto-safe"), SOFTWARE("mpv_software", "no");

    companion object {
        @JvmStatic fun requested(id: String?): MpvDecodeMode? = entries.firstOrNull { it.id == id }
        @JvmStatic fun stored(id: String?): MpvDecodeMode = requested(id) ?: AUTOMATIC
    }
}

/** Output selection never changes decoded dimensions or crop. */
enum class MpvVideoOutput(@JvmField val vo: String, @JvmField val hardwareOnly: Boolean) {
    GPU("gpu", false), MEDIA_CODEC_SURFACE("mediacodec_embed", true);

    fun accepts(actualVo: String?, hwdec: String?): Boolean = vo == actualVo && (!hardwareOnly || hwdec == "mediacodec")

    companion object {
        @JvmStatic fun select(manufacturer: String?, board: String?, hardware: String?, mode: MpvDecodeMode, softwareFallback: Boolean): MpvVideoOutput =
            if (mode == MpvDecodeMode.AUTOMATIC && !softwareFallback && "Hisense".equals(manufacturer, true) &&
                board == "LASER_MICRO_3DTOF" && hardware == "mt9952") MEDIA_CODEC_SURFACE else GPU

        /** Direct MediaCodec output requires fitting the view, not its buffers. */
        @JvmStatic fun fit(parentWidth: Int, parentHeight: Int, videoWidth: Int, videoHeight: Int): IntArray? {
            if (minOf(parentWidth, parentHeight, videoWidth, videoHeight) <= 0) return null
            val scale = min(parentWidth.toDouble() / videoWidth, parentHeight.toDouble() / videoHeight)
            return intArrayOf((videoWidth * scale).roundToInt().coerceIn(1, parentWidth), (videoHeight * scale).roundToInt().coerceIn(1, parentHeight))
        }
    }
}

object MpvSourceTransitionPolicy {
    @JvmStatic fun mayReplaceInPlace(currentMode: MpvDecodeMode, nextMode: MpvDecodeMode, currentOutput: MpvVideoOutput,
        nextOutput: MpvVideoOutput, currentHwdec: String?, currentSessionReady: Boolean, samePlayerAndSurface: Boolean,
        stopFenceActive: Boolean, background: Boolean): Boolean {
        val software = currentMode == MpvDecodeMode.SOFTWARE && nextMode == MpvDecodeMode.SOFTWARE && currentOutput == MpvVideoOutput.GPU && nextOutput == MpvVideoOutput.GPU
        val direct = currentMode == MpvDecodeMode.AUTOMATIC && nextMode == MpvDecodeMode.AUTOMATIC && currentOutput == MpvVideoOutput.MEDIA_CODEC_SURFACE && nextOutput == MpvVideoOutput.MEDIA_CODEC_SURFACE && currentHwdec == "mediacodec"
        return (software || direct) && currentSessionReady && samePlayerAndSurface && !stopFenceActive && !background
    }
}

object MpvSurfaceLifecyclePolicy {
    enum class Action { DEFER_STOPPING_SESSION, RECREATE_ACTIVE_SESSION, RETIRE_ORPHAN, NONE }
    @JvmStatic fun onDestroyed(stopFenceActive: Boolean, sessionOwnsPlayer: Boolean, currentSession: Boolean, sharedPlayerExists: Boolean): Action = when {
        stopFenceActive -> Action.DEFER_STOPPING_SESSION
        sessionOwnsPlayer -> if (currentSession) Action.RECREATE_ACTIVE_SESSION else Action.RETIRE_ORPHAN
        sharedPlayerExists -> Action.RETIRE_ORPHAN
        else -> Action.NONE
    }
    @JvmStatic fun canReuseStoppedPlayer(stopSucceeded: Boolean, sameSurface: Boolean, surfaceAvailable: Boolean): Boolean = stopSucceeded && sameSurface && surfaceAvailable
}

object MpvStartPolicy {
    @JvmStatic fun mayStart(currentSession: Boolean, sessionAlreadyHasPlayer: Boolean, surfaceValid: Boolean): Boolean = currentSession && !sessionAlreadyHasPlayer && surfaceValid
}

object MpvDecodeStallPolicy {
    const val WINDOW_MS = 5000L
    const val MIN_DROPS_PER_WINDOW = 30L
    const val REQUIRED_STRIKES = 2
    @JvmStatic fun shouldSample(outputReady: Boolean, background: Boolean, paused: Boolean, terminal: Boolean, automatic: Boolean, hardware: Boolean, intentionalSpeedUp: Boolean): Boolean = outputReady && !background && !paused && !terminal && automatic && hardware && !intentionalSpeedUp
    @JvmStatic fun heavy(drops: Long): Boolean = drops >= MIN_DROPS_PER_WINDOW
    @JvmStatic fun heavy(drops: Long, elapsedMs: Long): Boolean = elapsedMs >= WINDOW_MS && drops >= 0 && drops * WINDOW_MS >= MIN_DROPS_PER_WINDOW * elapsedMs
    @JvmStatic fun shouldFallback(mode: MpvDecodeMode, softwareFallback: Boolean, hardware: Boolean, strikes: Int): Boolean = mode == MpvDecodeMode.AUTOMATIC && !softwareFallback && hardware && strikes >= REQUIRED_STRIKES
}

object MpvDiagnosticCadence {
    @JvmStatic fun due(now: Long, updatedAt: Long, requestedAt: Long, sameSession: Boolean): Boolean = !sameSession || now - updatedAt >= if (requestedAt > 0 && now - requestedAt < 2000) 500 else 2000
}

object MpvFallbackPolicy {
    @JvmStatic @JvmOverloads fun canRetryInSoftware(mode: MpvDecodeMode, alreadyFallback: Boolean, hardware: Boolean, reason: String?, videoDecodeError: Boolean = false): Boolean =
        mode == MpvDecodeMode.AUTOMATIC && !alreadyFallback && hardware && (reason in setOf("known_broken_profile", "green_frame", "decode_stall") || videoDecodeError && reason in setOf("media", "native_event"))
}

object MpvGreenFramePolicy {
    const val REQUIRED_GREEN_STREAK = 2
    const val MAX_PROBES = 6
    const val FIRST_PROBE_DELAY_MS = 1500L
    const val PROBE_INTERVAL_MS = 1300L
    @JvmStatic fun isBrokenFrame(pixels: IntArray?): Boolean {
        if (pixels == null || pixels.isEmpty()) return false
        val green = pixels.count { (it shr 8 and 255) >= 220 && (it shr 16 and 255) <= 36 && (it and 255) <= 36 }
        return green * 100 >= pixels.size * 99
    }
    @JvmStatic fun nextStreak(current: Int, broken: Boolean): Int = if (broken) current + 1 else 0
    @JvmStatic fun shouldFallback(streak: Int): Boolean = streak >= REQUIRED_GREEN_STREAK
}

object MpvPortraitAspectPolicy {
    const val MAX_CHECKS = 10
    @JvmStatic fun hwdec(model: String?, mode: MpvDecodeMode, softwareFallback: Boolean): String = when {
        softwareFallback -> "no"
        mode == MpvDecodeMode.AUTOMATIC && model == "MiTV4-ANSM0" -> "mediacodec-copy"
        else -> mode.hwdec
    }
    @JvmStatic fun eligible(mode: MpvDecodeMode, softwareFallback: Boolean): Boolean = mode == MpvDecodeMode.AUTOMATIC && !softwareFallback
    @JvmStatic fun clamped(width: Int, height: Int): Boolean = (width == 720 || width == 1080) && height == 1088
    @JvmStatic fun `override`(hardware: String?, codec: String?, decodedWidth: Int, decodedHeight: Int, sourceWidth: Int, sourceHeight: Int, rotation: Int, pixelAspect: Double?): String {
        if (hardware !in setOf("mediacodec", "mediacodec-copy") || !"hevc".equals(codec, true) || !clamped(decodedWidth, decodedHeight)) return ""
        if (sourceWidth != decodedWidth || sourceHeight <= max(sourceWidth, decodedHeight) || sourceHeight > 4096 || rotation % 360 != 0) return ""
        if (pixelAspect != null && (!pixelAspect.isFinite() || abs(pixelAspect - 1.0) > 0.001)) return ""
        return "$sourceWidth:$sourceHeight"
    }
    @JvmStatic fun useCachedDecodeFailure(knownBroken: Boolean, aspectCorrected: Boolean): Boolean = knownBroken && !aspectCorrected
}

class MpvDecodeMemory(stored: String?) {
    private val broken = linkedSetOf<String>()
    init { stored?.split(';')?.forEach { val value = normalizeProfile(it); if (value.isNotEmpty() && broken.size < MAX_PROFILES) broken.add(value) } }
    fun isBroken(profile: String?): Boolean = normalizeProfile(profile).let { it.isNotEmpty() && it in broken }
    fun learn(profile: String?): Boolean { val value = normalizeProfile(profile); return value.isNotEmpty() && broken.size < MAX_PROFILES && broken.add(value) }
    fun clear() = broken.clear()
    fun store(): String = broken.joinToString(";")
    companion object {
        const val STORAGE_KEY = "mpv_hwdec_broken_profiles"
        private const val MAX_PROFILES = 8
        private val atomPattern = Regex("[a-z0-9_.-]{1,40}")
        private val profilePattern = Regex("[a-z0-9_.-]{1,40}:[a-z0-9_.-]{1,40}:[0-9]{1,5}x[0-9]{1,5}")
        private fun normalize(value: String?): String = value?.trim()?.lowercase(Locale.ROOT).orEmpty()
        private fun normalizeProfile(value: String?): String = normalize(value).takeIf(profilePattern::matches).orEmpty()
        @JvmStatic fun profile(codec: String?, pixelFormat: String?, width: Int, height: Int): String {
            val c = normalize(codec); val f = normalize(pixelFormat)
            if (!atomPattern.matches(c) || !atomPattern.matches(f) || width !in 1..8192 || height !in 1..8192) return ""
            return "$c:$f:${width}x$height".takeIf(profilePattern::matches).orEmpty()
        }
    }
}

class MpvStartupProgress(startedAt: Long, positionMs: Long) {
    private val deadline = startedAt + 500
    private var baseSeconds = positionMs / 1000.0
    fun maySample(now: Long, eligible: Boolean): Boolean = eligible && now < deadline
    fun advanced(seconds: Double?, coreRunning: Boolean): Boolean {
        if (seconds == null || !seconds.isFinite() || seconds < 0) return false
        val advanced = seconds > baseSeconds + .001
        baseSeconds = seconds
        return advanced && coreRunning
    }
    companion object { const val RETRY_MS = 50L }
}

/** Only the leased, app-owned media endpoint may reach native protocol/log handling. */
object MpvMediaUriPolicy {
    @JvmStatic fun valid(value: String?): Boolean = try {
        val uri = URI(value ?: "")
        uri.scheme?.lowercase(Locale.ROOT) in setOf("http", "https") &&
            uri.host?.lowercase(Locale.ROOT) in setOf("127.0.0.1", "localhost", "[::1]", "::1") &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
            Regex("/minireel-proxy/media/[a-f0-9]{24}\\.mp4").matches(uri.path.orEmpty())
    } catch (_: Exception) { false }
}

/** Crop letterboxing from artwork without changing video buffers or player bounds. */
object MpvPortraitBackdropGeometry {
    @JvmStatic fun crop(width: Int, height: Int, aspect: Double): IntArray? {
        if (width < 2 || height < 2 || !aspect.isFinite() || aspect <= 0 || aspect >= 1) return null
        val w = (height * aspect).roundToInt().coerceIn(1, width)
        val h = (width / aspect).roundToInt().coerceIn(1, height)
        val left = (width - w) / 2; val top = (height - h) / 2
        return intArrayOf(left, top, left + w, top + h)
    }
}
