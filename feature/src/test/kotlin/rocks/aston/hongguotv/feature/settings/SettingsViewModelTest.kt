package rocks.aston.hongguotv.feature.settings

import androidx.lifecycle.ViewModelStore
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    @Test fun restartFeedbackWaitsForCommittedSettingAndDoesNotReplayToANewCollector() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val settings = DisplaySettings()
            val viewModel = viewModel(settings).also { store.put("settings", it) }
            var notices = 0
            val firstCollector = backgroundScope.launch { viewModel.restartRequired.collect { notices++ } }
            runCurrent()
            assertEquals("Loading preferences and announcements must not ask for a restart", 0, notices)

            val commit = CompletableDeferred<Unit>()
            settings.commit = commit
            viewModel.change(PreferenceChange.HighResolutionUi(false))
            runCurrent()
            assertTrue(settings.preferences.value.highResolutionUi)
            assertEquals("A pending write must not announce success", 0, notices)

            commit.complete(Unit)
            runCurrent()
            assertFalse(settings.preferences.value.highResolutionUi)
            assertEquals(1, notices)

            firstCollector.cancel()
            backgroundScope.launch { viewModel.restartRequired.collect { notices++ } }
            runCurrent()
            assertEquals("Route recreation must not replay an old restart notice", 1, notices)
            viewModel.change(PreferenceChange.Locale(AppLocale.JAPANESE))
            runCurrent()
            assertEquals("Unrelated settings apply without a restart notice", 1, notices)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun failedDisplaySettingKeepsOriginalValueAndShowsFailureWithoutRestartFeedback() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val settings = DisplaySettings()
            val failure = AppFailure(FailureKind.STORAGE, "保存失败", "TEST_WRITE_FAILED")
            settings.writeFailure = AppException(failure)
            val viewModel = viewModel(settings).also { store.put("settings", it) }
            var notices = 0
            backgroundScope.launch { viewModel.restartRequired.collect { notices++ } }
            runCurrent()
            viewModel.change(PreferenceChange.HighResolutionUi(false))
            runCurrent()
            assertTrue(settings.preferences.value.highResolutionUi)
            assertEquals(failure, viewModel.state.value.failure)
            assertEquals(0, notices)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    private fun viewModel(settings: SettingsRepository) = SettingsViewModel(
        settings,
        repository<RuleUpdateRepository>(mapOf("getState" to MutableStateFlow(RuleUpdateState()))),
        repository<AppUpdateRepository>(mapOf("getState" to MutableStateFlow(AppUpdateState("test", 1, "test")))),
        object : AnnouncementRepository {
            override suspend fun announcements(forceRefresh: Boolean) = emptyList<Announcement>()
        },
        AppInformation("test", 1, "test", emptyList()),
        repository<Navigator>(emptyMap()),
    )

    private inline fun <reified T> repository(values: Map<String, Any>): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            values[method.name] ?: error("Unexpected call ${method.name}")
        } as T

    private class DisplaySettings : SettingsRepository {
        override val preferences = MutableStateFlow(AppPreferences())
        override val searchHistory = MutableStateFlow(emptyList<String>())
        var commit: CompletableDeferred<Unit>? = null
        var writeFailure: Exception? = null
        override suspend fun update(change: PreferenceChange) {
            commit?.await()
            writeFailure?.let { throw it }
            preferences.value = when (change) {
                is PreferenceChange.HighResolutionUi -> preferences.value.copy(highResolutionUi = change.enabled)
                is PreferenceChange.Locale -> preferences.value.copy(locale = change.value)
                else -> error("Unexpected preference $change")
            }
        }
        override suspend fun initialize() = MigrationReport(true, emptySet())
        override suspend fun recordSearch(query: String) = Unit
        override suspend fun removeSearch(query: String) = Unit
        override suspend fun clearSearchHistory() = Unit
        override suspend fun markAnnouncementRead(id: String) = Unit
        override suspend fun isAnnouncementRead(id: String) = false
    }
}
