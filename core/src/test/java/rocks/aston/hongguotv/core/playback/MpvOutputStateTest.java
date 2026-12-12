package rocks.aston.hongguotv.core.playback;

import org.junit.Test;
import static org.junit.Assert.*;

public class MpvOutputStateTest {
    @Test public void onlyVideoDecodeErrorsPermitDecodeFallback() {
        MpvOutputState state = new MpvOutputState();
        assertFalse(state.videoDecodeError());
        state.message(2, 10);
        assertFalse(state.videoDecodeError());
        state.message(3, 20);
        assertTrue(state.videoDecodeError());
        state.message(3, 30);
        assertTrue(state.videoDecodeError());
    }
    @Test public void earlyNativeFailureMustNotWaitForFileLoadedOrOutputReadiness() {
        assertTrue(MpvNativeFailure.isEndFileFailure(4, -15));
        assertTrue(MpvNativeFailure.isEndFileFailure(4, 0));
        assertTrue(MpvNativeFailure.isEndFileFailure(0, -13));
        assertFalse(MpvNativeFailure.isEndFileFailure(0, 0));
        assertFalse(MpvNativeFailure.isEndFileFailure(2, 0));
        assertEquals("video_output_init_failed", MpvNativeFailure.errorLabel(-15));
        assertEquals("audio_output_init_failed", MpvNativeFailure.errorLabel(-14));
        assertEquals(-15, MpvNativeFailure.retainedError(-15, 0));
        assertEquals(-13, MpvNativeFailure.retainedError(-15, -13));
    }
    @Test public void nativeLogCategoriesAreBoundedAndDoNotBecomeDecodeFallbackEvidence() {
        MpvOutputState state = new MpvOutputState();
        state.diagnostic(3); state.diagnostic(3); state.diagnostic(11);
        state.diagnostic(0); state.diagnostic(999);
        assertEquals(java.util.Arrays.asList("native_failure=egl_context_failed", "native_failure=http_failed"), state.diagnostics());
        assertFalse(state.videoDecodeError());
    }
    @Test public void recreatedSurfaceAllowsDeferredStartButRejectsStaleAndDuplicateStarts() {
        assertFalse(MpvStartPolicy.mayStart(true, false, false));
        assertTrue(MpvStartPolicy.mayStart(true, false, true));
        assertFalse(MpvStartPolicy.mayStart(false, false, true));
        assertFalse(MpvStartPolicy.mayStart(true, true, true));
    }

    private MpvOutputState configured() {
        MpvOutputState state = new MpvOutputState();
        state.loaded = state.attached = state.restarted = state.configured = true;
        state.vo = "gpu"; state.width = 720; state.height = 1280;
        state.surfaceWidth = 1280; state.surfaceHeight = 720;
        return state;
    }

    @Test public void restartAndVideoDimensionsDoNotProveAnAttachedVideoOutput() {
        MpvOutputState state = configured();
        assertTrue(state.ready(true));
        assertFalse(state.ready(false));
        state.attached = false; assertFalse(state.ready(true));
        state.attached = true; state.surfaceWidth = 0; assertFalse(state.ready(true));
        state.surfaceWidth = 1280; state.configured = false; assertFalse(state.ready(true));
        state.configured = true; state.vo = "null"; assertFalse(state.ready(true));
    }

    @Test public void configuredIdleWindowDoesNotReleaseLoadingUntilLoadedAndRestarted() {
        MpvOutputState state = configured();
        state.loaded = false; assertFalse(state.ready(true));
        state.loaded = true; state.restarted = false; assertFalse(state.ready(true));
        state.restarted = true; state.height = 0; assertFalse(state.ready(true));
        assertFalse(new MpvOutputState().ready(true));
    }

    @Test public void directSurfaceRequiresTheExpectedOutputAndActiveHardwareDecoder() {
        MpvOutputState state = configured();
        state.videoOutput = MpvVideoOutput.MEDIA_CODEC_SURFACE;
        state.hwdec = "mediacodec";
        assertFalse(state.ready(true));
        state.vo = "mediacodec_embed";
        assertTrue(state.ready(true));
        state.hwdec = "no"; assertFalse(state.ready(true));
        state.hwdec = "mediacodec-copy"; assertFalse(state.ready(true));
        state.hwdec = "mediacodec";
        state.restarted = false; assertFalse(state.ready(true));
        state.restarted = true; state.attached = false; assertFalse(state.ready(true));
        state.attached = true; assertFalse(state.ready(false));
    }

    @Test public void warningsStayBoundedAndRetainHighestSeverityWithoutRawLogs() {
        MpvOutputState state = new MpvOutputState();
        state.message(2, 30); state.message(2, 20); state.message(2, 30);
        state.message(1, 30); state.message(0, 20); state.message(3, 50);
        assertEquals("视频输出警告 · 音频输出错误", state.messages());
        assertEquals("", new MpvOutputState().messages());
    }
}
