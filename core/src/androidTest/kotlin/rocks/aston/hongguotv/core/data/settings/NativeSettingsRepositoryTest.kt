package rocks.aston.hongguotv.core.data.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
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
import rocks.aston.hongguotv.core.model.PreferenceChange

/** Android runtime proof: the JDK accepts inline (?U), but Android's ICU does not. */
@RunWith(AndroidJUnit4::class)
class NativeSettingsRepositoryTest {
    @Test fun highResolutionUiDefaultsOnAndRestartsWithoutChangingLegacySettings() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val preferenceName = "settings-high-resolution-${UUID.randomUUID()}"
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                base.getSharedPreferences(if (name == "playback") preferenceName else name, mode)
        }
        val directory = File(context.cacheDir, preferenceName).apply { mkdirs() }
        val prefs = context.getSharedPreferences("playback", Context.MODE_PRIVATE)
        try {
            val oldSettings = """{"speed":1.5,"quality":"720P","prefetch_mode":"range","danmaku":true,"retained":{"value":"unchanged"}}"""
            assertTrue(prefs.edit().putString("settings", oldSettings)
                .putString("locale", "ja-JP").putString("sidebarDisplay", "icons")
                .putString("startupPage", "history").putString("autoCinema", "disabled")
                .putString("phoneCountryCode", "+81").putString("unknown", "keep")
                .putLong("unknownCount", 42L).commit())
            val oldValues = prefs.all.toMap()
            val historyFile = File(directory, "search-history.json")
            val historyBytes = "{\"items\":[\"旧查询\"],\"retained\":true}\n".toByteArray()
            historyFile.writeBytes(historyBytes)

            val settings = repository(directory, context)
            settings.initialize()
            val original = settings.preferences.value
            assertTrue("Upgrades without the new key default to enabled", original.highResolutionUi)
            assertFalse("Reading defaults must not rewrite old preferences", prefs.contains("highResolutionUi"))

            settings.update(PreferenceChange.HighResolutionUi(false))
            assertEquals(original.copy(highResolutionUi = false), settings.preferences.value)
            assertEquals(oldValues + ("highResolutionUi" to false), prefs.all)
            val restarted = repository(directory, context)
            restarted.initialize()
            assertEquals(original.copy(highResolutionUi = false), restarted.preferences.value)

            restarted.update(PreferenceChange.HighResolutionUi(true))
            assertEquals(oldValues + ("highResolutionUi" to true), prefs.all)
            val enabledRestart = repository(directory, context)
            enabledRestart.initialize()
            assertEquals(original, enabledRestart.preferences.value)
            assertArrayEquals("Display changes must leave old history untouched", historyBytes, historyFile.readBytes())
        } finally {
            base.deleteSharedPreferences(preferenceName)
            directory.deleteRecursively()
        }
    }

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

    private fun repository(directory: File, context: Context = InstrumentationRegistry.getInstrumentation().targetContext) = NativeSettingsRepository(
        context,
        AtomicJsonStore(directory),
        migrate = { MigrationReport(true, setOf("search-history.json")) },
        readDecode = { DecodeMode.AUTO },
        writeDecode = {},
    )
}
