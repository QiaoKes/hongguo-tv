package rocks.aston.hongguotv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.AppException
import rocks.aston.hongguotv.core.model.AppFailure
import rocks.aston.hongguotv.core.model.FailureKind

class StartupTimeoutBoundaryTest {
    private val failure = AppFailure(FailureKind.TIMEOUT, "启动超时，请重试", "STARTUP_TIMEOUT", retryable = true)

    @Test fun operationTimeoutBecomesActionableFailureAndAllowsRetry() = runBlocking {
        try {
            withStartupTimeoutFailure(failure) { withTimeout(1) { awaitCancellation() } }
            fail("operation timeout escaped the startup failure boundary")
        } catch (error: AppException) {
            assertEquals(failure, error.failure)
        }
        assertTrue(currentCoroutineContext().isActive)
        assertEquals("ready", withStartupTimeoutFailure(failure) { "ready" })
    }

    @Test fun callerDeadlineRemainsCancellation() = runBlocking {
        try {
            withTimeout(1) { withStartupTimeoutFailure(failure) { awaitCancellation() } }
            fail("caller timeout was swallowed")
        } catch (_: TimeoutCancellationException) {
            // Only the nested operation's deadline may become an application failure.
        }
        assertTrue(currentCoroutineContext().isActive)
    }

    @Test fun lifecycleCancellationKeepsItsOriginalCause() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancellation = CancellationException("activity stopped")
        var observed: CancellationException? = null
        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withStartupTimeoutFailure(failure) {
                    started.complete(Unit)
                    awaitCancellation()
                }
            } catch (cancel: CancellationException) {
                observed = cancel
                throw cancel
            }
        }
        started.await()
        owner.cancel(cancellation)
        owner.join()
        // Coroutine stack recovery may wrap cancellation while retaining its original cause.
        assertTrue(generateSequence<Throwable>(observed) { it.cause }.any { it === cancellation })
        assertTrue(owner.isCancelled)
    }

    @Test fun explicitCancellationAndOrdinaryTypedFailureRemainUnchanged() = runBlocking {
        val cancellation = CancellationException("request superseded")
        try {
            withStartupTimeoutFailure(failure) { throw cancellation }
            fail("explicit cancellation was swallowed")
        } catch (cancel: CancellationException) {
            assertSame(cancellation, cancel)
        }
        val invalidStore = AppException(AppFailure(FailureKind.STORAGE, "数据读取失败", "STORE_INVALID"))
        try {
            withStartupTimeoutFailure(failure) { throw invalidStore }
            fail("storage failure was swallowed")
        } catch (error: AppException) {
            assertSame(invalidStore, error)
        }
    }
}
