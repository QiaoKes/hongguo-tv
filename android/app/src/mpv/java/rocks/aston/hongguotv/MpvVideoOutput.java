package rocks.aston.hongguotv;

/** Select the consumer of MediaCodec buffers, separately from codec geometry. */
enum MpvVideoOutput {
    GPU("gpu", false), MEDIA_CODEC_SURFACE("mediacodec_embed", true);

    final String vo;
    final boolean hardwareOnly;

    MpvVideoOutput(String vo, boolean hardwareOnly) {
        this.vo = vo;
        this.hardwareOnly = hardwareOnly;
    }

    static MpvVideoOutput select(String manufacturer, String board, String hardware,
                                 MpvDecodeMode mode, boolean softwareFallback) {
        // Verified on Vidda C3 Pro / JUOS 2.09.0.P1228. Its decoder's direct
        // Surface output is correct, while both OES and linear YUV output
        // corrupt the same 1922x1080 HEVC stream. Never rewrite that width.
        return mode == MpvDecodeMode.AUTOMATIC && !softwareFallback
            && "Hisense".equalsIgnoreCase(manufacturer)
            && "LASER_MICRO_3DTOF".equals(board) && "mt9952".equals(hardware)
            ? MEDIA_CODEC_SURFACE : GPU;
    }

    boolean accepts(String actualVo, String hwdec) {
        return vo.equals(actualVo) && (!hardwareOnly || "mediacodec".equals(hwdec));
    }

    // mediacodec_embed does not implement MPV's keepaspect/scaling options.
    // Fit the view, leaving the decoded buffer's size and crop untouched.
    static int[] fit(int parentWidth, int parentHeight, int videoWidth, int videoHeight) {
        if (parentWidth <= 0 || parentHeight <= 0 || videoWidth <= 0 || videoHeight <= 0)
            return null;
        double scale = Math.min((double) parentWidth / videoWidth, (double) parentHeight / videoHeight);
        return new int[]{Math.max(1, Math.min(parentWidth, (int) Math.round(videoWidth * scale))),
            Math.max(1, Math.min(parentHeight, (int) Math.round(videoHeight * scale)))};
    }
}
