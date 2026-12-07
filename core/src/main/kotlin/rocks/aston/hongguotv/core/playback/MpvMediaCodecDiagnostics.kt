package rocks.aston.hongguotv.core.playback

/** Describes the stable 30-long redacted JNI tuple; never accepts native log text. */
object MpvMediaCodecDiagnostics {
    @JvmStatic fun describe(values: LongArray?): List<String> {
        if (values == null || values.size != 30) return emptyList()
        val flags = values[0]
        return buildList {
            val flagNames = listOf("format_seen", "width_reported", "height_reported", "stride_reported", "slice_height_reported", "color_format_reported",
                "crop_available", "decoder_known", "stride_fallback_available", "slice_height_fallback_available", "stride_overridden", "slice_height_overridden",
                "copy_layout_available", "capture_active", "capture_incomplete", "capture_requested")
            flagNames.forEachIndexed { index, name -> add("mediacodec_$name=${flags and (1L shl index) != 0L}") }
            fun number(name: String, index: Int) { add("mediacodec_$name=${values[index]}") }
            number("decoder_family", 6)
            listOf("width", "height", "stride", "slice_height", "color_format").forEachIndexed { index, name -> if (flags and (2L shl index) != 0L) number(name, index + 1) }
            if (flags and 64L != 0L) listOf("crop_top", "crop_bottom", "crop_left", "crop_right", "display_width", "display_height").forEachIndexed { index, name -> number(name, index + 7) }
            if (flags and 256L != 0L) number("stride_ffmpeg_fallback", 13)
            if (flags and 512L != 0L) number("slice_height_ffmpeg_fallback", 14)
            if (flags and 4096L != 0L) listOf("width", "height", "stride", "slice_height", "crop_top", "crop_bottom", "crop_left", "crop_right", "line_y", "line_u", "line_v").forEachIndexed { index, name -> number("copy_$name", index + 15) }
            listOf("top", "bottom", "left", "right").forEachIndexed { index, name ->
                val reported = flags and (65536L shl index) != 0L
                add("mediacodec_crop_${name}_reported=$reported")
                if (reported) number("reported_crop_$name", 26 + index)
            }
        }
    }
}
