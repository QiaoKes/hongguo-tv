package rocks.aston.hongguotv.core.playback

/** A stop is complete only after its reply, old END_FILE, and two quiet event drains. */
class MpvStopFence {
    private var requestId = 0L
    private var active = false
    private var requiresEndFile = false
    private var commandComplete = false
    private var endFileSeen = false
    private var failed = false
    private var quietPolls = 0
    fun begin(id: Long, expectEndFile: Boolean) { requestId = id; active = true; requiresEndFile = expectEndFile; commandComplete = false; endFileSeen = false; failed = false; quietPolls = 0 }
    fun isActive(): Boolean = active
    fun onEvent() { if (active) quietPolls = 0 }
    fun onCommandReply(id: Long, error: Int): Boolean {
        if (!active || failed || id != requestId) return false
        onEvent(); if (error < 0) failed = true else commandComplete = true
        return true
    }
    fun onEndFile() { if (active) { onEvent(); endFileSeen = true } }
    fun failed(): Boolean = failed
    fun onTimeout(): Boolean { if (!active) return false; failed = true; return true }
    fun onEventsDrained(): Boolean {
        if (!active || failed || !commandComplete || requiresEndFile && !endFileSeen) return false
        return ++quietPolls >= 2
    }
    fun clear() { active = false }
}

class MpvTransitionState<T> {
    private var pendingSession: T? = null
    private var playIntent: Boolean? = null
    fun queue(session: T?) { pendingSession = session }
    fun takePendingSession(): T? = pendingSession.also { pendingSession = null }
    fun takePendingSessionWhenReady(ready: Boolean): T? = if (ready) takePendingSession() else null
    fun setPlayIntent(wantsPlay: Boolean) { playIntent = wantsPlay }
    fun takePlayIntent(): Boolean? = playIntent.also { playIntent = null }
    fun clear() { pendingSession = null; playIntent = null }
}

/** Playlist IDs disambiguate late callbacks across multiple in-place replacements. */
class MpvSourceSwitchState {
    private var active = false
    private var replacementBoundary = false
    private var newFileStarted = false
    private var newFileLoaded = false
    private var previousFileEnded = false
    private var previousEntryId = -1L
    private var currentEntryId = -1L
    private val retiredEntryIds = mutableSetOf<Long>()
    fun inheritRetiredEntries(previous: MpvSourceSwitchState?) { previous?.let { retiredEntryIds.addAll(it.retiredEntryIds) } }
    fun begin(previousEntryId: Long) {
        if (previousEntryId >= 0) retiredEntryIds.add(previousEntryId)
        active = true; replacementBoundary = true; newFileStarted = false; newFileLoaded = false
        previousFileEnded = previousEntryId < 0; this.previousEntryId = previousEntryId; currentEntryId = -1
    }
    fun onStartFile(playlistEntryId: Long): Boolean {
        if (playlistEntryId < 0) return !replacementBoundary
        if (playlistEntryId in retiredEntryIds) return false
        if (!active) { if (replacementBoundary) return currentEntryId >= 0 && playlistEntryId == currentEntryId; currentEntryId = playlistEntryId; return true }
        if (!previousFileEnded || playlistEntryId == previousEntryId) return false
        currentEntryId = playlistEntryId; newFileStarted = true; return true
    }
    fun onFileLoaded(): Boolean {
        if (!active) return true
        if (!previousFileEnded || !newFileStarted) return false
        newFileLoaded = true; return true
    }
    fun onPlaybackRestart(): Boolean {
        if (!active) return true
        if (!previousFileEnded || !newFileStarted || !newFileLoaded) return false
        active = false; return true
    }
    fun isPreviousEntry(playlistEntryId: Long): Boolean = active && previousEntryId >= 0 && playlistEntryId == previousEntryId
    fun notePreviousEndFile(playlistEntryId: Long): Boolean { if (!isPreviousEntry(playlistEntryId)) return false; previousFileEnded = true; return true }
    fun acceptsEndFile(playlistEntryId: Long): Boolean {
        if (playlistEntryId < 0) return !replacementBoundary
        if (playlistEntryId in retiredEntryIds) return false
        if (active) return newFileStarted && currentEntryId >= 0 && playlistEntryId == currentEntryId
        return !replacementBoundary || currentEntryId >= 0 && playlistEntryId == currentEntryId
    }
    fun isActive(): Boolean = active
    fun clear() { active = false; replacementBoundary = false; newFileStarted = false; newFileLoaded = false; previousFileEnded = false; previousEntryId = -1; currentEntryId = -1; retiredEntryIds.clear() }
}

