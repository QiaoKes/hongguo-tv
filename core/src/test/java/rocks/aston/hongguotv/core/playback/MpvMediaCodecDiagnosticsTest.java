package rocks.aston.hongguotv.core.playback;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class MpvMediaCodecDiagnosticsTest {
    @Test public void missingOrMalformedNativeTupleCannotLeakPartialValues() {
        assertTrue(MpvMediaCodecDiagnostics.describe(null).isEmpty());
        assertTrue(MpvMediaCodecDiagnostics.describe(new long[29]).isEmpty());
        assertTrue(MpvMediaCodecDiagnostics.describe(new long[31]).isEmpty());
    }
    @Test public void zeroCropIsReportedOnlyWithItsIndependentPresenceBit() {
        long[] tuple = new long[30];
        tuple[0] = 65536L | 262144L;
        List<String> fields = MpvMediaCodecDiagnostics.describe(tuple);
        assertTrue(fields.contains("mediacodec_reported_crop_top=0"));
        assertTrue(fields.contains("mediacodec_reported_crop_left=0"));
        assertFalse(fields.contains("mediacodec_reported_crop_right=0"));
        assertFalse(fields.contains("mediacodec_width=0"));
    }
    @Test public void copyLayoutRetainsSourceAndPaddedBufferDimensions() {
        long[] tuple = new long[30];
        tuple[0] = 2 | 4 | 4096;
        tuple[1] = 1080; tuple[2] = 1924;
        tuple[15] = 1080; tuple[16] = 1924; tuple[17] = 1088; tuple[18] = 1984;
        tuple[23] = 1088; tuple[24] = 544; tuple[25] = 544;
        List<String> fields = MpvMediaCodecDiagnostics.describe(tuple);
        assertTrue(fields.contains("mediacodec_width=1080"));
        assertTrue(fields.contains("mediacodec_copy_stride=1088"));
        assertTrue(fields.contains("mediacodec_copy_slice_height=1984"));
        assertTrue(fields.contains("mediacodec_copy_line_y=1088"));
    }
}
