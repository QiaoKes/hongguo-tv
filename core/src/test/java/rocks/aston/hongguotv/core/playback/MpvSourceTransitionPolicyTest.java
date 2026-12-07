package rocks.aston.hongguotv.core.playback;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class MpvSourceTransitionPolicyTest {
    private boolean eligible(MpvDecodeMode currentMode, MpvDecodeMode nextMode,
                             boolean ready, boolean sameBinding, boolean fenced,
                             boolean background) {
        return MpvSourceTransitionPolicy.mayReplaceInPlace(
            currentMode, nextMode, MpvVideoOutput.GPU, MpvVideoOutput.GPU, "no",
            ready, sameBinding, fenced, background);
    }

    private boolean direct(MpvDecodeMode currentMode, MpvDecodeMode nextMode,
                           MpvVideoOutput currentOutput, MpvVideoOutput nextOutput,
                           String hwdec, boolean ready, boolean sameBinding,
                           boolean fenced, boolean background) {
        return MpvSourceTransitionPolicy.mayReplaceInPlace(
            currentMode, nextMode, currentOutput, nextOutput, hwdec,
            ready, sameBinding, fenced, background);
    }

    @Test public void gpuOutputOnlyAllowsSoftwareToSoftwareReplacement() {
        assertTrue(eligible(MpvDecodeMode.SOFTWARE, MpvDecodeMode.SOFTWARE,
            true, true, false, false));
        assertFalse(eligible(MpvDecodeMode.AUTOMATIC, MpvDecodeMode.AUTOMATIC,
            true, true, false, false));
        assertFalse(eligible(MpvDecodeMode.SOFTWARE, MpvDecodeMode.AUTOMATIC,
            true, true, false, false));
        assertFalse(eligible(MpvDecodeMode.AUTOMATIC, MpvDecodeMode.SOFTWARE,
            true, true, false, false));
    }

    @Test public void matchingDirectHardwareOutputCanReplaceWithoutASecondPlayer() {
        assertTrue(direct(MpvDecodeMode.AUTOMATIC, MpvDecodeMode.AUTOMATIC,
            MpvVideoOutput.MEDIA_CODEC_SURFACE, MpvVideoOutput.MEDIA_CODEC_SURFACE,
            "mediacodec", true, true, false, false));
    }

    @Test public void hardwareReplacementRequiresTheSameDirectOutputAndActualDecoder() {
        for (MpvVideoOutput current : MpvVideoOutput.values()) {
            for (MpvVideoOutput next : MpvVideoOutput.values()) {
                if (current == MpvVideoOutput.MEDIA_CODEC_SURFACE && current == next) continue;
                assertFalse(direct(MpvDecodeMode.AUTOMATIC, MpvDecodeMode.AUTOMATIC,
                    current, next, "mediacodec", true, true, false, false));
            }
        }
        for (String hwdec : new String[]{"no", "", "mediacodec-copy", null}) {
            assertFalse(direct(MpvDecodeMode.AUTOMATIC, MpvDecodeMode.AUTOMATIC,
                MpvVideoOutput.MEDIA_CODEC_SURFACE, MpvVideoOutput.MEDIA_CODEC_SURFACE,
                hwdec, true, true, false, false));
        }
        assertFalse(direct(MpvDecodeMode.SOFTWARE, MpvDecodeMode.AUTOMATIC,
            MpvVideoOutput.MEDIA_CODEC_SURFACE, MpvVideoOutput.MEDIA_CODEC_SURFACE,
            "mediacodec", true, true, false, false));
        assertFalse(direct(MpvDecodeMode.AUTOMATIC, MpvDecodeMode.SOFTWARE,
            MpvVideoOutput.MEDIA_CODEC_SURFACE, MpvVideoOutput.MEDIA_CODEC_SURFACE,
            "mediacodec", true, true, false, false));
    }

    @Test public void directHardwareKeepsEveryBindingAndLifecycleGuard() {
        boolean[][] blocked = {
            {false, true, false, false}, {true, false, false, false},
            {true, true, true, false}, {true, true, false, true}
        };
        for (boolean[] state : blocked) {
            assertFalse(direct(MpvDecodeMode.AUTOMATIC, MpvDecodeMode.AUTOMATIC,
                MpvVideoOutput.MEDIA_CODEC_SURFACE, MpvVideoOutput.MEDIA_CODEC_SURFACE,
                "mediacodec", state[0], state[1], state[2], state[3]));
        }
    }

    @Test public void unhealthyOrChangingPlayerBindingKeepsStopFencePath() {
        assertFalse(eligible(MpvDecodeMode.SOFTWARE, MpvDecodeMode.SOFTWARE,
            false, true, false, false));
        assertFalse(eligible(MpvDecodeMode.SOFTWARE, MpvDecodeMode.SOFTWARE,
            true, false, false, false));
        assertFalse(eligible(MpvDecodeMode.SOFTWARE, MpvDecodeMode.SOFTWARE,
            true, true, true, false));
        assertFalse(eligible(MpvDecodeMode.SOFTWARE, MpvDecodeMode.SOFTWARE,
            true, true, false, true));
    }
}
