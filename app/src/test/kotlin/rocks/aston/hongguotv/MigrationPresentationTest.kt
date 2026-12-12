package rocks.aston.hongguotv

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class MigrationPresentationTest {
    private fun warning(code: String) = AppFailure(FailureKind.MIGRATION, "preserved", code = code)

    @Test fun ambiguousUiPreferencesDoNotInterruptOrdinaryUse() {
        val report = MigrationReport(false, emptySet(), listOf(warning("WEB_STORAGE_CONFLICT")))
        assertFalse(report.needsUserAttention())
        assertTrue(report.actionableWarnings().isEmpty())
        assertFalse(report.complete)
    }

    @Test fun unreadOrDamagedDataStillRequiresAttention() {
        for (code in listOf("WEB_STORAGE_PENDING", "LEGACY_STORE_INVALID")) {
            val report = MigrationReport(false, emptySet(), listOf(warning("WEB_STORAGE_CONFLICT"), warning(code)))
            assertTrue(report.needsUserAttention())
            assertEquals(listOf(code), report.actionableWarnings().map { it.code })
        }
    }

    @Test fun completedMigrationNeverInterruptsUse() {
        assertFalse(MigrationReport(true, emptySet()).needsUserAttention())
        assertTrue(MigrationReport(false, emptySet()).needsUserAttention())
    }
}
