// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class RuleArtifactInitializationTest {
    private class TestRuntime : RuleRuntime {
        override suspend fun resolve(request: RuleRequest): List<RuleOption> = emptyList()
        override fun close() {}
    }

    private fun manager(directory: File, loadTimeoutMs: Long = 3000, loader: suspend (ByteArray, String) -> RuleRuntime) =
        RuleArtifactManager(directory, SignedRuleVerifier(RulePolicy.SCRIPT), "embedded".toByteArray(), "embedded", loader,
            RuleDownloadTransport { _, _ -> error("initialization must not request network") }, loadTimeoutMs = loadTimeoutMs)

    @Test fun localTimeoutIsTypedAndInitializationCanBeRetried() = runTest {
        val directory = java.nio.file.Files.createTempDirectory("rule-initialization-").toFile()
        var slow = true
        var attempts = 0
        val manager = manager(directory) { _, _ ->
            attempts++
            if (slow) delay(3001)
            TestRuntime()
        }
        try {
            try {
                manager.initialize()
                fail("rule initialization timeout was accepted")
            } catch (failure: RuleFault) {
                assertEquals(RuleFaultKind.EXECUTION, failure.kind)
                assertEquals("RULE_INITIALIZATION_TIMEOUT", failure.code)
                assertEquals("rule_init", failure.stage)
            }
            assertTrue(currentCoroutineContext().isActive)
            assertEquals("not_initialized", manager.status.event)
            assertFalse(File(directory, "state.json").exists())

            slow = false
            manager.initialize()
            assertEquals(2, attempts)
            assertEquals("embedded_ready", manager.status.event)
        } finally {
            manager.close()
            directory.deleteRecursively()
        }
    }

    @Test fun callersShorterTimeoutStillPropagates() = runTest {
        val directory = java.nio.file.Files.createTempDirectory("rule-initialization-").toFile()
        val manager = manager(directory) { _, _ -> delay(3001); TestRuntime() }
        try {
            try {
                withTimeout(500) { manager.initialize() }
                fail("caller timeout was swallowed")
            } catch (_: TimeoutCancellationException) {
                assertTrue(currentCoroutineContext().isActive)
            }
            assertEquals("not_initialized", manager.status.event)
            assertFalse(File(directory, "state.json").exists())
        } finally {
            manager.close()
            directory.deleteRecursively()
        }
    }

    @Test fun scriptLoadBudgetAllowsSlowerInitializationAndStillExpires() = runTest {
        val directory = java.nio.file.Files.createTempDirectory("rule-initialization-").toFile()
        val budget = RhinoRuleRuntime.INITIALIZATION_TIMEOUT_MS + 1000L
        val slow = manager(File(directory, "slow"), budget) { _, _ -> delay(3001); TestRuntime() }
        val blocked = manager(File(directory, "blocked"), budget) { _, _ -> delay(budget + 1); TestRuntime() }
        try {
            slow.initialize()
            assertEquals("embedded_ready", slow.status.event)
            try {
                blocked.initialize()
                fail("script load budget was unbounded")
            } catch (failure: RuleFault) {
                assertEquals("RULE_INITIALIZATION_TIMEOUT", failure.code)
                assertTrue(currentCoroutineContext().isActive)
            }
            assertEquals("not_initialized", blocked.status.event)
        } finally {
            slow.close()
            blocked.close()
            directory.deleteRecursively()
        }
    }

    @Test fun explicitCancellationIsUnchangedAndDoesNotPreventRetry() = runTest {
        val directory = java.nio.file.Files.createTempDirectory("rule-initialization-").toFile()
        val entered = CompletableDeferred<Unit>()
        var block = true
        var caught: CancellationException? = null
        val manager = manager(directory) { _, _ ->
            if (block) {
                entered.complete(Unit)
                awaitCancellation()
            }
            TestRuntime()
        }
        try {
            val work = launch {
                try { manager.initialize() }
                catch (failure: CancellationException) { caught = failure; throw failure }
            }
            entered.await()
            val cancellation = CancellationException("caller stopped")
            work.cancel(cancellation)
            work.join()
            // Debug stack recovery may copy the exception but must retain the caller's cause.
            assertTrue(generateSequence<Throwable>(caught) { it.cause }.any { it === cancellation })
            assertTrue(work.isCancelled)
            assertEquals("not_initialized", manager.status.event)

            block = false
            manager.initialize()
            assertEquals("embedded_ready", manager.status.event)
        } finally {
            manager.close()
            directory.deleteRecursively()
        }
    }
}
