package rocks.aston.hongguotv.feature.detail

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class DetailIntentTest {
    @Test fun episodeSelectionUsesVidBeforeAsynchronousHistory() {
        val detail = SeriesDetail(Drama("series", "S"), (1..250).map { Episode(it, "vid$it") })
        assertEquals(240, highlightedEpisode(detail, "vid240", 20))
        assertEquals(225, highlightedEpisode(detail, null, 225))
        assertEquals(250, highlightedEpisode(detail, null, 400))
    }
    @Test fun albumPlaybackKeepsEpisodeIdentityAndMapsUploadContentType() {
        val drama = Drama("album", "Album", contentType = "1003")
        val episode = Episode(206, "9223372036854775807", playbackSeriesId = "9007199254740993")
        val intent = episodeIntent(SeriesDetail(drama, listOf(episode)), episode)
        assertEquals("9007199254740993", intent.seriesId)
        assertEquals("1001", intent.contentType)
        assertEquals("9223372036854775807", intent.videoId)
        assertEquals(206, intent.episodeIndex)
        assertEquals(0L, intent.startPositionMs)
        assertEquals(PlayIntentKind.EPISODE, intent.kind)
        assertEquals("album", intent.drama!!.seriesId)
    }
    @Test fun explicitEpisodeContentTypeWins() {
        val episode = Episode(1, "v", contentType = "custom")
        assertEquals("custom", episodeIntent(SeriesDetail(Drama("s", "S"), listOf(episode)), episode).contentType)
    }
}
