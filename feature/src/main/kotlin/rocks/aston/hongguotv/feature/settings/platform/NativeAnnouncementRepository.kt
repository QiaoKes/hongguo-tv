package rocks.aston.hongguotv.feature.settings.platform

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.model.*
import java.math.BigInteger
import java.time.Instant

class NativeAnnouncementRepository(private val versionName: String, private val now: () -> Long = System::currentTimeMillis) : AnnouncementRepository {
    private val http = PublicUpdateHttp(versionName)
    private val mutex = Mutex()
    private var cached: List<Announcement> = emptyList()
    private var fetchedAt = 0L
    override suspend fun announcements(forceRefresh: Boolean): List<Announcement> = mutex.withLock {
        val time = now()
        if (!forceRefresh && fetchedAt > 0 && time >= fetchedAt && time - fetchedAt < 5 * 60 * 1000) return@withLock cached
        withContext(Dispatchers.IO) {
            for (base in listOf("https://ghfast.top/https://raw.githubusercontent.com/aston314/hongguo-tv-releases/main", "https://raw.githubusercontent.com/aston314/hongguo-tv-releases/main")) {
                try {
                    val body = http.read("$base/announcements.json", 128 * 1024)
                    val items = parseAnnouncements(body, versionName, Instant.ofEpochMilli(time))
                    cached = items; fetchedAt = time
                    return@withContext items
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { /* Invalid HTML/schema/time and transport failure all try the next public source. */ }
            }
            // Match the old non-interrupting announcement service: retain the last valid snapshot.
            cached
        }
    }
}

internal fun parseAnnouncements(bytes: ByteArray, currentVersion: String, now: Instant): List<Announcement> {
    require(bytes.isNotEmpty() && bytes.size <= 128 * 1024)
    val root = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
    require(root["schema"]?.jsonPrimitive?.intOrNull == 1 && root["channel"]?.jsonPrimitive?.content == "stable")
    val seen = mutableSetOf<String>()
    return root["items"]?.jsonArray.orEmpty().mapNotNull { value ->
        val item = value as? JsonObject ?: return@mapNotNull null
        fun string(key: String) = (item[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val id = string("id")
        val title = string("title")
        if (id.isEmpty() || title.isEmpty() || item["enabled"]?.jsonPrimitive?.booleanOrNull != true || id in seen) return@mapNotNull null
        val platforms = item["platforms"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content.trim().lowercase() }
        if (platforms.isNotEmpty() && platforms.none { it == "all" || it == "android" }) return@mapNotNull null
        if (!versionBefore(currentVersion, string("before_version"))) return@mapNotNull null
        val published = string("published_at").takeIf(String::isNotEmpty)?.let { runCatching { Instant.parse(it) }.getOrNull() ?: return@mapNotNull null }
        val expires = string("expires_at").takeIf(String::isNotEmpty)?.let { runCatching { Instant.parse(it) }.getOrNull() ?: return@mapNotNull null }
        if (published?.isAfter(now) == true || expires?.let { !it.isAfter(now) } == true) return@mapNotNull null
        val action = (item["action"] as? JsonObject)?.let { objectValue ->
            val type = objectValue["type"]?.jsonPrimitive?.contentOrNull?.trim()
            val minimum = objectValue["min_revision"]?.jsonPrimitive?.contentOrNull
            val revision = minimum?.toBigIntegerOrNull()
            if (minimum != null && (revision == null || revision < BigInteger.ZERO || revision > BigInteger("9007199254740991"))) null
            else when (type) {
                "check_update" -> AnnouncementAction(AnnouncementActionKind.CHECK_APP_UPDATE, objectValue["label"]?.jsonPrimitive?.contentOrNull.orEmpty().trim(), minimum)
                "repair_playback" -> AnnouncementAction(AnnouncementActionKind.OPEN_RULES, objectValue["label"]?.jsonPrimitive?.contentOrNull.orEmpty().trim(), minimum)
                else -> null
            }
        }
        seen += id
        Announcement(id, title, string("summary"), string("body"), when (string("level")) { "warning" -> AnnouncementLevel.WARNING; "critical" -> AnnouncementLevel.CRITICAL; else -> AnnouncementLevel.INFO }, published?.toEpochMilli(), item["dismissible"]?.jsonPrimitive?.booleanOrNull ?: true, action)
    }.sortedByDescending { it.publishedAtMs ?: 0L }
}

internal fun versionBefore(current: String, before: String): Boolean {
    if (current.isBlank() || before.isBlank()) return true
    fun parts(value: String) = value.trim().removePrefix("v").substringBefore('-').split('.').map { it.takeIf { text -> text.isNotEmpty() && text.all(Char::isDigit) }?.toBigIntegerOrNull() }
    val left = parts(current); val right = parts(before)
    if (left.any { it == null } || right.any { it == null }) return true
    for (index in 0 until maxOf(left.size, right.size)) {
        val compare = (left.getOrNull(index) ?: BigInteger.ZERO).compareTo(right.getOrNull(index) ?: BigInteger.ZERO)
        if (compare != 0) return compare < 0
    }
    return false
}
