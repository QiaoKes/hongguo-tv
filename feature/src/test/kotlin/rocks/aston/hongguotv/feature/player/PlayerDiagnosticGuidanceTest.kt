package rocks.aston.hongguotv.feature.player

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

/** Android/MPV-applicable vectors from the original TV diagnostic-guidance oracle. */
class PlayerDiagnosticGuidanceTest {
    private val context = RequestContext("", 7)
    private val identity = PlaybackIdentity(7, 11)
    private val source = PlaybackSourceIdentity(identity, 5, "current-media")
    private val ready = PlayerUiState(context, presentationSource = source,
        playback = PlaybackSnapshot(identity, source, PlaybackPhase.PLAYING, firstFrameReady = true))
    private val confirmedEmpty = AppFailure(FailureKind.INVALID_DATA, "private https://secret.test/?token=secret",
        "VIDEO_MODEL_EMPTY", "multi_video_model", 200, responseBytes = 0)
    private fun failed(failure: AppFailure) = playerDiagnosticGuidance(PlayerUiState(context, failure = failure))

    @Test fun typedNetworkFactsWinOverHttpAndNeverReadPrivateMessages() {
        val reasons = mapOf(NetworkReason.DNS to "dns", NetworkReason.TLS to "tls", NetworkReason.TIMEOUT to "timeout",
            NetworkReason.REFUSED to "connection", NetworkReason.RESET to "connection", NetworkReason.UNREACHABLE to "connection",
            NetworkReason.CONNECTION to "connection", NetworkReason.INTERRUPTED to "interrupted")
        reasons.forEach { (reason, category) ->
            val report = failed(confirmedEmpty.copy(httpStatus = 503, networkReason = reason))
            assertEquals(category, report.category)
            assertFalse(report.toString().contains("secret"))
            assertEquals(2, report.suggestionKeys.size)
        }
        val unknown = failed(AppFailure(FailureKind.NETWORK, "DNS timed out", "DEVICE_REGISTER_FAILED", "device_register"))
        assertEquals("registration", unknown.category)
    }

    @Test fun upstreamEmptyRequiresExactCurrentSourceStageStatusAndBodySize() {
        for (code in listOf("VIDEO_MODEL_EMPTY", "VIDEO_TAB_EMPTY")) {
            for (stage in listOf("video_tab", "video_model", "multi_video_model", "multi_video_model_transport", "fallback_api")) {
                val report = failed(confirmedEmpty.copy(code = code, stage = stage))
                assertEquals("upstreamEmpty", report.category)
                assertTrue(report.evidence.any { it.parameters["bytes"] == "0" })
                assertFalse(report.toString().contains("secret"))
            }
        }
        val negative = listOf(confirmedEmpty.copy(httpStatus = null), confirmedEmpty.copy(responseBytes = null),
            confirmedEmpty.copy(responseBytes = 1), confirmedEmpty.copy(stage = "source_select"),
            confirmedEmpty.copy(stage = "range_init"), confirmedEmpty.copy(stage = null), confirmedEmpty.copy(httpStatus = 204))
        negative.forEach { assertEquals("empty", failed(it).category) }
    }

    @Test fun currentHttpFailuresPrecedeStorageDecryptAndEmptyAdvice() {
        for ((status, category) in mapOf(429 to "rateLimited", 403 to "rejected", 503 to "server"))
            assertEquals(category, failed(confirmedEmpty.copy(httpStatus = status, stage = "cache_write")).category)
        assertEquals("storage", failed(AppFailure(FailureKind.STORAGE, "fixed", "MEDIA_CACHE_WRITE_FAILED", "cache_write")).category)
        assertEquals("decrypt", failed(AppFailure(FailureKind.DECRYPTION, "fixed", "MEDIA_DECRYPT_FAILED", "media_decrypt")).category)
        assertEquals("noQuality", failed(confirmedEmpty.copy(code = "VIDEO_MODEL_NO_QUALITY", stage = "source_select")).category)
    }

