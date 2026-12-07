package rocks.aston.hongguotv

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class WatchingReturnTest {
    private val drama = Drama("7351234567890123456", "Drama", episodeCount = 12)

    @Test fun unfinishedDepartureKeepsItsExactVideoAndPosition() {
        val departure = LibraryEntry(drama, 4, "video-four", 42000, 90000)
        assertEquals(departure, departure.forResume())
    }

    @Test fun completedDepartureAdvancesWithoutReusingPreviousVideoOrPosition() {
        val target = LibraryEntry(drama, 4, "video-four", 90000, 90000, completed = true).forResume()
        assertEquals(5, target.episode)
        assertEquals("", target.videoId)
        assertEquals(0L, target.positionMs)
    }

    @Test fun completedFinalEpisodeRestartsTheSeries() {
        assertEquals(1, LibraryEntry(drama, 12, completed = true).forResume().episode)
    }
}
