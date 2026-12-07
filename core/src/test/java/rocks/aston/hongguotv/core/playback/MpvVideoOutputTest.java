package rocks.aston.hongguotv.core.playback;

import org.junit.Test;
import static org.junit.Assert.*;

public class MpvVideoOutputTest {
    @Test public void verifiedProjectorUsesDirectHardwareSurface() {
        assertSame(MpvVideoOutput.MEDIA_CODEC_SURFACE, select("Hisense", "LASER_MICRO_3DTOF", "mt9952", MpvDecodeMode.AUTOMATIC, false));
        assertTrue(MpvVideoOutput.MEDIA_CODEC_SURFACE.hardwareOnly);
        assertFalse(MpvVideoOutput.MEDIA_CODEC_SURFACE.accepts("gpu", "mediacodec"));
        assertFalse(MpvVideoOutput.MEDIA_CODEC_SURFACE.accepts("mediacodec_embed", "no"));
        assertFalse(MpvVideoOutput.MEDIA_CODEC_SURFACE.accepts("mediacodec_embed", "mediacodec-copy"));
        assertTrue(MpvVideoOutput.MEDIA_CODEC_SURFACE.accepts("mediacodec_embed", "mediacodec"));
    }

    @Test public void unverifiedDevicesAndExplicitSoftwareKeepTheirGpuConsumer() {
        assertSame(MpvVideoOutput.GPU, select("Other", "LASER_MICRO_3DTOF", "mt9952", MpvDecodeMode.AUTOMATIC, false));
        assertSame(MpvVideoOutput.GPU, select("Hisense", "other", "mt9952", MpvDecodeMode.AUTOMATIC, false));
        assertSame(MpvVideoOutput.GPU, select("Hisense", "LASER_MICRO_3DTOF", "other", MpvDecodeMode.AUTOMATIC, false));
        assertSame(MpvVideoOutput.GPU, select("Hisense", "LASER_MICRO_3DTOF", "mt9952", MpvDecodeMode.SOFTWARE, false));
        assertSame(MpvVideoOutput.GPU, select("Hisense", "LASER_MICRO_3DTOF", "mt9952", MpvDecodeMode.AUTOMATIC, true));
        assertSame(MpvVideoOutput.GPU, select(null, null, null, MpvDecodeMode.AUTOMATIC, false));
    }

    @Test public void fitUsesDisplayGeometryWithoutChangingTheDecodedWidth() {
        assertArrayEquals(new int[]{1920, 1079}, MpvVideoOutput.fit(1920, 1080, 1922, 1080));
        assertArrayEquals(new int[]{1920, 1080}, MpvVideoOutput.fit(1920, 1080, 1920, 1080));
        assertArrayEquals(new int[]{608, 1080}, MpvVideoOutput.fit(1920, 1080, 1080, 1920));
        assertArrayEquals(new int[]{1440, 1080}, MpvVideoOutput.fit(1920, 1080, 1440, 1080));
        assertArrayEquals(new int[]{1080, 608}, MpvVideoOutput.fit(1080, 1920, 1920, 1080));
        assertArrayEquals(new int[]{1920, 1080}, MpvVideoOutput.fit(1920, 1080, 3840, 2160));
        assertNull(MpvVideoOutput.fit(0, 1080, 1922, 1080));
        assertNull(MpvVideoOutput.fit(1920, 1080, 0, 0));
    }

    private MpvVideoOutput select(String manufacturer, String board, String hardware,
                                  MpvDecodeMode mode, boolean fallback) {
        return MpvVideoOutput.select(manufacturer, board, hardware, mode, fallback);
    }
}