/** Readiness describes configured presentation, never an optical first-frame callback. */
class MpvOutputState {
    @JvmField var openRequested = false
    @JvmField var loaded = false
    @JvmField var attached = false
    @JvmField var restarted = false
    @JvmField var configured = false
    @JvmField var coreIdle = true
    @JvmField var endFileSeen = false
    @JvmField var endFileReason = -1
    @JvmField var endFileError = 0
    @JvmField var width = 0
    @JvmField var height = 0
    @JvmField var surfaceWidth = 0
    @JvmField var surfaceHeight = 0
    @JvmField var vo = ""
    @JvmField var hwdec = ""
    @JvmField var videoOutput = MpvVideoOutput.GPU
    private val severity = IntArray(4)
    private val diagnosticCodes = linkedSetOf<Int>()
    fun ready(surfaceValid: Boolean): Boolean = loaded && attached && surfaceValid && restarted && configured && videoOutput.accepts(vo, hwdec) && minOf(width, height, surfaceWidth, surfaceHeight) > 0
    fun message(component: Int, level: Int) { if (component !in 1..4 || level !in 10..30) return; val index = component - 1; if (severity[index] == 0 || level < severity[index]) severity[index] = level }
    fun messages(): String = arrayOf("视频输出", "音频输出", "视频解码", "音频解码").mapIndexedNotNull { index, label -> severity[index].takeIf { it > 0 }?.let { label + if (it <= 20) "错误" else "警告" } }.joinToString(" · ")
    fun videoDecodeError(): Boolean = severity[2] in 1..20
    fun diagnostic(code: Int) { if (code in 1..13) diagnosticCodes.add(code) }
    fun diagnostics(): List<String> = diagnosticCodes.map { "native_failure=${MpvNativeFailure.logLabel(it)}" }
}

/** Stable client.h errors and locally classified log enums; never raw log text. */
object MpvNativeFailure {
    @JvmStatic fun isEndFileFailure(reason: Int, error: Int): Boolean = reason == 4 || error < 0
    @JvmStatic fun retainedError(previous: Int, reported: Int): Int = if (reported != 0) reported else previous
    @JvmStatic fun errorLabel(code: Int): String = when (code) {
        -13 -> "loading_failed"; -14 -> "audio_output_init_failed"; -15 -> "video_output_init_failed"
        -16 -> "nothing_to_play"; -17 -> "unknown_format"; -18 -> "unsupported"
        -2 -> "out_of_memory"; -3 -> "uninitialized"; -4 -> "invalid_parameter"
        -12 -> "command_failed"; -19 -> "not_implemented"; -20 -> "generic"
        0 -> "none"; else -> "other"
    }
    @JvmStatic fun logLabel(code: Int): String = when (code) {
        1 -> "egl_initialize_failed"; 2 -> "egl_config_failed"; 3 -> "egl_context_failed"
        4 -> "egl_surface_failed"; 5 -> "egl_make_current_failed"; 6 -> "gpu_renderer_failed"
        7 -> "android_surface_failed"; 8 -> "decoder_init_failed"; 9 -> "media_open_failed"
        10 -> "media_format_failed"; 11 -> "http_failed"; 12 -> "network_failed"
        13 -> "audio_init_failed"; else -> "unknown"
    }
}