    @Test fun switchingAndRecoveredPlaybackDoNotReclassifyHeldErrors() {
        val staleDecoder = AppFailure(FailureKind.DECODER, "old", "media", "mpv")
        val held = ready.copy(preparing = true, presentationSource = null,
            playback = ready.playback.copy(failure = staleDecoder, phase = PlaybackPhase.FAILED))
        assertEquals("preparing", playerDiagnosticGuidance(held).category)
        assertEquals("ready", playerDiagnosticGuidance(ready.copy(playback = ready.playback.copy(failure = confirmedEmpty))).category)
        assertEquals("upstreamEmpty", playerDiagnosticGuidance(held.copy(failure = confirmedEmpty)).category)
        val replaced = ready.copy(presentationSource = source.copy(sourceRevision = 6))
        assertEquals("preparing", playerDiagnosticGuidance(replaced).category)
        assertEquals("preparing", playerDiagnosticGuidance(ready.copy(context = RequestContext("", 8))).category)
    }

    @Test fun softwareAdviceRequiresCurrentHardwareAndIsForbiddenForProtectedDirectOutput() {
        val failure = AppFailure(FailureKind.DECODER, "fixed", "media", "mpv")
        val decoder = ready.copy(failure = failure, playback = ready.playback.copy(phase = PlaybackPhase.FAILED,
            failure = failure, diagnostics = PlaybackDiagnostics(actualDecode = HardwareDecode.HARDWARE_COPY)))
        assertTrue(playerDiagnosticGuidance(decoder).suggestionKeys.contains("diagnostic.guide.softwareAction"))
        val noSoftware = listOf(decoder.playback.diagnostics.copy(outputPath = OutputPath.SURFACE_DIRECT),
            decoder.playback.diagnostics.copy(safeEvents = listOf("hardware_only=true")),
            decoder.playback.diagnostics.copy(requestedDecode = DecodeMode.SOFTWARE),
            decoder.playback.diagnostics.copy(actualDecode = HardwareDecode.UNKNOWN),
            decoder.playback.diagnostics.copy(actualDecode = HardwareDecode.SOFTWARE))
        noSoftware.forEach { assertFalse(playerDiagnosticGuidance(decoder.copy(playback = decoder.playback.copy(diagnostics = it)))
            .suggestionKeys.contains("diagnostic.guide.softwareAction")) }
    }

    @Test fun currentLoopbackFailureIsLocalButOldStatusCannotTaintHealthyPlayback() {
        val failure = AppFailure(FailureKind.DECODER, "fixed", "media", "mpv")
        val diagnostics = PlaybackDiagnostics(media = MediaDiagnostics(localHttpStatus = 502, localHttpStatusAtMs = 100))
        val broken = ready.copy(failure = failure, playback = ready.playback.copy(failure = failure,
            phase = PlaybackPhase.FAILED, diagnostics = diagnostics))
        assertEquals("localMedia", playerDiagnosticGuidance(broken).category)
        assertEquals("ready", playerDiagnosticGuidance(ready.copy(playback = ready.playback.copy(diagnostics = diagnostics))).category)
        assertEquals("decode", playerDiagnosticGuidance(broken.copy(playback = broken.playback.copy(failure = null))).category)
        assertEquals("preparing", playerDiagnosticGuidance(broken.copy(preparing = true, failure = null)).category)
    }

    @Test fun bufferingReportsBufferedSecondsWithoutInventingAnOutage() {
        val report = playerDiagnosticGuidance(ready.copy(playback = ready.playback.copy(phase = PlaybackPhase.BUFFERING,
            positionMs = 5000, bufferedUntilMs = 8500)))
        assertEquals("buffering", report.category)
        assertEquals("pending", report.state)
        assertEquals("3", report.evidence.single().parameters["seconds"])
        assertEquals("ready", playerDiagnosticGuidance(ready).category)
        assertEquals("idle", playerDiagnosticGuidance(PlayerUiState(context)).category)
    }
}
