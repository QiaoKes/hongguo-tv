package rocks.aston.hongguotv.feature.player

import rocks.aston.hongguotv.core.model.Drama
import rocks.aston.hongguotv.core.model.AppFailure
import rocks.aston.hongguotv.core.model.PlaybackSourceIdentity

enum class PlayerEndPromptKind { RESERVATION, FOLLOW }
data class PlayerEndPrompt(
    val source: PlaybackSourceIdentity,
    val kind: PlayerEndPromptKind,
    val drama: Drama,
    val seasonLabel: String = "",
    val busy: Boolean = false,
    val failure: AppFailure? = null,
)

internal fun endFollowEligible(drama: Drama): Boolean {
    if (drama.followed || drama.followingUpdate) return false
    val status = drama.seriesStatus.orEmpty().trim().lowercase()
    if (status == "1" || Regex("ended|finished|complete|已完结|完结|已结束").containsMatchIn(status)) return false
    return status == "0" || Regex("ongoing|serial|updating|连载|更新中").containsMatchIn(status)
}

/** The completed drama's related list is the offer; a fresh home feed is unrelated. */
internal fun endRecommendationItems(rows: List<Drama>, seriesId: String): List<Drama> =
    rows.asSequence()
        .filter { it.seriesId.isNotBlank() && it.seriesId != seriesId && it.title.isNotBlank() && !it.upcoming && it.playable != false }
        .distinctBy { it.seriesId }
        .take(20)
        .toList()
