package rocks.aston.hongguotv.core.rules

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class VideoTabFallbackTest {
    @Test fun onlySuccessfulEmptyTabCanFallBack() {
        val empty = AppFailure(FailureKind.INVALID_DATA, "empty", code = "VIDEO_TAB_EMPTY", stage = "video_tab", httpStatus = 200)
        assertTrue(providerSourceFallbackAllowed(empty))
        assertTrue(providerSourceFallbackAllowed(empty.copy(httpStatus = 204)))
        assertFalse(providerSourceFallbackAllowed(empty.copy(httpStatus = 403)))
        assertFalse(providerSourceFallbackAllowed(empty.copy(code = "VIDEO_TAB_THROTTLED", kind = FailureKind.RATE_LIMITED)))
        assertFalse(providerSourceFallbackAllowed(empty.copy(kind = FailureKind.PERMISSION)))
        assertFalse(providerSourceFallbackAllowed(empty.copy(kind = FailureKind.LOCKED)))
    }
}
