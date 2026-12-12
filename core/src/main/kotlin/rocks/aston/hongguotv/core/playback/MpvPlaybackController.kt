package rocks.aston.hongguotv.core.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceControl
import android.view.SurfaceView
import android.widget.FrameLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import rocks.aston.hongguotv.MPVLib
import rocks.aston.hongguotv.core.model.*
import java.util.Locale
import kotlin.math.roundToLong
import kotlin.math.roundToInt
import kotlin.coroutines.resume

data class MpvDevice(val manufacturer: String, val board: String, val hardware: String, val model: String) {
    companion object { fun current() = MpvDevice(Build.MANUFACTURER, Build.BOARD, Build.HARDWARE, Build.MODEL) }
}

/** One retained main-thread MPV client. Source/Surface/playlist boundaries guard every callback. */
class MpvPlaybackController(context: Context, private val device: MpvDevice = MpvDevice.current(),
    private val mediaDiagnostics: (String) -> MediaDiagnostics? = { null }) : PlaybackController {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val preferences = context.getSharedPreferences("hongguo_mpv_playback", Context.MODE_PRIVATE)
    private var decodeMode = MpvDecodeMode.stored(preferences.getString("mpv_decode_mode", null))
    private val decodeMemory = MpvDecodeMemory(preferences.getString(MpvDecodeMemory.STORAGE_KEY, null))
    private val mutableState = MutableStateFlow(PlaybackSnapshot(identity = null))
    override val state = mutableState.asStateFlow()
    private val eventChannel = Channel<PlaybackEvent>(Channel.UNLIMITED)
    override val events = eventChannel.receiveAsFlow()
    private var sequence = 0L
    private var current: Session? = null
    private var player: MPVLib? = null
    private var playerOutput: MpvVideoOutput? = null
    private var playerAttached = false
    private var quiescent = true
    private var surface: Surface? = null
    private var surfaceEpoch = -1L
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var surfaceView: SurfaceView? = null
    private var foreground = true
    private var videoVisible = true
    private var closed = false
    private var closing = false
    private var speed = 1.0
    private var volume = 1.0
    private var muted = false
    private val transition = MpvTransitionState<Session>()
    private val fence = MpvStopFence()
    private var stoppingPlayer: MPVLib? = null
    private var stopSurfaceEpoch = -1L
    private var stopSequence = 0L
    private var stopStartedAt = 0L
    private var lastStopFenceMs = 0L
    private var stopTimeout: Runnable? = null
    private val stopWaiters = mutableListOf<CompletableDeferred<Unit>>()
    private val greenProbe = MpvGreenFrameProbe()
    private var candidateTicket: String? = null
    private var candidateUri: String? = null
    private var candidateExpiry: Runnable? = null
    private var backdropBusy = false
    private var backdropRequestedAt = -1000L

    private class Session(
        val sourceIdentity: PlaybackSourceIdentity,
        val media: PreparedMedia,
        val mode: MpvDecodeMode,
        var positionMs: Long,
        var wantsPlay: Boolean,
        val softwareFallback: Boolean = false,
        val fallbackReason: String = "",
    ) {
        var player: MPVLib? = null
        var output = MpvOutputState()
        var ready = false
        var readyAt = 0L
        var terminal = false
        var completedEof = false
        var pendingSeek = false
        var inPlace = false
        var pauseAfterFrame = false
        var surfaceEpoch = -1L
        var presentationEpoch = 0L
        var fileEntryId = -1L
        val sourceSwitch = MpvSourceSwitchState()
        var durationMs = media.durationMs ?: 0
        var bufferedUntilMs = 0L
        var phase = PlaybackPhase.BUFFERING
        var failure: AppFailure? = null
        var timeout: Runnable? = null
        var startupProgress: Runnable? = null
        var aspectOverride = ""
        var aspectWidth = 0
        var aspectHeight = 0
        var aspectChecks = 0
        var greenStreak = 0
        var greenProbes = 0
        var dropSampleAt = 0L
        var dropBase = 0L
        var stallStrikes = 0
        var droppedFrames = 0L
        var diagnosticsRequestedAt = 0L
        var diagnosticAt = 0L
        var decoderName: String? = null
        var layout: LongArray? = null
        var loadRequestedAt = 0L
        var fileLoadedAt = 0L
        var telemetry: List<String> = emptyList()
    }

    private fun onMain(action: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action) }
    private fun isCurrent(target: Session): Boolean = !closed && current === target && !target.terminal
    private fun available(): Boolean = surface?.isValid == true
    private fun output(target: Session): MpvVideoOutput = MpvVideoOutput.select(device.manufacturer, device.board, device.hardware, target.mode, target.softwareFallback)
    private fun hwdec(target: Session): String = if (output(target).hardwareOnly) "mediacodec" else MpvPortraitAspectPolicy.hwdec(device.model, target.mode, target.softwareFallback)

    override fun bindSurfaceView(view: SurfaceView?) = onMain {
        if (surfaceView !== view) greenProbe.cancel()
        surfaceView = view
        current?.let(::fitSurface)
        applyVisibility()
    }
    override fun attachSurface(surface: Surface, epoch: Long, width: Int, height: Int) = onMain {
        if (closed || closing || epoch < surfaceEpoch) return@onMain
        if (this.surface != null && (surfaceEpoch != epoch || this.surface !== surface)) loseSurface()
        this.surface = surface; surfaceEpoch = epoch; surfaceWidth = width; surfaceHeight = height
        applyVisibility()
        if (fence.isActive()) return@onMain
        if (installPending()) return@onMain
        current?.let { target -> guarded(target) { updateSurfaceSize(target); if (target.player == null) armTimeout(target); start(target); rendered(target) } }
    }
    override fun detachSurface(epoch: Long) = onMain {
        if (epoch != surfaceEpoch) return@onMain
        surface = null; surfaceWidth = 0; surfaceHeight = 0
        loseSurface()
    }
    private fun loseSurface() {
        greenProbe.cancel()
        val target = current
        when (MpvSurfaceLifecyclePolicy.onDestroyed(fence.isActive(), target?.player != null, target?.let(::isCurrent) == true, player != null)) {
            MpvSurfaceLifecyclePolicy.Action.DEFER_STOPPING_SESSION -> Unit
            MpvSurfaceLifecyclePolicy.Action.RECREATE_ACTIVE_SESSION -> target?.let {
                try { readProgress(it) } catch (_: RuntimeException) { /* Surface retirement still owns cleanup. */ }
                dispose(it)
                it.presentationEpoch++
                it.output = MpvOutputState()
                it.ready = false; it.readyAt = 0; it.fileEntryId = -1
                it.aspectOverride = ""; it.aspectChecks = 0
                it.phase = PlaybackPhase.BUFFERING
                publish(it)
            }
            MpvSurfaceLifecyclePolicy.Action.RETIRE_ORPHAN -> {
                target?.let { it.player = null; it.output.attached = false; it.ready = false }
                retire(player)
            }
            MpvSurfaceLifecyclePolicy.Action.NONE -> Unit
        }
    }

    override fun play(identity: PlaybackIdentity, source: PreparedMedia, startMs: Long, playWhenReady: Boolean) = onMain {
        if (closed || closing) return@onMain
        val next = Session(PlaybackSourceIdentity(identity, ++sequence, source.id), source, decodeMode, startMs.coerceAtLeast(0), playWhenReady)
        // Exact URL adoption must not send prefetch-file "" immediately before loadfile.
        clearCandidate(cancelNative = candidateUri != source.uri)
        if (fence.isActive()) { transition.queue(next); return@onMain }
        val previous = current
        if (previous == null && (player == null || quiescent)) install(next)
        else if (validMediaUri(source.uri) && previous != null && previous.media.uri != source.uri && mayReplace(previous, next)) replace(previous, next)
        else requestStop(next)
    }

    private fun mayReplace(old: Session, next: Session): Boolean {
        val ready = current === old && (!old.terminal || old.completedEof) && old.failure == null && old.fileEntryId >= 0 && old.output.loaded && old.ready
        val binding = old.player != null && old.player === player && playerOutput == old.output.videoOutput && old.output.attached && playerAttached && !quiescent && old.surfaceEpoch == surfaceEpoch && available()
        return MpvSourceTransitionPolicy.mayReplaceInPlace(old.mode, next.mode, old.output.videoOutput, output(next), old.output.hwdec, ready, binding, fence.isActive(), !foreground)
    }
    private fun replace(old: Session, target: Session) {
        cancelTimers(old); greenProbe.cancel()
        old.terminal = true; old.player = null
        lastStopFenceMs = 0
        current = target; target.player = player; target.inPlace = true
        target.sourceSwitch.inheritRetiredEntries(old.sourceSwitch)
        target.sourceSwitch.begin(old.fileEntryId)
        if (old.output.endFileSeen || old.completedEof) target.sourceSwitch.notePreviousEndFile(old.fileEntryId)
        target.output.attached = playerAttached; target.surfaceEpoch = surfaceEpoch
        updateSurfaceSize(target); fitSurface(target); armTimeout(target)
        videoVisible = true; applyVisibility(); publish(target)
        guarded(target) { load(target) }
    }
    private fun install(target: Session) {
        transition.takePlayIntent()?.let { target.wantsPlay = it }
        current = target
        if (!validMediaUri(target.media.uri)) { fail(target, "source", FailureKind.INVALID_INPUT); return }
        videoVisible = true; applyVisibility(); fitSurface(target)
        armTimeout(target); publish(target); start(target)
    }
    private fun start(target: Session) {
        if (!MpvStartPolicy.mayStart(isCurrent(target), target.player != null, available()) || !foreground) return
        guarded(target) {
            val active = ensurePlayer(target)
            target.player = active
            if (!playerAttached) { active.attachSurface(checkNotNull(surface)); playerAttached = true }
            target.output.attached = playerAttached; target.surfaceEpoch = surfaceEpoch
            updateSurfaceSize(target)
            load(target)
        }
    }
    private fun load(target: Session) {
        val active = checkNotNull(target.player)
        active.setPropertyString("hwdec", hwdec(target))
        active.setPropertyString("video-aspect-override", "no")
        active.setPropertyString("force-window", "yes")
        active.setPropertyBoolean("mute", muted || target.inPlace && !target.wantsPlay)
        active.setPropertyDouble("volume", volume * 100)
        active.setPropertyDouble("speed", speed)
        active.setPropertyBoolean("pause", true)
        target.pendingSeek = target.positionMs > 0
        target.loadRequestedAt = SystemClock.uptimeMillis()
        SwitchTiming.mark("load inplace=${target.inPlace}")
        active.command(arrayOf("loadfile", target.media.uri, "replace"))
        target.output.openRequested = true; quiescent = false
    }
    private fun ensurePlayer(target: Session): MPVLib {
        val selected = output(target)
        if (player != null && playerOutput != selected) retire(player)
        player?.let { return it }
        val active = MPVLib.create(appContext)
        try {
            fun option(name: String, value: String) { check(active.setOptionString(name, value) >= 0) { "MPV option rejected: $name" } }
            option("config", "no"); option("terminal", "no"); option("vo", selected.vo); option("hwdec", hwdec(target))
            if (selected.hardwareOnly) {
                option("hwdec-codecs", "all"); option("vd-lavc-software-fallback", "no")
                if (MPVLib.decoderReuseSupported()) option("vd-lavc-mediacodec-reuse", "yes")
            } else {
                mapOf("gpu-context" to "android", "opengl-es" to "yes", "scale" to "bilinear", "dscale" to "bilinear", "dither" to "no",
                    "correct-downscaling" to "no", "linear-downscaling" to "no", "sigmoid-upscaling" to "no", "keepaspect" to "yes",
                    "panscan" to "0", "video-align-x" to "0", "video-align-y" to "0").forEach { (name, value) -> option(name, value) }
            }
            mapOf("ao" to "audiotrack,opensles", "audiotrack-pcm-float" to "no", "audio-samplerate" to "48000", "audio-delay" to "0",
                "keep-open" to "yes", "idle" to "yes", "force-window" to "no", "osd-level" to "0", "input-default-bindings" to "no",
                "input-vo-keyboard" to "no", "sid" to "no", "cache" to "yes", "demuxer-max-bytes" to "32MiB", "demuxer-max-back-bytes" to "8MiB", "network-timeout" to "15").forEach { (name, value) -> option(name, value) }
            player = active; playerOutput = selected
            active.addObserver(Observer(active))
            active.init()
            listOf("eof-reached", "pause", "paused-for-cache", "vo-configured", "core-idle").forEach { active.observeProperty(it, MPVLib.MpvFormat.MPV_FORMAT_FLAG) }
            return active
        } catch (failure: Throwable) {
            if (failure !is RuntimeException && failure !is LinkageError) throw failure
            retire(active)
            throw failure
        }
    }

    private inner class Observer(private val active: MPVLib) : MPVLib.EventObserver {
        private fun post(action: (Session) -> Unit) {
            if (fence.isActive() && stoppingPlayer === active) { fence.onEvent(); return }
            val observed = current ?: return
            val revision = observed.sourceIdentity.sourceRevision
            val presentation = observed.presentationEpoch
            main.post {
                if (observed.sourceIdentity.sourceRevision == revision && observed.presentationEpoch == presentation && observed.player === active && isCurrent(observed)) guarded(observed) { action(observed) }
            }
        }
        override fun error() = post { fail(it, "native_event") }
        override fun outputMessage(component: Int, level: Int) = post { it.output.message(component, level); publish(it) }
        override fun diagnosticMessage(code: Int) = post { it.output.diagnostic(code); publish(it) }
        override fun startFile(playlistEntryId: Long) {
            if (fence.isActive() && stoppingPlayer === active) { fence.onEvent(); return }
            val observed = current
            main.post {
                val target = current
                if (target?.inPlace == true && target.sourceSwitch.isPreviousEntry(playlistEntryId)) return@post
                if (observed == null || target !== observed || !isCurrent(observed) || observed.player !== active) return@post
                if (!target.sourceSwitch.onStartFile(playlistEntryId)) { if (target.inPlace) restartThroughFence(target); return@post }
                target.fileEntryId = playlistEntryId
            }
        }
        override fun endFile(reason: Int, error: Int, playlistEntryId: Long) {
            if (fence.isActive() && stoppingPlayer === active) { fence.onEndFile(); return }
            val observed = current
            main.post {
                val target = current
                if (target?.inPlace == true && target.sourceSwitch.notePreviousEndFile(playlistEntryId)) return@post
                if (observed == null || target !== observed || !isCurrent(observed) || observed.player !== active) return@post
                guarded(target) {
                    if (target.inPlace && playlistEntryId < 0) { restartThroughFence(target); return@guarded }
                    if (target.sourceSwitch.notePreviousEndFile(playlistEntryId)) return@guarded
                    if (playlistEntryId >= 0 && target.fileEntryId >= 0 && playlistEntryId != target.fileEntryId || !target.sourceSwitch.acceptsEndFile(playlistEntryId)) return@guarded
                    target.output.endFileSeen = true; target.output.endFileReason = reason; target.output.endFileError = error
                    // Failure before FILE_LOADED is terminal too. Waiting for an output
                    // timeout here discards the actual demux/EGL/audio error from MPV.
                    if (MpvNativeFailure.isEndFileFailure(reason, error)) {
                        fail(target, "media", if (error == -14 || error == -15) FailureKind.OUTPUT else FailureKind.DECODER, nativeCode = error)
                        return@guarded
                    }
                    if (target.inPlace) return@guarded
                    if (!target.output.loaded) return@guarded
                    if (reason == 0 && target.ready) finish(target)
                }
            }
        }
        override fun commandReply(requestId: Long, error: Int) {
            if (fence.isActive() && stoppingPlayer === active && fence.onCommandReply(requestId, error) && fence.failed()) finishStop(false)
        }
        override fun eventsDrained() {
            if (fence.isActive() && stoppingPlayer === active && fence.onEventsDrained()) finishStop(true)
        }
        override fun eventProperty(name: String, value: Boolean) = post { target ->
            val actual = active.getPropertyBoolean(name) ?: value
            when (name) {
                "core-idle" -> { target.output.coreIdle = actual; publish(target) }
                "vo-configured" -> { target.output.configured = actual; if (!target.inPlace) rendered(target) }
                "eof-reached" -> if (actual && target.ready && !target.inPlace) finish(target)
                "paused-for-cache" -> if (target.ready && target.wantsPlay && foreground && !target.inPlace) { target.phase = if (actual) PlaybackPhase.BUFFERING else PlaybackPhase.PLAYING; publish(target) }
                "pause" -> if (target.ready && foreground && !target.inPlace) { target.phase = if (actual) PlaybackPhase.PAUSED else PlaybackPhase.PLAYING; publish(target) }
            }
        }
        override fun event(value: Int) = post { target ->
            when (value) {
                MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                    if (!target.sourceSwitch.onFileLoaded()) return@post
                    target.output.loaded = true
                    target.fileLoadedAt = SystemClock.uptimeMillis()
                    applyPortraitAspect(target)
                    if (shouldUseKnownFallback(target)) { retrySoftware(target, "known_broken_profile", false); return@post }
                    if (target.pendingSeek) { active.command(arrayOf("seek", (target.positionMs / 1000.0).toString(), "absolute+exact")); target.pendingSeek = false }
                    if (target.inPlace && !target.wantsPlay) { target.pauseAfterFrame = true; active.setPropertyBoolean("mute", true); active.setPropertyBoolean("pause", false) }
                    else applyPlayState(target)
                    publish(target)
                }
                MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
                    if (!target.sourceSwitch.onPlaybackRestart()) return@post
                    target.inPlace = false; target.output.restarted = true
                    rendered(target)
                    if (target.pauseAfterFrame) { target.pauseAfterFrame = false; active.setPropertyBoolean("pause", true); active.setPropertyBoolean("mute", muted) }
                }
            }
        }
    }

    private fun guarded(target: Session, action: () -> Unit) {
        if (!isCurrent(target)) return
        try { action() } catch (_: LinkageError) { fail(target, "initialization") } catch (_: RuntimeException) { fail(target, "player") }
    }
    private fun applyPlayState(target: Session) {
        if (isCurrent(target)) target.player?.setPropertyBoolean("pause", !foreground || !target.wantsPlay)
    }
    private fun armTimeout(target: Session) {
        target.timeout?.let(main::removeCallbacks); target.timeout = null
        if (!foreground || target.ready) return
        target.timeout = Runnable { if (isCurrent(target) && !target.ready && foreground) fail(target, "output_timeout", FailureKind.OUTPUT) }.also { main.postDelayed(it, 25000) }
    }
    private fun rendered(target: Session) {
        if (!isCurrent(target)) return
        val active = target.player ?: return
        target.output.width = active.getPropertyInt("dwidth") ?: 0
        target.output.height = active.getPropertyInt("dheight") ?: 0
        target.output.vo = active.getPropertyString("current-vo").orEmpty()
        target.output.hwdec = active.getPropertyString("hwdec-current").orEmpty()
        target.output.videoOutput = output(target)
        target.output.configured = active.getPropertyBoolean("vo-configured") == true
        active.getPropertyBoolean("core-idle")?.let { target.output.coreIdle = it }
        if (target.inPlace || !target.output.ready(available())) return
        applyPortraitAspect(target); fitSurface(target)
        if (shouldUseKnownFallback(target)) { retrySoftware(target, "known_broken_profile", false); return }
        if (!target.ready) {
            target.ready = true; target.readyAt = SystemClock.uptimeMillis()
            SwitchTiming.mark("ready hw=${target.output.hwdec}")
            target.timeout?.let(main::removeCallbacks); target.timeout = null
            eventChannel.trySend(PlaybackEvent.PresentationReady(target.sourceIdentity, target.output.width, target.output.height))
            armGreenProbe(target); armStartupProgress(target)
        }
        if (foreground) target.phase = if (target.wantsPlay) PlaybackPhase.PLAYING else PlaybackPhase.PAUSED
        publish(target)
    }
    private fun updateSurfaceSize(target: Session) {
        target.output.surfaceWidth = surfaceWidth; target.output.surfaceHeight = surfaceHeight
        if (target.player != null && target.output.attached && !output(target).hardwareOnly && surfaceWidth > 0 && surfaceHeight > 0) target.player?.setPropertyString("android-surface-size", "${surfaceWidth}x$surfaceHeight")
    }
    private fun fitSurface(target: Session) {
        if (fence.isActive()) return
        val view = surfaceView ?: return
        val parent = view.parent as? FrameLayout ?: return
        val direct = output(target).hardwareOnly
        // Retain the last geometry until the replacement has reported its own dimensions.
        if (direct && (target.output.width <= 0 || target.output.height <= 0)) return
        if (parent is MpvSurfaceHost) {
            parent.setVideoSize(if (direct) target.output.width else 0, if (direct) target.output.height else 0)
            return
        }
        val fit = if (direct) MpvVideoOutput.fit(parent.width, parent.height, target.output.width, target.output.height) ?: return else null
        val width = fit?.get(0) ?: FrameLayout.LayoutParams.MATCH_PARENT
        val height = fit?.get(1) ?: FrameLayout.LayoutParams.MATCH_PARENT
        val previous = view.layoutParams
        if (previous.width != width || previous.height != height) view.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.CENTER)
    }
    private fun applyPortraitAspect(target: Session) {
        val active = target.player ?: return
        if (!target.output.loaded || !MpvPortraitAspectPolicy.eligible(target.mode, target.softwareFallback)) return
        if (target.aspectOverride.isNotEmpty()) { target.output.width = target.aspectWidth; target.output.height = target.aspectHeight; return }
        if (target.aspectChecks++ >= MpvPortraitAspectPolicy.MAX_CHECKS) return
        try {
            val w = active.getPropertyInt("video-dec-params/w") ?: 0; val h = active.getPropertyInt("video-dec-params/h") ?: 0
            if (!MpvPortraitAspectPolicy.clamped(w, h)) return
            val sw = active.getPropertyInt("current-tracks/video/demux-w") ?: 0; val sh = active.getPropertyInt("current-tracks/video/demux-h") ?: 0
            val aspect = MpvPortraitAspectPolicy.`override`(active.getPropertyString("hwdec-current"), active.getPropertyString("current-tracks/video/codec").orEmpty().ifEmpty { active.getPropertyString("video-format").orEmpty() }, w, h, sw, sh, active.getPropertyInt("current-tracks/video/demux-rotation") ?: 0, active.getPropertyDouble("current-tracks/video/demux-par"))
            if (aspect.isEmpty()) return
            active.setPropertyString("video-aspect-override", aspect)
            target.aspectOverride = aspect; target.aspectWidth = sw; target.aspectHeight = sh
            target.output.width = sw; target.output.height = sh
        } catch (_: RuntimeException) { /* Missing optional geometry must not fail playback. */ }
    }
    private fun isHardware(active: MPVLib?): Boolean = active?.getPropertyString("hwdec-current")?.trim()?.lowercase(Locale.ROOT)?.startsWith("mediacodec") == true
    private fun decodeProfile(target: Session): String {
        val active = target.player ?: return ""
        var width = active.getPropertyInt("width") ?: 0; var height = active.getPropertyInt("height") ?: 0
        if (width < 1 || height < 1) { width = active.getPropertyInt("dwidth") ?: 0; height = active.getPropertyInt("dheight") ?: 0 }
        return MpvDecodeMemory.profile(active.getPropertyString("video-codec"), active.getPropertyString("video-params/pixelformat"), width, height)
    }
    private fun shouldUseKnownFallback(target: Session): Boolean = !output(target).hardwareOnly && target.mode == MpvDecodeMode.AUTOMATIC && !target.softwareFallback && isHardware(target.player) && MpvPortraitAspectPolicy.useCachedDecodeFailure(decodeMemory.isBroken(decodeProfile(target)), target.aspectOverride.isNotEmpty())
    private fun armGreenProbe(target: Session) {
        if (output(target).hardwareOnly || target.mode != MpvDecodeMode.AUTOMATIC || target.softwareFallback || !isHardware(target.player)) { greenProbe.cancel(); return }
        greenProbe.start(surfaceView, { isCurrent(target) && target.ready && foreground && isHardware(target.player) }) { success, green, number ->
            if (!isCurrent(target)) return@start
            target.greenProbes = number; target.greenStreak = MpvGreenFramePolicy.nextStreak(target.greenStreak, success && green)
            if (MpvGreenFramePolicy.shouldFallback(target.greenStreak)) retrySoftware(target, "green_frame", true)
        }
    }
    private fun retrySoftware(target: Session, reason: String, remember: Boolean) {
        if (!isCurrent(target) || output(target).hardwareOnly || !MpvFallbackPolicy.canRetryInSoftware(target.mode, target.softwareFallback, isHardware(target.player), reason, target.output.videoDecodeError())) return
        if (remember && decodeMemory.learn(decodeProfile(target))) preferences.edit().putString(MpvDecodeMemory.STORAGE_KEY, decodeMemory.store()).apply()
        readProgress(target)
        eventChannel.trySend(PlaybackEvent.SoftwareFallback(target.sourceIdentity, reason))
        requestStop(Session(PlaybackSourceIdentity(target.sourceIdentity.playback, ++sequence, target.media.id), target.media, target.mode, target.positionMs, target.wantsPlay, true, reason))
    }
    private fun restartThroughFence(target: Session) {
        requestStop(Session(PlaybackSourceIdentity(target.sourceIdentity.playback, ++sequence, target.media.id), target.media, target.mode, target.positionMs, target.wantsPlay, target.softwareFallback, target.fallbackReason))
    }
    private fun checkStall(target: Session) {
        val active = target.player ?: return
        val hardware = isHardware(active)
        if (!MpvDecodeStallPolicy.shouldSample(target.ready, !foreground, !target.wantsPlay, target.terminal, target.mode == MpvDecodeMode.AUTOMATIC, hardware && !target.softwareFallback && !output(target).hardwareOnly, speed > 1)) { target.dropSampleAt = 0; target.dropBase = 0; target.stallStrikes = 0; return }
        val now = SystemClock.uptimeMillis()
        if (target.dropSampleAt > 0 && now - target.dropSampleAt < MpvDecodeStallPolicy.WINDOW_MS) return
        val drops = active.getPropertyInt("decoder-frame-drop-count")?.toLong()?.takeIf { it >= 0 } ?: return
        target.droppedFrames = drops
        if (target.dropSampleAt == 0L || drops < target.dropBase) { target.dropSampleAt = now; target.dropBase = drops; target.stallStrikes = 0; return }
        val elapsed = now - target.dropSampleAt
        if (elapsed < MpvDecodeStallPolicy.WINDOW_MS) return
        target.stallStrikes = if (MpvDecodeStallPolicy.heavy(drops - target.dropBase, elapsed)) target.stallStrikes + 1 else 0
        target.dropSampleAt = now; target.dropBase = drops
        if (MpvDecodeStallPolicy.shouldFallback(target.mode, target.softwareFallback, hardware, target.stallStrikes)) retrySoftware(target, "decode_stall", false)
    }
    private fun finish(target: Session) {
        if (!isCurrent(target) || target.completedEof) return
        readProgress(target); cancelTimers(target); greenProbe.cancel()
        target.completedEof = true; target.phase = PlaybackPhase.ENDED
        publish(target); eventChannel.trySend(PlaybackEvent.Ended(target.sourceIdentity))
        target.terminal = true; target.player?.setPropertyBoolean("pause", true)
    }
    private fun fail(target: Session, reason: String, kind: FailureKind = FailureKind.DECODER, nativeCode: Int = 0) {
        if (!isCurrent(target)) return
        if (!output(target).hardwareOnly && MpvFallbackPolicy.canRetryInSoftware(target.mode, target.softwareFallback, isHardware(target.player), reason, target.output.videoDecodeError())) { retrySoftware(target, reason, false); return }
        val failure = AppFailure(kind, "Playback failed", code = reason, stage = "mpv", retryable = false)
        target.failure = failure; target.phase = PlaybackPhase.FAILED
        target.output.endFileError = MpvNativeFailure.retainedError(target.output.endFileError, nativeCode)
        publish(target); eventChannel.trySend(PlaybackEvent.Failed(target.sourceIdentity, failure))
        target.terminal = true; dispose(target); videoVisible = false; applyVisibility()
    }

    private fun readProgress(target: Session) {
        val active = target.player ?: return
        active.getPropertyDouble("time-pos")?.takeIf { it.isFinite() }?.let { target.positionMs = (it * 1000).roundToLong().coerceAtLeast(0) }
        active.getPropertyDouble("duration")?.takeIf { it.isFinite() }?.let { target.durationMs = (it * 1000).roundToLong().coerceAtLeast(0) }
        target.bufferedUntilMs = active.getPropertyDouble("demuxer-cache-time")?.takeIf { it.isFinite() && it >= 0 }?.let { (it * 1000).roundToLong().coerceAtLeast(target.positionMs) } ?: target.positionMs
    }
    private fun armStartupProgress(target: Session) {
        target.startupProgress?.let(main::removeCallbacks)
        val active = target.player
        val epoch = target.surfaceEpoch
        val probe = MpvStartupProgress(SystemClock.uptimeMillis(), target.positionMs)
        val runnable = object : Runnable {
            override fun run() {
                val eligible = isCurrent(target) && target.player === active && active != null && target.ready && !target.inPlace && target.wantsPlay && foreground && target.surfaceEpoch == epoch && surfaceEpoch == epoch && playerAttached && available()
                if (!probe.maySample(SystemClock.uptimeMillis(), eligible)) { target.startupProgress = null; return }
                guarded(target) {
                    if (probe.advanced(active?.getPropertyDouble("time-pos"), active?.getPropertyBoolean("core-idle") == false)) {
                        target.startupProgress = null; target.output.coreIdle = false; readProgress(target); publish(target)
                    } else main.postDelayed(this, MpvStartupProgress.RETRY_MS)
                }
            }
        }
        target.startupProgress = runnable; main.post(runnable)
    }
    private val progress = object : Runnable {
        override fun run() {
            if (closed) return
            current?.let { target -> guarded(target) {
                if (!target.ready) rendered(target)
                if (isCurrent(target) && target.ready) { applyPortraitAspect(target); readProgress(target); checkStall(target); publish(target) }
            } }
            main.postDelayed(this, 500)
        }
    }
    init { main.post(progress) }
    private fun publish(target: Session) {
        if (current !== target) return
        // Before output readiness a reused client can still report the previous video's properties.
        if (target.ready) updateTelemetry(target)
        val actual = when (target.output.hwdec) { "no", "" -> if (target.ready) HardwareDecode.SOFTWARE else HardwareDecode.UNKNOWN; "mediacodec" -> HardwareDecode.HARDWARE; "mediacodec-copy" -> HardwareDecode.HARDWARE_COPY; else -> HardwareDecode.UNKNOWN }
        val safe = buildList {
            add("surface=SurfaceView")
            add("hwdec_requested=${target.mode.hwdec}")
            add("hwdec_active_request=${hwdec(target)}")
            add("hardware_only=${output(target).hardwareOnly}")
            add("video_output_requested=${output(target).vo}")
            add("frame_signal=playback-restart")
            add("output=${target.output.width}x${target.output.height}")
            add("surface_size=${target.output.surfaceWidth}x${target.output.surfaceHeight}")
            add("surface_attached=${target.output.attached && available()}")
            add("surface_visible=${videoVisible && surfaceView?.isShown == true}")
            add("open_requested=${target.output.openRequested}")
            add("file_loaded=${target.output.loaded}")
            add("restart_seen=${target.output.restarted}")
            add("vo_configured=${target.output.configured}")
            add("core_idle=${target.output.coreIdle}")
            add("last_stop_fence_ms=$lastStopFenceMs")
            if (target.loadRequestedAt > 0) {
                add("load_to_file_loaded_ms=${if (target.fileLoadedAt > 0) target.fileLoadedAt - target.loadRequestedAt else -1}")
                add("load_to_output_ready_ms=${if (target.readyAt > 0) target.readyAt - target.loadRequestedAt else -1}")
            }
            add("green_frame_probe_count=${target.greenProbes}")
            add("green_frame_streak=${target.greenStreak}")
            add("decode_stall_strikes=${target.stallStrikes}")
            if (target.output.endFileSeen) add("end_file_reason=${target.output.endFileReason}")
            if (target.fallbackReason.isNotEmpty()) add("software_fallback:${target.fallbackReason}")
            if (target.aspectOverride.isNotEmpty()) add("portrait_aspect:${target.aspectOverride}")
            if (target.output.messages().isNotEmpty()) add(target.output.messages())
            addAll(target.output.diagnostics())
            addAll(MpvMediaCodecDiagnostics.describe(target.layout))
            if (target.output.endFileError != 0) {
                add("end_file_error:${target.output.endFileError}")
                add("end_file_error_name=${MpvNativeFailure.errorLabel(target.output.endFileError)}")
            }
            addAll(target.telemetry)
        }
        val localMedia = mediaDiagnostics(target.media.id)
        val media = target.media.diagnostics.copy(
            localHttpStatus = localMedia?.localHttpStatus,
            localHttpStatusAtMs = localMedia?.localHttpStatusAtMs,
        )
        mutableState.value = PlaybackSnapshot(target.sourceIdentity.playback, target.sourceIdentity, target.phase, target.positionMs, target.durationMs,
            bufferedUntilMs = target.bufferedUntilMs, speed = speed, firstFrameReady = target.ready,
            diagnostics = PlaybackDiagnostics(requestedDecode = if (target.mode == MpvDecodeMode.AUTOMATIC) DecodeMode.AUTO else DecodeMode.SOFTWARE, actualDecode = actual,
                decoderName = target.decoderName, outputPath = if (output(target).hardwareOnly) OutputPath.SURFACE_DIRECT else OutputPath.SURFACE_COPY,
                videoOutput = target.output.vo.ifEmpty { null }, firstFrameAtMs = target.readyAt.takeIf { it > 0 }, droppedFrames = target.droppedFrames, media = media, safeEvents = safe), failure = target.failure)
    }

    /** Only allowlisted scalar output properties are ever exposed; raw MPV logs stay native. */
    private fun updateTelemetry(target: Session, force: Boolean = false) {
        val active = target.player ?: return
        val now = SystemClock.uptimeMillis()
        if (!force && !MpvDiagnosticCadence.due(now, target.diagnosticAt, target.diagnosticsRequestedAt, target.diagnosticAt > 0)) return
        try {
            val lines = buildList {
                fun text(label: String, property: String) {
                    active.getPropertyString(property)?.take(80)?.filter { it >= ' ' }?.takeIf { it.isNotEmpty() }?.let { add("$label=$it") }
                }
                fun number(label: String, property: String, scale: Double = 1.0) {
                    active.getPropertyDouble(property)?.takeIf { it.isFinite() }?.let { add("$label=${it * scale}") }
                }
                text("video_decoder", "video-codec")
                text("decode_pixel_format", "video-dec-params/pixelformat")
                text("output_pixel_format", "video-params/pixelformat")
                text("audio_output", "current-ao"); text("audio_codec", "audio-codec"); text("audio_format", "audio-out-params/format")
                number("source_fps", "container-fps")
                number("coded_width", "video-dec-params/w"); number("coded_height", "video-dec-params/h")
                number("decoder_frame_drop_count", "decoder-frame-drop-count"); number("frame_drop_count", "frame-drop-count")
                number("mistimed_frame_count", "mistimed-frame-count"); number("vo_delayed_frame_count", "vo-delayed-frame-count")
                number("avsync", "avsync"); number("demuxer_cache_duration", "demuxer-cache-duration")
                number("audio_rate", "audio-out-params/samplerate"); number("audio_channels", "audio-out-params/channel-count")
                number("audio_delay_ms", "audio-delay", 1000.0); number("actual_volume", "volume")
                active.getPropertyBoolean("mute")?.let { add("actual_mute=$it") }
                active.getPropertyBoolean("pause")?.let { add("actual_pause=$it") }
            }
            target.telemetry = lines
            active.getPropertyInt("decoder-frame-drop-count")?.takeIf { it >= 0 }?.let { target.droppedFrames = it.toLong() }
            active.getPropertyString("hwdec-current")?.let { target.output.hwdec = it.take(80) }
            active.getPropertyString("current-vo")?.let { target.output.vo = it.take(80) }
            active.getMediaCodecLayout()?.takeIf { it.size == 30 }?.let { target.layout = it }
            active.getMediaCodecDecoderName()?.takeIf { Regex("[A-Za-z0-9._-]{1,96}").matches(it) }?.let { target.decoderName = it }
            target.diagnosticAt = now
        } catch (_: RuntimeException) { /* Optional telemetry must never fail playback. */ }
    }

    override fun pause() = onMain {
        if (fence.isActive()) { transition.setPlayIntent(false); return@onMain }
        current?.let { target -> target.wantsPlay = false; cancelStartupProgress(target); greenProbe.cancel(); guarded(target) { applyPlayState(target); if (target.ready) target.phase = PlaybackPhase.PAUSED; publish(target) } }
    }
    override fun resume() = onMain {
        if (fence.isActive()) { transition.setPlayIntent(true); return@onMain }
        current?.let { target -> target.wantsPlay = true; guarded(target) { applyPlayState(target); if (target.ready) { target.phase = PlaybackPhase.PLAYING; armGreenProbe(target) }; publish(target) } }
    }
    override fun seekTo(positionMs: Long) = onMain {
        current?.let { target -> guarded(target) {
            cancelStartupProgress(target)
            target.positionMs = positionMs.coerceAtLeast(0)
            target.pendingSeek = !target.output.loaded
            if (!target.pendingSeek) target.player?.command(arrayOf("seek", (target.positionMs / 1000.0).toString(), "absolute"))
            publish(target)
        } }
    }
    override fun setSpeed(speed: Double) = onMain {
        if (!speed.isFinite() || speed <= 0 || speed > 4) return@onMain
        this.speed = speed; current?.let { target -> guarded(target) { target.player?.setPropertyDouble("speed", speed); publish(target) } }
    }
    override fun setDecodeMode(mode: DecodeMode) = onMain {
        val selected = if (mode == DecodeMode.AUTO) MpvDecodeMode.AUTOMATIC else MpvDecodeMode.SOFTWARE
        if (decodeMode == selected) return@onMain
        decodeMode = selected; decodeMemory.clear(); clearCandidate(true)
        preferences.edit().putString("mpv_decode_mode", selected.id).remove(MpvDecodeMemory.STORAGE_KEY).apply()
    }
    override fun setVolume(volume: Double) = onMain {
        if (!volume.isFinite()) return@onMain
        this.volume = volume.coerceIn(0.0, 1.0)
        current?.let { target -> guarded(target) { target.player?.setPropertyDouble("volume", this.volume * 100) } }
    }
    override fun setMuted(muted: Boolean) = onMain {
        this.muted = muted
        current?.let { target -> guarded(target) { target.player?.setPropertyBoolean("mute", muted || target.pauseAfterFrame) } }
    }
    override fun setForeground(foreground: Boolean) = onMain {
        if (closed || this.foreground == foreground) return@onMain
        this.foreground = foreground
        if (!foreground) { clearCandidate(true); greenProbe.cancel() }
        current?.let { target -> guarded(target) {
            if (foreground) { armTimeout(target); start(target); applyPlayState(target); if (target.ready) armGreenProbe(target) }
            else { target.timeout?.let(main::removeCallbacks); target.timeout = null; cancelStartupProgress(target); target.player?.setPropertyBoolean("pause", true); if (target.ready) target.phase = PlaybackPhase.PAUSED }
            publish(target)
        } }
    }
    override fun setVideoVisible(visible: Boolean) = onMain { videoVisible = visible; applyVisibility() }
    private fun applyVisibility() {
        val view = surfaceView ?: return
        // SurfaceView alpha does not reliably hide the below-window decoder layer.
        view.alpha = 1f
        try { val control = view.surfaceControl; if (control.isValid) SurfaceControl.Transaction().use { it.setAlpha(control, if (videoVisible && !closed) 1f else 0f).apply() } } catch (_: RuntimeException) { /* Surface may be replacing. */ }
    }
    override fun requestDiagnostics() = onMain {
        current?.let { target -> guarded(target) {
            val active = target.player ?: return@guarded
            val observedRevision = target.sourceIdentity.sourceRevision
            target.diagnosticsRequestedAt = SystemClock.uptimeMillis()
            if (active.getPropertyString("hwdec-current") == "mediacodec-copy") active.requestMediaCodecSample()
            updateTelemetry(target, true); publish(target)
            main.postDelayed({ if (isCurrent(target) && target.player === active && target.sourceIdentity.sourceRevision == observedRevision) guarded(target) {
                target.layout = active.getMediaCodecLayout(); target.decoderName = active.getMediaCodecDecoderName(); publish(target)
            } }, 1600)
        } }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override suspend fun captureBackdrop(): Bitmap? = withContext(Dispatchers.Main.immediate) {
        val target = current ?: return@withContext null
        val view = surfaceView ?: return@withContext null
        val active = target.player ?: return@withContext null
        val epoch = surfaceEpoch
        val presentation = target.presentationEpoch
        fun valid(): Boolean = isCurrent(target) && target.player === active && target.ready && target.wantsPlay && foreground && playerAttached && surfaceEpoch == epoch && target.surfaceEpoch == epoch && target.presentationEpoch == presentation && view === surfaceView && view.holder.surface.isValid
        val now = SystemClock.uptimeMillis()
        if (backdropBusy || now - backdropRequestedAt < 950 || !valid()) return@withContext null
        val aspect = if (target.output.height > 0) target.output.width.toDouble() / target.output.height else 0.0
        val crop = MpvPortraitBackdropGeometry.crop(view.holder.surfaceFrame.width(), view.holder.surfaceFrame.height(), aspect) ?: return@withContext null
        val bitmap = try { Bitmap.createBitmap((192 * aspect).roundToInt().coerceAtLeast(1), 192, Bitmap.Config.ARGB_8888) } catch (_: RuntimeException) { return@withContext null } catch (_: OutOfMemoryError) { return@withContext null }
        backdropRequestedAt = now; backdropBusy = true
        suspendCancellableCoroutine<Bitmap?> { continuation ->
            val timeout = Runnable { if (continuation.isActive) continuation.resume(null) }
            main.postDelayed(timeout, 2000)
            try {
                PixelCopy.request(view, Rect(crop[0], crop[1], crop[2], crop[3]), bitmap, { result ->
                    // PixelCopy owns the bitmap until this callback, including after cancellation.
                    backdropBusy = false; main.removeCallbacks(timeout)
                    if (continuation.isActive && result == PixelCopy.SUCCESS && valid()) continuation.resume(bitmap) { _, retained, _ -> retained.recycle() }
                    else { bitmap.recycle(); if (continuation.isActive) continuation.resume(null) }
                }, main)
            } catch (_: RuntimeException) { backdropBusy = false; main.removeCallbacks(timeout); bitmap.recycle(); if (continuation.isActive) continuation.resume(null) }
            catch (_: OutOfMemoryError) { backdropBusy = false; main.removeCallbacks(timeout); bitmap.recycle(); if (continuation.isActive) continuation.resume(null) }
        }
    }

    override fun prepareCandidate(ticket: String, source: PreparedMedia) = onMain {
        if (candidateTicket == ticket && candidateUri == source.uri) return@onMain
        if (!Regex("[A-Za-z0-9_-]{1,80}").matches(ticket) || !validMediaUri(source.uri) || closed || closing || !foreground || fence.isActive()) return@onMain
        val target = current ?: return@onMain
        if (!isCurrent(target) || !target.ready || decodeMode != MpvDecodeMode.AUTOMATIC || !output(target).hardwareOnly || target.output.hwdec != "mediacodec" || !MPVLib.decoderReuseSupported()) return@onMain
        clearCandidate(true)
        guarded(target) {
            target.player?.command(arrayOf("prefetch-file", source.uri))
            candidateTicket = ticket; candidateUri = source.uri
            candidateExpiry = Runnable { if (candidateTicket == ticket) clearCandidate(true) }.also { main.postDelayed(it, 90000) }
        }
    }
    override fun cancelCandidate(ticket: String?) = onMain { if (ticket == null || ticket == candidateTicket) clearCandidate(true) }
    private fun clearCandidate(cancelNative: Boolean) {
        val hadCandidate = candidateTicket != null
        candidateExpiry?.let(main::removeCallbacks); candidateExpiry = null; candidateTicket = null; candidateUri = null
        if (cancelNative && hadCandidate && !fence.isActive()) try { player?.command(arrayOf("prefetch-file", "")) } catch (_: RuntimeException) { /* Native stop still owns cleanup. */ }
    }

    override suspend fun stop() = withContext(Dispatchers.Main.immediate + NonCancellable) {
        if (closed) return@withContext
        val completion = CompletableDeferred<Unit>()
        stopWaiters += completion
        requestStop(null)
        completion.await()
    }
    override suspend fun close(): Unit = withContext(Dispatchers.Main.immediate + NonCancellable) {
        if (closed) return@withContext
        closing = true
        stop()
        retire(player); closed = true; closing = false
        main.removeCallbacks(progress); greenProbe.cancel(); clearCandidate(false)
        surface = null; videoVisible = false; applyVisibility(); surfaceView = null
        mutableState.value = mutableState.value.copy(identity = null, source = null, phase = PlaybackPhase.RELEASED, firstFrameReady = false)
        eventChannel.close()
        Unit
    }
    private fun requestStop(next: Session?) {
        greenProbe.cancel()
        if (fence.isActive()) { if (next == null) transition.clear() else transition.queue(next); return }
        val old = current; current = null
        old?.let { cancelTimers(it); it.terminal = true; it.player = null }
        if (next == null) transition.clear() else transition.queue(next)
        clearCandidate(cancelNative = false)
        if (player == null || quiescent) { finishStop(true); return }
        stoppingPlayer = player; stopSurfaceEpoch = surfaceEpoch
        stopStartedAt = SystemClock.uptimeMillis()
        val request = ++stopSequence
        fence.begin(request, old != null && old.output.openRequested && !old.output.endFileSeen && !old.completedEof)
        stopTimeout = Runnable { if (fence.onTimeout()) finishStop(false) }.also { main.postDelayed(it, 3000) }
        try {
            player?.setPropertyBoolean("mute", true)
            player?.setPropertyBoolean("pause", true)
            player?.setPropertyString("force-window", "no")
            player?.commandAsync(arrayOf("stop"), request)
        } catch (_: RuntimeException) { finishStop(false) }
    }
    private fun finishStop(succeeded: Boolean) {
        stopTimeout?.let(main::removeCallbacks); stopTimeout = null
        val hadFence = fence.isActive(); fence.clear()
        if (hadFence) lastStopFenceMs = (SystemClock.uptimeMillis() - stopStartedAt).coerceAtLeast(0)
        stopStartedAt = 0
        val stopped = stoppingPlayer; stoppingPlayer = null
        val reusable = !hadFence || MpvSurfaceLifecyclePolicy.canReuseStoppedPlayer(succeeded, stopSurfaceEpoch == surfaceEpoch, available())
        stopSurfaceEpoch = -1
        if (!reusable) retire(stopped) else quiescent = true
        val waiters = stopWaiters.toList(); stopWaiters.clear(); waiters.forEach { it.complete(Unit) }
        if (!installPending()) {
            videoVisible = false; applyVisibility()
            mutableState.value = mutableState.value.copy(identity = null, source = null, phase = PlaybackPhase.IDLE, firstFrameReady = false)
        }
    }
    private fun installPending(): Boolean {
        if (fence.isActive() || closing) return false
        val target = transition.takePendingSessionWhenReady(available()) ?: return false
        install(target); return true
    }
    private fun cancelTimers(target: Session) {
        target.timeout?.let(main::removeCallbacks); target.timeout = null
        cancelStartupProgress(target)
    }
    private fun cancelStartupProgress(target: Session) {
        target.startupProgress?.let(main::removeCallbacks); target.startupProgress = null
    }
    private fun dispose(target: Session) {
        cancelTimers(target); if (current === target) greenProbe.cancel()
        target.sourceSwitch.clear(); target.inPlace = false
        val old = target.player; target.player = null; target.output.attached = false
        retire(old)
    }
    private fun retire(stale: MPVLib?) {
        if (stale == null) return
        if (stale === player) { player = null; playerAttached = false; quiescent = true; playerOutput = null }
        try { stale.setPropertyBoolean("mute", true) } catch (_: RuntimeException) { /* Destroy owns cleanup. */ }
        try { stale.destroy() } catch (_: RuntimeException) { /* Native client is already retired. */ }
    }
    companion object {
        /** Keep signed URLs/keys out of libmpv and its diagnostics. */
        internal fun validMediaUri(value: String): Boolean = MpvMediaUriPolicy.valid(value)
    }
}
