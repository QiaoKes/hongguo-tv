package rocks.aston.hongguotv.platform.tvhome

import java.net.URI
import rocks.aston.hongguotv.core.model.Drama

data class HomeProgramLaunch(val seriesId: String, val title: String)
data class HomeChannelProgram(val seriesId: String, val title: String, val description: String, val poster: String)

/** Existing launcher limits/identities are intentionally independent of server pagination. */
object HomeChannelPolicy {
    const val MAX_PROGRAMS = 20
    fun validSeriesId(value: String?): Boolean = value != null && value.length in 1..32 && value != "0" && value.all { it in '0'..'9' }
    fun cleanText(value: String?, limit: Int): String = value.orEmpty().replace('\n', ' ').replace('\r', ' ').trim().take(limit)
    fun safeImageUrl(value: String?): String {
        if (value == null || value.length > 4096) return ""
        return try {
            val uri = URI(value.trim())
            if (uri.scheme.equals("https", true) && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null) uri.toString() else ""
        } catch (_: Exception) { "" }
    }
    fun programs(source: List<Drama>, suppressed: Set<String> = emptySet()): List<HomeChannelProgram> {
        val result = linkedMapOf<String, HomeChannelProgram>()
        // The old recommendation bridge supplied its first twenty cards only.
        for (item in source.take(MAX_PROGRAMS)) {
            val id = item.seriesId.trim()
            if (!validSeriesId(id) || id in result || id in suppressed) continue
            val poster = safeImageUrl(item.coverFallback).ifEmpty { safeImageUrl(item.cover) }
            if (poster.isEmpty()) continue
            result[id] = HomeChannelProgram(id, cleanText(item.title, 120), cleanText(item.intro, 320), poster)
        }
        return result.values.toList()
    }
}
