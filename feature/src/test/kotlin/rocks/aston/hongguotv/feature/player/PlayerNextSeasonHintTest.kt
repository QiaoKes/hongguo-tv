package rocks.aston.hongguotv.feature.player

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class PlayerNextSeasonHintTest {
    private val context = RequestContext("",0)
    private val identity = PlaybackIdentity(0,1)
    private val source = PlaybackSourceIdentity(identity,1,"last-episode")
    private val current = SeriesSeason(Drama("current","第一季",episodeCount = 2,videoId = "last-episode",seasonIndex = 1),true)
    private val next = SeriesSeason(Drama("next","第二季",cover = "next.png",episodeCount = 3,videoId = "next-first",seasonIndex = 2),true)

    private fun state() = PlayerUiState(context,drama = current.drama,episodes = listOf(Episode(1,"first"),Episode(2,"last-episode")),episode = Episode(2,"last-episode"),seasons = listOf(current,next),
        playback = PlaybackSnapshot(identity,source,PlaybackPhase.PLAYING,positionMs = 97_000,durationMs = 100_000,firstFrameReady = true),
        fullscreen = true,presentationSource = source,presentationWidth = 1920,presentationHeight = 1080)

    @Test fun showsOnlyInsideTheFinalThreeSecondsOfTheLastEpisode() {
        val s = state()
        assertEquals(PlayerNextSeasonHintModel(next,2,2),playerNextSeasonHint(s,true,true))
        assertNull(playerNextSeasonHint(s.copy(playback = s.playback.copy(positionMs = 96_999)),true,true))
        assertNotNull(playerNextSeasonHint(s.copy(playback = s.playback.copy(positionMs = 99_999)),true,true))
        assertNull(playerNextSeasonHint(s.copy(playback = s.playback.copy(positionMs = 100_000)),true,true))
        assertNull(playerNextSeasonHint(s.copy(episode = Episode(1,"first")),true,true))
    }

    @Test fun hiddenPausedOrCoveredPlaybackCannotShowTheHint() {
        val s = state()
        assertNull(playerNextSeasonHint(s,false,true))
        assertNull(playerNextSeasonHint(s,true,false))
        assertNull(playerNextSeasonHint(s.copy(fullscreen = false),true,true))
        assertNull(playerNextSeasonHint(s.copy(preparing = true),true,true))
        listOf(PlaybackPhase.PAUSED,PlaybackPhase.BUFFERING,PlaybackPhase.ENDED).forEach { phase ->
            assertNull(playerNextSeasonHint(s.copy(playback = s.playback.copy(phase = phase)),true,true))
        }
        PlayerPanel.entries.filter { it != PlayerPanel.NONE }.forEach { panel -> assertNull(playerNextSeasonHint(s.copy(panel = panel),true,true)) }
        assertNull(playerNextSeasonHint(s.copy(endPrompt = PlayerEndPrompt(source,PlayerEndPromptKind.FOLLOW,current.drama)),true,true))
    }

    @Test fun aRetiredPresentationOrAmbiguousSuccessorCannotLeakIntoTheHint() {
        val s = state()
        assertNull(playerNextSeasonHint(s.copy(context = RequestContext("",1)),true,true))
        assertNull(playerNextSeasonHint(s.copy(presentationSource = source.copy(sourceRevision = 2)),true,true))
        assertNull(playerNextSeasonHint(s.copy(playback = s.playback.copy(firstFrameReady = false)),true,true))
        assertNull(playerNextSeasonHint(s.copy(seasons = listOf(current,next,next.copy(drama = next.drama.copy(seriesId = "duplicate")))),true,true))
        assertNull(playerNextSeasonHint(s.copy(seasons = listOf(current,next.copy(drama = next.drama.copy(seriesId = "")))),true,true))
        assertNull(playerNextSeasonHint(s.copy(seasons = listOf(current,next.copy(drama = next.drama.copy(upcoming = true)))),true,true))
        assertNull(playerNextSeasonHint(s.copy(seasons = listOf(current)),true,true))
    }

    @Test fun endPromptMetadataDoesNotReplaceTheCachedSeasonSelector() {
        val s = state()
        val unrelated = next.copy(drama = next.drama.copy(seriesId = "unrelated"))
        assertEquals(next,playerNextSeasonHint(s.copy(nextSeasonHint = unrelated),true,true)?.next)
        assertNull(playerNextSeasonHint(s.copy(seasons = listOf(current),nextSeasonHint = next),true,true))
    }

    @Test fun partialCatalogKeepsTheRealSeasonWithoutInventingATotal() {
        val s = state()
        val third = current.copy(drama = current.drama.copy(seasonIndex = 3))
        val fourth = next.copy(drama = next.drama.copy(seasonIndex = 4))
        val result = playerNextSeasonHint(s.copy(drama = third.drama,seasons = listOf(third,fourth)),true,true)
        assertEquals(4,result?.season)
        assertNull(result?.total)
    }
}
