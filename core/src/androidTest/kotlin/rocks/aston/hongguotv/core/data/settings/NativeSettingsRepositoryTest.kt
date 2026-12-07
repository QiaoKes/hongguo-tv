package rocks.aston.hongguotv.core.data.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import rocks.aston.hongguotv.core.data.storage.AtomicJsonStore
import rocks.aston.hongguotv.core.model.DecodeMode
import rocks.aston.hongguotv.core.model.MigrationReport

/** Android runtime proof: the JDK accepts inline (?U), but Android's ICU does not. */
@RunWith(AndroidJUnit4::class)
class NativeSettingsRepositoryTest {
    @Test fun legacyTwoQuerySchemaReadsWithoutChangingOriginalBytes() = runBlocking {
        withStore { directory, settings ->
            val original = "{\"items\":[\"升级回归一\",\"升级回归二\"],\"retained\":\"unchanged\"}\n".toByteArray()
            val path = File(directory, "search-history.json").apply { writeBytes(original) }
            settings.initialize()
            assertEquals(listOf("升级回归一", "升级回归二"), settings.searchHistory.value)
            assertArrayEquals("Reading valid old history must not rewrite it", original, path.readBytes())
        }
    }

    @Test fun unicodeWhitespaceSearchWritesAndRestartsWithOldHistoryIntact() = runBlocking {
        withStore { directory, settings ->
            File(directory, "search-history.json").writeText("{\"items\":[\"旧查询一\",\"旧查询二\"],\"retained\":\"unchanged\"}")
            settings.initialize()
            // White_Space separators cover ASCII controls, NEL, nonbreaking
            // spaces and Unicode separator categories on both Android and JDK.
            settings.recordSearch(" \t新\u0085词\u00a0条\u1680目\u2007甲\u2028乙\u2029丙\u202f丁\u205f戊\u3000 ")
            val normalized = "新 词 条 目 甲 乙 丙 丁 戊"
            val expected = listOf(normalized, "旧查询一", "旧查询二")
            assertEquals(expected, settings.searchHistory.value)
            val restarted = repository(directory)
            restarted.initialize()
            assertEquals(expected, restarted.searchHistory.value)
            val saved = Json.parseToJsonElement(File(directory, "search-history.json").readText()).jsonObject
            assertEquals("unchanged", saved.getValue("retained").jsonPrimitive.content)
            restarted.recordSearch("\u3000$normalized\u00a0")
            assertEquals("Equivalent Unicode spacing must not add a duplicate", expected, restarted.searchHistory.value)
        }
    }

    private suspend fun withStore(block: suspend (File, NativeSettingsRepository) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "settings-search-history-${UUID.randomUUID()}").apply { mkdirs() }
        try { block(directory, repository(directory)) } finally { directory.deleteRecursively() }
    }

    private fun repository(directory: File) = NativeSettingsRepository(
        InstrumentationRegistry.getInstrumentation().targetContext,
        AtomicJsonStore(directory),
        migrate = { MigrationReport(true, setOf("search-history.json")) },
        readDecode = { DecodeMode.AUTO },
        writeDecode = {},
    )
}
