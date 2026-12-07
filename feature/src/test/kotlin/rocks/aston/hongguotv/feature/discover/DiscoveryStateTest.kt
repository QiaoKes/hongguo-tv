package rocks.aston.hongguotv.feature.discover

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class DiscoveryStateTest {
    @Test fun appendPreservesIdentityOrderAndUpdatesMetadata() {
        val old = CatalogUiState(items = listOf(Drama("9007199254740993", "old"), Drama("b", "B")))
        val next = old.loaded(Page(listOf(Drama("9007199254740993", "updated"), Drama("c", "C"))), true)
        assertEquals(listOf("9007199254740993", "b", "c"), next.items.map { it.seriesId })
        assertEquals("updated", next.items.first().title)
    }
    @Test fun emptyPageRetainsContinuationAndExistingCards() {
        val cursor = PageCursor.SearchWeb("query", 3)
        val next = CatalogUiState(items = listOf(Drama("a", "A"))).loaded(Page(emptyList(), cursor), true)
        assertEquals(listOf("a"), next.items.map { it.seriesId })
        assertEquals(cursor, next.cursor)
        assertTrue(next.hasMore)
    }
    @Test fun threeAdvancingEmptyPagesStopAutomaticContinuation() {
        var state = CatalogUiState()
        repeat(3) { index ->
            state = state.loaded(Page(emptyList(), PageCursor.SearchWeb("query", index + 1)), index > 0)
            assertEquals(index + 1, state.emptyPages)
            assertEquals(index < 2, state.hasMore)
        }
    }
    @Test fun duplicateOrInvalidOnlyPagesDoNotResetTheEmptyPageLimit() {
        val drama = Drama("a", "A")
        var state = CatalogUiState(items = listOf(drama))
        repeat(3) { index ->
            state = state.loaded(Page(listOf(drama.copy(title = "updated $index"), Drama("", "invalid")), PageCursor.SearchWeb("query", index + 1)), true)
        }
        assertFalse(state.hasMore)
        assertEquals(3, state.emptyPages)
        assertEquals(listOf("a"), state.items.map { it.seriesId })
        assertEquals("updated 2", state.items.single().title)
    }
    @Test fun newIdentityAndFreshQueryResetConsecutiveEmptyPages() {
        val first = Drama("a", "A")
        val cursor = PageCursor.SearchWeb("query", 1)
        val stalled = CatalogUiState(items = listOf(first), emptyPages = 2)
        val advanced = stalled.loaded(Page(listOf(Drama("b", "B")), cursor), true)
        assertTrue(advanced.hasMore)
        assertEquals(0, advanced.emptyPages)
        val fresh = stalled.loaded(Page(emptyList(), cursor), false)
        assertEquals(1, fresh.emptyPages)
        assertTrue(fresh.hasMore)
        assertTrue(fresh.items.isEmpty())
    }
    @Test fun genreChangeClearsOnlyDependentSelectorsAndKeepsExplicitAll() {
        val previous = CategoryQuery(filters = mapOf("genre" to "short_play", "sort" to "hot_score", "category_dim_theme" to "cate_theme", "category_dim_role" to "cate_role", "category_dim_epoch" to "cate_epoch", "gender" to "1"))
        val next = selectCategory(previous, FilterRow("genre", "体裁", emptyList()), FilterOption("", "全部"))
        assertTrue(next.filters.containsKey("genre"))
        assertEquals("", next.filters["genre"])
        assertEquals("hot_score", next.filters["sort"])
        assertEquals("1", next.filters["gender"])
        assertFalse(next.filters.containsKey("category_dim_theme"))
        assertFalse(next.filters.containsKey("category_dim_role"))
        assertFalse(next.filters.containsKey("category_dim_epoch"))
    }
    @Test fun genrePathTracksComicAndAiWithoutChangingOtherFilterValues() {
        val row = FilterRow("genre", "", emptyList())
        assertEquals("/category/comic-drama", selectCategory(CategoryQuery(), row, FilterOption("comic_series", "")).path)
        assertEquals("/category/ai-drama", selectCategory(CategoryQuery(), row, FilterOption("ai_series", "")).path)
    }
    @Test fun radarSortsSelectedMetricAndPreservesUnknownType() {
        fun item(id: String, kind: ContentKind, heat: Long, favorites: Long, rate: Double) = RadarGrowthItem(id, id, kind, 10, 20, 30, heat, favorites, 0, rate, 1)
        val snapshot = RadarSnapshot(growth = RadarGrowth("20261206", "20261205", 1, listOf(item("real", ContentKind.REAL, 8, 1, .4), item("unknown", ContentKind.UNKNOWN, 1, 9, .8))))
        assertEquals(listOf("unknown", "real"), radarGrowth(snapshot, ContentKind.ALL, RadarMetric.FAVORITES).map { it.seriesId })
        assertEquals(listOf("real", "unknown"), radarGrowth(snapshot, ContentKind.ALL, RadarMetric.HEAT).map { it.seriesId })
        assertEquals(listOf("unknown"), radarGrowth(snapshot, ContentKind.UNKNOWN, RadarMetric.RATE).map { it.seriesId })
    }
}
