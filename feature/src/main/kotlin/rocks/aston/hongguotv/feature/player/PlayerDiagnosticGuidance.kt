package rocks.aston.hongguotv.feature.player

import rocks.aston.hongguotv.core.model.*

data class PlayerDiagnosticEvidence(
    val key: String,
    val parameters: Map<String, String> = emptyMap(),
    val localizedParameters: Map<String, String> = emptyMap(),
    val prefix: String = "",
)

data class PlayerDiagnosticGuidance(
    val category: String,
    val state: String,
    val titleKey: String,
    val suggestionKeys: List<String>,
    val evidence: List<PlayerDiagnosticEvidence>,
)

private val sourceStages = setOf("video_tab", "video_model", "multi_video_model", "multi_video_model_transport", "fallback_api", "source_select")
private const val guidePrefix = "diagnostic.guide."

/** Read-only interpretation of the VM's fenced current request, never of raw error text. */
fun playerDiagnosticGuidance(s: PlayerUiState): PlayerDiagnosticGuidance {
    val playback = s.playback
    val source = playback.source
    val currentSource = source != null && source == s.presentationSource &&
        playback.identity == source.playback && source.playback.accountRevision == s.context.accountRevision
    // Preparation deliberately retains the previous frame. Its snapshot failure is not the new request's failure.
    val failure = s.failure ?: playback.failure.takeIf { !s.preparing && currentSource && playback.phase == PlaybackPhase.FAILED }
    fun evidence(key: String) = PlayerDiagnosticEvidence(guidePrefix + key)
    fun advice(category: String, state: String, actions: List<String>, facts: List<PlayerDiagnosticEvidence>): PlayerDiagnosticGuidance {
        val networkEvidence = if (category in setOf("dns", "tls", "timeout", "connection"))
            listOf(PlayerDiagnosticEvidence(guidePrefix + "networkEvidence", localizedParameters = mapOf("reason" to guidePrefix + category))) else emptyList()
        return PlayerDiagnosticGuidance(category, state, guidePrefix + category, actions.map { guidePrefix + it }, facts + networkEvidence)
    }
    val failureFacts = failure?.let {
        val stage = when (it.stage) {
            "device_register" -> "stageRegistration"
            in sourceStages -> "stageSource"
            "cache_write" -> "stageStorage"
            "media_decrypt" -> "stageDecrypt"
            "media_download", "range_init", "range_read" -> "stageMedia"
            else -> "stagePreparation"
        }
        val http = it.httpStatus?.takeIf { code -> code in 100..599 }
        listOf(PlayerDiagnosticEvidence(guidePrefix + "failureStage", localizedParameters = mapOf("stage" to guidePrefix + stage)),
            if (http == null) evidence("noHTTP")
            else it.responseBytes?.takeIf { bytes -> bytes >= 0 }?.let { bytes ->
                PlayerDiagnosticEvidence(guidePrefix + "responseBytes", mapOf("bytes" to bytes.toString()), prefix = "HTTP $http · ")
            } ?: PlayerDiagnosticEvidence("", prefix = "HTTP $http"))
    }.orEmpty()
    if (failure != null) {
        val network = failure.networkReason ?: when (failure.kind) {
            FailureKind.TLS -> NetworkReason.TLS
            FailureKind.TIMEOUT -> NetworkReason.TIMEOUT
            else -> null
        }
        when (network) {
            NetworkReason.INTERRUPTED -> return advice("interrupted", "unknown", listOf("retryAction", "reportAction"), failureFacts)
            NetworkReason.DNS -> return advice("dns", "attention", listOf("dnsAction", "hotspotAction"), failureFacts)
            NetworkReason.TLS -> return advice("tls", "attention", listOf("clockAction", "filterAction"), failureFacts)
            NetworkReason.TIMEOUT -> return advice("timeout", "attention", listOf("hotspotAction", "filterAction"), failureFacts)
            NetworkReason.REFUSED, NetworkReason.RESET, NetworkReason.UNREACHABLE, NetworkReason.CONNECTION ->
                return advice("connection", "attention", listOf("hotspotAction", "filterAction"), failureFacts)
            null -> Unit
        }
        when {
            failure.httpStatus == 429 || failure.kind == FailureKind.RATE_LIMITED -> return advice("rateLimited", "attention", listOf("waitAction", "reportAction"), failureFacts)
            failure.httpStatus == 403 -> return advice("rejected", "attention", listOf("waitAction", "hotspotAction"), failureFacts)
            (failure.httpStatus ?: 0) in 500..599 -> return advice("server", "attention", listOf("waitAction", "reportAction"), failureFacts)
            failure.stage == "cache_write" || failure.kind == FailureKind.STORAGE || failure.kind == FailureKind.CACHE ->
                return advice("storage", "attention", listOf("storageAction", "reportAction"), failureFacts)
            failure.stage == "media_decrypt" || failure.kind == FailureKind.DECRYPTION ->
                return advice("decrypt", "attention", listOf("retryAction", "reportAction"), failureFacts)
        }
        val code = failure.code?.takeIf { Regex("[A-Za-z][A-Za-z0-9_]{0,63}").matches(it) }.orEmpty()
        if (code in setOf("VIDEO_MODEL_EMPTY", "VIDEO_TAB_EMPTY")) {
            val confirmedEmpty = failure.stage in sourceStages && failure.stage != "source_select" &&
                failure.httpStatus == 200 && failure.responseBytes == 0L
            return if (confirmedEmpty) advice("upstreamEmpty", "attention", listOf("upstreamEmptyAction", "reportAction"), failureFacts + evidence("upstreamEmptyEvidence"))
            else advice("empty", "attention", listOf("retryAction", "reportAction"), failureFacts)
        }
        if (failure.stage == "source_select" || code.contains("NO_QUALITY") || code.contains("NO_COMPATIBLE"))
            return advice("noQuality", "attention", listOf("qualityAction", "reportAction"), failureFacts)
        if (failure.stage == "device_register") return advice("registration", "attention", listOf("hotspotAction", "reportAction"), failureFacts)
        if (failure.stage in sourceStages) return advice("source", "attention", listOf("retryAction", "reportAction"), failureFacts)
        val localStatus = playback.diagnostics.media?.localHttpStatus
        if (source != null && source.playback.accountRevision == s.context.accountRevision &&
            !s.preparing && playback.phase == PlaybackPhase.FAILED && playback.failure == failure &&
            (localStatus ?: 0) in 400..599 && failure.stage == "mpv")
            return advice("localMedia", "attention", listOf("retryAction", "reportAction"), listOf(PlayerDiagnosticEvidence(guidePrefix + "localEvidence", mapOf("status" to localStatus.toString()))))
        if (failure.kind == FailureKind.DECODER) {
            val d = playback.diagnostics
            val hardwareOnly = d.outputPath == OutputPath.SURFACE_DIRECT || "hardware_only=true" in d.safeEvents
            val softwareAvailable = !hardwareOnly && d.requestedDecode != DecodeMode.SOFTWARE && d.actualDecode in setOf(HardwareDecode.HARDWARE, HardwareDecode.HARDWARE_COPY)
            return advice("decode", "attention", listOf(if (softwareAvailable) "softwareAction" else "qualityAction", "reportAction"), listOf(evidence("decodeEvidence")))
        }
        if (failure.kind == FailureKind.NETWORK && currentSource)
            return advice("mediaNetwork", "attention", listOf("hotspotAction", "qualityAction"), listOf(evidence("mediaEvidence")))
        if (failure.stage != "mpv" && code.isNotEmpty())
            return advice("preparation", "attention", listOf("retryAction", "reportAction"), failureFacts)
        return advice("unknownFailure", "unknown", listOf("retryAction", "reportAction"), listOf(evidence("unknownEvidence")))
    }
    if (s.preparing) return advice("preparing", "pending", listOf("waitPreparingAction"), listOf(evidence("preparingEvidence")))
    if (currentSource && playback.phase == PlaybackPhase.BUFFERING) {
        val seconds = (playback.bufferedUntilMs - playback.positionMs).coerceAtLeast(0) / 1000
        return advice("buffering", "pending", listOf("bufferAction", "qualityAction"), listOf(PlayerDiagnosticEvidence(guidePrefix + "bufferEvidence", mapOf("seconds" to seconds.toString()))))
    }
    if (currentSource && playback.firstFrameReady && playback.phase in setOf(PlaybackPhase.PLAYING, PlaybackPhase.PAUSED, PlaybackPhase.ENDED))
        return advice("ready", "ok", listOf("healthyAction"), listOf(evidence("healthyEvidence")))
    val hasSource = playback.source != null && playback.phase !in setOf(PlaybackPhase.IDLE, PlaybackPhase.RELEASED)
    return advice(if (hasSource) "preparing" else "idle", "pending", listOf(if (hasSource) "waitPreparingAction" else "startAction"), listOf(evidence(if (hasSource) "preparingEvidence" else "idleEvidence")))
}
