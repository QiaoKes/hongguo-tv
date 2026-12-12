package rocks.aston.hongguotv.feature.player

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class PlayerDanmakuVisibilityTest {
    private val identity = PlaybackIdentity(1,2)
    private val source = PlaybackSourceIdentity(identity,3,"media")
    private fun presented() = PlayerUiState(
        context = RequestContext("owner",1),
        preferences = PlaybackPreferences(danmaku = DanmakuPreferences(enabled = true,textScalePercent = 125)),
        playback = PlaybackSnapshot(identity,source,PlaybackPhase.PLAYING,firstFrameReady = true),
        presentationSource = source,
    )

    @Test fun onlyTheActiveAcceptedPresentationCanShowDanmaku() {
        val state = presented()
        assertTrue(state.canShowDanmaku(true))
        assertFalse(state.canShowDanmaku(false))
        assertFalse(state.copy(preparing = true).canShowDanmaku(true))
        assertFalse(state.copy(presentationSource = null).canShowDanmaku(true))
        assertFalse(state.copy(presentationSource = source.copy(sourceRevision = 2)).canShowDanmaku(true))
        val mismatched = source.copy(playback = identity.copy(sessionRevision = 4))
        assertFalse(state.copy(playback = state.playback.copy(source = mismatched),presentationSource = mismatched).canShowDanmaku(true))
        assertFalse(state.copy(playback = state.playback.copy(source = null)).canShowDanmaku(true))
        assertFalse(state.copy(playback = state.playback.copy(firstFrameReady = false)).canShowDanmaku(true))
    }

    @Test fun pauseAndBufferingKeepTheCurrentPositionWhileStoppedOrCoveredPlaybackIsHidden() {
        val state = presented()
        for (phase in listOf(PlaybackPhase.PLAYING,PlaybackPhase.PAUSED,PlaybackPhase.BUFFERING)) {
            assertTrue(state.copy(playback = state.playback.copy(phase = phase)).canShowDanmaku(true))
        }
        for (phase in listOf(PlaybackPhase.IDLE,PlaybackPhase.PREPARING,PlaybackPhase.ENDED,PlaybackPhase.FAILED,PlaybackPhase.RELEASED)) {
            assertFalse(state.copy(playback = state.playback.copy(phase = phase)).canShowDanmaku(true))
        }
        assertFalse(state.copy(panel = PlayerPanel.COMMENTS).canShowDanmaku(true))
        assertFalse(state.copy(failure = AppFailure(FailureKind.DECODER,"failed")).canShowDanmaku(true))
        assertFalse(state.copy(preferences = state.preferences.copy(danmaku = DanmakuPreferences(enabled = false))).canShowDanmaku(true))
    }
}
