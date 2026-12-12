package rocks.aston.hongguotv.core.data.catalog

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DirectoryBackupTest {
    @Test fun fastPrimaryNeverStartsBackup() = runTest {
        val calls = mutableListOf<String>()
        fetchDirectoryWithBackup { calls.add(it) }
        assertEquals(listOf(CatalogRequests.CATALOG_API), calls)
    }

    @Test fun failureStartsBackupImmediately() = runTest {
        val host = fetchDirectoryWithBackup {
            if (it == CatalogRequests.CATALOG_API) error("invalid directory")
            it
        }
        assertNotEquals(CatalogRequests.CATALOG_API, host)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun slowPrimaryCanceledWhenBackupWins() = runTest {
        var canceled = false
        fetchDirectoryWithBackup {
            if (it == CatalogRequests.CATALOG_API) {
                try { awaitCancellation() } finally { canceled = true }
            }
        }
        assertTrue(canceled)
        assertEquals(350L, testScheduler.currentTime)
    }

    @Test fun failedBackupDoesNotMaskPrimarySuccess() = runTest {
        val host = fetchDirectoryWithBackup {
            if (it != CatalogRequests.CATALOG_API) error("invalid directory")
            delay(400)
            it
        }
        assertEquals(CatalogRequests.CATALOG_API, host)
    }

    @Test fun navigationCancellationPreventsBackup() = runTest {
        var calls = 0
        withTimeoutOrNull<Unit>(100) {
            fetchDirectoryWithBackup<Unit> { calls++; awaitCancellation() }
        }
        assertEquals(1, calls)
    }
}
