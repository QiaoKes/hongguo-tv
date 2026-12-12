package rocks.aston.hongguotv.core.designsystem

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the shipped catalogs, class initializer and ICU regex on Android itself. */
@RunWith(AndroidJUnit4::class)
class BundledTvStringsTest {
    @Test fun allBundledLocalesLoadAndSubstituteWithAndroidIcu() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val expectations = listOf(
            Triple("zh-CN", "红果短剧", "第2部，已加载至少12部"),
            Triple("zh-TW", "紅果短劇", "第2部，已載入至少12部"),
            Triple("ja-JP", "Hongguoショートドラマ", "12作品以上を読み込み済み、現在2作品目"),
        )
        for ((locale, name, position) in expectations) {
            val strings = BundledTvStrings.load(context, locale)
            assertEquals(locale, strings.locale)
            assertEquals(name, strings.text("app.name"))
            assertEquals(position, strings.text("ui.feedPositionAtLeast", "current" to 2, "count" to 12))
            assertEquals(if (locale == "ja-JP") "第7話" else "第7集", strings.text("content.episodeNumber", "episode" to 7))
            val original = "电脑鼠标软件自行车"
            assertEquals(if (locale == "zh-TW") "電腦滑鼠軟體腳踏車" else original, strings.content(original))
        }
    }

    @Test fun placeholderBracesAndReplacementMetacharactersStayLiteral() {
        val strings = TvStrings(
            "zh-CN",
            mapOf("message" to "{name}|{missing}|{0}|{under_score}|{bad-name}|{{name}}|}"),
            emptyMap(),
            null,
        )
        val replacement = "price=\$1\\{literal}"
        assertEquals(
            "$replacement||0|false|{bad-name}|{$replacement}|}",
            strings.text("message", "name" to replacement, "0" to 0, "under_score" to false),
        )
    }
}
