package rocks.aston.hongguotv.core.playback

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.util.Log
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reproduce pinned mpv egl_helpers.c without media, a window or the app's Surface. */
class MpvEglContextProbeTest {
    @Test fun pinnedGlesAttributesCanCreateContext() {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        assertTrue("EGL display unavailable", display != EGL14.EGL_NO_DISPLAY)
        val version = IntArray(2)
        assertTrue("EGL initialization failed", EGL14.eglInitialize(display, version, 0, version, 1))
        var pinned: EGLContext = EGL14.EGL_NO_CONTEXT
        var minimal: EGLContext = EGL14.EGL_NO_CONTEXT
        try {
            assertTrue("Cannot bind GLES", EGL14.eglBindAPI(EGL14.EGL_OPENGL_ES_API))
            val configAttributes = intArrayOf(
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 0, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE,
            )
            val count = IntArray(1)
            assertTrue("Cannot enumerate EGL configs", EGL14.eglChooseConfig(display, configAttributes, 0, null, 0, 0, count, 0))
            assertTrue("No pinned-compatible EGL config", count[0] > 0)
            val configs = arrayOfNulls<EGLConfig>(count[0])
            assertTrue("Cannot read EGL configs", EGL14.eglChooseConfig(display, configAttributes, 0, configs, 0, configs.size, count, 0))
            val config = configs[0]
            assertNotNull("First EGL config is missing", config)
            // Exactly the pinned MPV GLES branch, including a zero-valued
            // optional context-flags attribute (EGL_CONTEXT_FLAGS_KHR).
            pinned = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, 0x30FC, 0, EGL14.EGL_NONE), 0)
            val pinnedError = EGL14.eglGetError()
            minimal = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            val minimalError = EGL14.eglGetError()
            val report = "pinned_context=${pinned != EGL14.EGL_NO_CONTEXT},pinned_error=0x${pinnedError.toString(16)}," +
                "minimal_context=${minimal != EGL14.EGL_NO_CONTEXT},minimal_error=0x${minimalError.toString(16)}"
            Log.i("HongguoMpvEglProbe", report)
            assertTrue("Pinned MPV EGL attributes rejected: $report", pinned != EGL14.EGL_NO_CONTEXT)
        } finally {
            if (pinned != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, pinned)
            if (minimal != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, minimal)
            EGL14.eglTerminate(display)
        }
    }
}
