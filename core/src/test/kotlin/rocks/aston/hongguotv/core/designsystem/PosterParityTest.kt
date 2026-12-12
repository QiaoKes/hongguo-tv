package rocks.aston.hongguotv.core.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import rocks.aston.hongguotv.core.model.Drama

class PosterParityTest {
    @Test fun cssMediaBoundariesRetainEachSurfacesColumnCount() {
        // These inputs cover the inclusive CSS max-width edges, not the card container width.
        val expectations = listOf(
            960 to listOf(5, 4, 4, 4),
            1080 to listOf(5, 4, 4, 4),
            1081 to listOf(5, 6, 5, 5),
            1280 to listOf(5, 6, 5, 5),
            1400 to listOf(5, 6, 5, 5),
            1401 to listOf(7, 6, 6, 5),
            1920 to listOf(7, 6, 6, 5),
        )
        expectations.forEach { (viewport, expected) ->
            val layout = TvLayout(viewportWidth = viewport)
            assertEquals("viewport=$viewport", expected,
                listOf(layout.catalogColumns, layout.actorWorkColumns, layout.followColumns, layout.relatedColumns))
        }
    }

    @Test fun seasonDecorationUsesExplicitIdentityBeforeTitleDisplayFallback() {
        assertEquals(3, posterSeasonIndex(Drama("1", "短剧第二季", seasonIndex = 3)))
        assertEquals(2, posterSeasonIndex(Drama("1", "短剧第二季", seasonIndex = 0)))
        assertEquals(999, posterSeasonIndex(Drama("1", "短剧", seasonIndex = 999)))
        assertNull(posterSeasonIndex(Drama("1", "短剧", seasonIndex = 1000)))
    }

    @Test fun titleSeasonFallbackRetainsArabicFullwidthAndChineseNumerals() {
        listOf(
            "短剧 第 12 季" to 12,
            "短剧第１２季" to 12,
            "短剧第〇二季" to 2,
            "短剧第二季" to 2,
            "短剧第十季" to 10,
            "短剧第十一季" to 11,
            "短剧第二十季" to 20,
            "短剧第两百零三季" to 203,
            "短剧第九百九十九季" to 999,
        ).forEach { (title, expected) -> assertEquals(title, expected, posterSeasonIndex(Drama("1", title))) }
        listOf("短剧", "短剧第0季", "短剧第一千季", "短剧第2十季", "短剧第1000季",
            "短剧第999999999999999999999季").forEach { title -> assertNull(title, posterSeasonIndex(Drama("1", title))) }
    }
}
