package rocks.aston.hongguotv.core.designsystem

import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TraditionalConverterTest {
    private val assets = File("src/main/assets/designsystem")
    private val bytes get() = File(assets, "chinese-content/s2twp.bin").readBytes()
    private val index get() = File(assets, "chinese-content/index.json").readText()
    private fun converter() = TraditionalConverter.load(bytes, index)

    @Test fun preservedDictionaryHasOriginalHashAndAttribution() {
        val expected = Json.parseToJsonElement(index).jsonObject.getValue("sha256").jsonPrimitive.content
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(expected, actual)
        check(File(assets, "chinese-content/NOTICE").readText().contains("ver.1.4.2"))
        check(File(assets, "chinese-content/LICENSE").readText().contains("Apache License"))
    }

    @Test fun matchesOfficialAndExistingTvGoldenVectors() {
        val converter = converter()
        for (name in listOf("s2twp-cases.json", "s2twp-tv-cases.json")) {
            val text = javaClass.getResource("/designsystem/$name")!!.readText()
            for (value in Json.parseToJsonElement(text).jsonArray) {
                val row = value.jsonObject
                val input = row.getValue("input").jsonPrimitive.content
                assertEquals(input, row.getValue("expected").jsonPrimitive.content, converter.convert(input))
            }
        }
    }

    @Test fun repeatedAndBoundedContentIsStable() {
        val converter = converter()
        repeat(4000) { assertEquals("頭髮發展$it", converter.convert("头发发展$it")) }
        val longText = "头发".repeat(5000)
        assertEquals(longText, converter.convert(longText))
        assertEquals("", converter.convert(""))
    }

    @Test fun rejectsTruncationHeaderAndOutOfBoundsTable() {
        assertThrows(IllegalArgumentException::class.java) { TraditionalConverter.load(bytes.copyOf(12), index) }
        val corrupt = bytes.also { it[0] = 0 }
        assertThrows(IllegalArgumentException::class.java) { TraditionalConverter.load(corrupt, index) }
        val invalid = index.replace("\"offset\":16", "\"offset\":2147483644")
        assertThrows(IllegalArgumentException::class.java) { TraditionalConverter.load(bytes, invalid) }
    }
}
