// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.CustomPlaybackDevice
import java.io.File

class RuleMigrationTest {
    private fun repository(directory: File) = NativeRuleUpdateRepository(directory, { name -> File("src/main/assets/$name").readBytes() }, RuleHttpTransport { error("migration must not request network") })

    @Test fun legacyPreferenceAndExactDeviceIdsImportWithoutNetwork() = runBlocking {
        val directory = java.nio.file.Files.createTempDirectory("rule-migration-").toFile()
        File(directory, "playback-repair").mkdirs()
        File(directory, "playback-repair/preference.json").writeText("{\"enabled\":true}")
        File(directory, "playback-custom-device.json").writeText("{\"did\":\"7704857946630409240\",\"uid\":\"7704857946630409241\"}")
        val repository = repository(directory)
        try {
            val report = repository.importExistingArtifacts()
            assertTrue(report.complete)
            assertTrue(repository.state.value.repairEnabled)
            assertEquals(CustomPlaybackDevice("7704857946630409240", "7704857946630409241"), repository.customDevice.value)
            assertEquals("7704857946630409240" to "7704857946630409241", repository.customDevicePair())
            repository.setCustomDevice(CustomPlaybackDevice(" 123 ", " 456 "))
            assertEquals("{\"did\":\"123\",\"uid\":\"456\"}", File(directory, "playback-custom-device.json").readText())
        } finally { repository.close(); directory.deleteRecursively() }
    }

    @Test fun rejectedStateRetainsSourceAndCorrectedSettingsClearWarnings() = runBlocking {
        val directory = java.nio.file.Files.createTempDirectory("rule-migration-").toFile()
        val profile = File(directory, "playback-profile").also { it.mkdirs() }
        val rejected = "{\"not-a-signed-state\":true}"
        File(profile, "state.json").writeText(rejected)
        val retainedArtifact = File(profile, "0".repeat(64) + ".json").also { it.writeText("retained-source") }
        File(directory, "playback-repair").mkdirs()
        File(directory, "playback-repair/preference.json").writeText("{\"enabled\":\"true\"}")
        File(directory, "playback-custom-device.json").writeText("{\"did\":123}")
        val repository = repository(directory)
        try {
            val report = repository.importExistingArtifacts()
            assertFalse(report.complete)
            assertEquals(setOf("REPAIR_PREFERENCE_REJECTED", "CUSTOM_PLAYBACK_DEVICE_REJECTED", "PROFILE_STATE_REJECTED"), report.warnings.map { it.code }.toSet())
            assertEquals(rejected, File(profile, "state.json").readText())
            assertEquals("retained-source", retainedArtifact.readText())
            repository.setRepairEnabled(false)
            repository.setCustomDevice(CustomPlaybackDevice())
            assertEquals(listOf("PROFILE_STATE_REJECTED"), repository.importExistingArtifacts().warnings.map { it.code })
        } finally { repository.close(); directory.deleteRecursively() }
    }
}
