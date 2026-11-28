package rocks.aston.hongguotv;

/** Limits in-place replacement to matching output paths on a healthy binding. */
final class MpvSourceTransitionPolicy {
    private MpvSourceTransitionPolicy() {}

    static boolean mayReplaceInPlace(MpvDecodeMode currentMode, MpvDecodeMode nextMode,
                                     MpvVideoOutput currentOutput, MpvVideoOutput nextOutput,
                                     String currentHwdec,
                                     boolean currentSessionReady, boolean samePlayerAndSurface,
                                     boolean stopFenceActive, boolean background) {
        boolean software = currentMode == MpvDecodeMode.SOFTWARE
            && nextMode == MpvDecodeMode.SOFTWARE
            && currentOutput == MpvVideoOutput.GPU && nextOutput == MpvVideoOutput.GPU;
        boolean directHardware = currentMode == MpvDecodeMode.AUTOMATIC
            && nextMode == MpvDecodeMode.AUTOMATIC
            && currentOutput == MpvVideoOutput.MEDIA_CODEC_SURFACE
            && nextOutput == MpvVideoOutput.MEDIA_CODEC_SURFACE
            && "mediacodec".equals(currentHwdec);
        return (software || directHardware) && currentSessionReady
            && samePlayerAndSurface
            && !stopFenceActive
            && !background;
    }
}
