package rocks.aston.hongguotv.core.designsystem

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvStringsTest {
    private fun catalog(locale: String) = Json.parseToJsonElement(
        File("src/main/assets/designsystem/locales/$locale.json").readText(),
    ).jsonObject.mapValues { it.value.jsonPrimitive.content }

    @Test fun allThreeLocalesRetainTheSameCompleteCatalog() {
        val original = catalog("zh-CN")
        assertTrue(original.size >= 1383)
        assertTrue("player.waiting" !in original)
        assertEquals(original.keys, catalog("zh-TW").keys)
        assertEquals(original.keys, catalog("ja-JP").keys)
    }

    @Test fun interpolationMatchesExistingDisplayContract() {
        val strings = TvStrings("zh-CN", mapOf("message" to "{n}: {text}/{absent}"), mapOf("fallback" to "简体"), null)
        assertEquals("0: false/", strings.text("message", "n" to 0, "text" to false))
        assertEquals("{n}: {text}/{absent}", strings.text("message"))
        assertEquals("简体", strings.text("fallback"))
        assertEquals("unknown", strings.text("unknown"))
        assertEquals("<b>头发</b>", strings.content("<b>头发</b>"))
    }
}
