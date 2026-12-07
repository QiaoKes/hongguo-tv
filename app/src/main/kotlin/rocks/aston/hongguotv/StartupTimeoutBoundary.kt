package rocks.aston.hongguotv

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import rocks.aston.hongguotv.core.model.AppException
import rocks.aston.hongguotv.core.model.AppFailure

/** An operation deadline is recoverable; cancellation of its startup owner is not. */
internal suspend fun <T> withStartupTimeoutFailure(failure: AppFailure, block: suspend () -> T): T =
    try {
        block()
    } catch (timeout: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        throw AppException(failure)
    }
