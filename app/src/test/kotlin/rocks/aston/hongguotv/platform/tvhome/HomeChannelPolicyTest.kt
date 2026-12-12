package rocks.aston.hongguotv.platform.tvhome

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.Drama

class HomeChannelPolicyTest {
    private fun drama(id: String, cover: String = "https://images.example/$id.jpg") = Drama(id, "Show $id", cover)
    @Test fun idsPreserveServerPrecisionAndExistingBounds() {
        assertTrue(HomeChannelPolicy.validSeriesId("7690163276214176792"))
        listOf(null, "", "0", "12/3", "123456789012345678901234567890123").forEach { assertFalse(HomeChannelPolicy.validSeriesId(it)) }
        assertEquals(20, HomeChannelPolicy.MAX_PROGRAMS)
    }
    @Test fun firstTwentyCardsKeepStableOrderAndRespectPersistentSuppression() {
        val source = (1..25).map { drama(it.toString()) }
        val selected = HomeChannelPolicy.programs(source, setOf("2", "4"))
        assertEquals(18, selected.size)
        assertEquals("1", selected.first().seriesId)
        assertEquals("20", selected.last().seriesId)
        assertFalse(selected.any { it.seriesId in setOf("2", "4", "21") })
    }
    @Test fun duplicatesAndUnsafeArtworkDoNotCreateProviderRows() {
        val source = listOf(drama("1"), drama("1"), drama("2", "http://images.example/2.jpg"), drama("3").copy(coverFallback = "https://fallback.example/3.jpg"))
        val selected = HomeChannelPolicy.programs(source)
        assertEquals(listOf("1", "3"), selected.map { it.seriesId })
        assertEquals("https://fallback.example/3.jpg", selected.last().poster)
        assertEquals("", HomeChannelPolicy.safeImageUrl("https://secret@images.example/3.jpg"))
    }
    @Test fun fallbackArtworkAndTextRetainBoundedChannelContract() {
        val selected = HomeChannelPolicy.programs(listOf(drama("1").copy(title = "a".repeat(121), intro = " a\nb\r ", coverFallback = "http://bad.example/1.jpg")))
        assertEquals(120, selected.single().title.length)
        assertEquals("a b", selected.single().description)
        assertEquals("https://images.example/1.jpg", selected.single().poster)
    }
}
