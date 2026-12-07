// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.serialization.json.*
import java.net.URI
import java.util.Base64
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun le32(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
internal fun readLe32(bytes: ByteArray, offset: Int = 0): Int = ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
internal fun unsigned(value: Int): Long = value.toLong() and 0xffffffffL

internal object RuleLimits {
    const val SCRIPT = 1024 * 1024
    const val PROFILE = 256 * 1024
    const val MANIFEST = 8192
    const val REQUEST = 16 * 1024
    const val RESULT = 256 * 1024
    const val HTTP_BODY = 5 * 1024 * 1024
    const val HTTP_REQUESTS = 24
}

/** Anonymous playback requests never share account cookies, headers or an authenticated client. */
class RuleHttpRequest(val method: String, val url: String, val headers: Map<String, String>, val body: ByteArray, val timeoutMs: Long, val isCancelled: () -> Boolean = { false }) {
    override fun toString(): String = "RuleHttpRequest(method=$method, redacted=true)"
}
class RuleHttpResponse(val status: Int, val body: ByteArray, val cookies: Map<String, String> = emptyMap(), val retryAfter: Boolean = false, val location: String = "") {
    override fun toString(): String = "RuleHttpResponse(status=$status, redacted=true)"
}
fun interface RuleHttpTransport { fun execute(request: RuleHttpRequest): RuleHttpResponse }

internal enum class RuleFaultKind { INPUT, BUSINESS, UPSTREAM, EXECUTION, ABI, VALIDATION, STORAGE }
internal class RuleFault(val kind: RuleFaultKind, val code: String, val stage: String = "resolver_js") : Exception(code)
internal data class RuleRequest(val vid: String, val codecMode: String, val contentType: String) {
    fun json(): String {
        if (!Regex("[0-9]{1,32}").matches(vid) || !Regex("[0-9]{1,16}").matches(contentType)) throw RuleFault(RuleFaultKind.INPUT, "INVALID_REQUEST")
        return RuleJson.canonical(buildJsonObject { put("vid", vid); put("codec_mode", codecMode); put("content_type", contentType) }).also { require(it.toByteArray().size <= RuleLimits.REQUEST) }
    }
}
internal data class RuleOption(val url: String, val backupUrls: List<String>, val key: ByteArray, val codec: String, val width: Int, val height: Int, val quality: String, val durationSeconds: Long)
internal interface RuleRuntime : AutoCloseable { suspend fun resolve(request: RuleRequest): List<RuleOption> }

internal fun decodeRuleOptions(text: String): List<RuleOption> {
    try {
        val root = RuleJson.parse(text.toByteArray(), RuleLimits.RESULT).obj("options", "error_code", "error_stage")
        val error = (root["error_code"] as? JsonPrimitive)?.content.orEmpty()
        if (error.isNotEmpty()) {
            val stage = root.string("error_stage")
            require(Regex("[A-Z0-9_]{1,64}").matches(error) && Regex("[a-z_]{1,40}").matches(stage))
            val kind = when {
                error == "RESOLVER_SCRIPT_FAILED" -> RuleFaultKind.EXECUTION
                error.startsWith("INVALID_") -> RuleFaultKind.INPUT
                error.contains("BUSINESS") || error.contains("LOCKED") || error.contains("PERMISSION") -> RuleFaultKind.BUSINESS
                else -> RuleFaultKind.UPSTREAM
            }
            throw RuleFault(kind, error, stage)
        }
        val rows = root.array("options"); require(rows.size in 1..32)
        return rows.map { element ->
            val row = element.obj("URL", "BackupURLs", "Key", "Codec", "Width", "Height", "Quality", "Duration")
            val url = row.string("URL"); require(validMediaUrl(url))
            val rawBackups = row["BackupURLs"]
            require(rawBackups == null || rawBackups == JsonNull || rawBackups is JsonArray)
            val backups = (rawBackups as? JsonArray).orEmpty().map { (it as JsonPrimitive).takeIf { p -> p.isString }?.content ?: error("backup_type") }
            require(backups.size <= 2 && backups.distinct().size == backups.size && backups.none { it == url } && backups.all(::validMediaUrl))
            val key = when (val value = row["Key"]) { JsonNull, null -> byteArrayOf(); is JsonPrimitive -> { require(value.isString); Base64.getDecoder().decode(value.content) }; else -> error("key_type") }; require(key.size <= 128)
            val codec = row.string("Codec"); val quality = row.string("Quality"); val width = if ("Width" in row) row.int("Width") else 0; val height = if ("Height" in row) row.int("Height") else 0; val duration = if ("Duration" in row) row.long("Duration") else 0L
            require(codec.isNotBlank() && quality.isNotBlank() && width >= 0 && height >= 0 && duration >= 0)
            RuleOption(url, backups, key, codec, width, height, quality, duration)
        }
    } catch (e: RuleFault) { throw e } catch (_: Exception) { throw RuleFault(RuleFaultKind.ABI, "RESOLVER_RESULT_REJECTED") }
}

internal fun validMediaUrl(raw: String): Boolean = raw.length <= 8192 && raw.toByteArray().size <= 8192 && runCatching { val u = URI(raw); u.scheme == "https" && !u.host.isNullOrEmpty() && u.rawUserInfo == null && u.rawFragment == null }.getOrDefault(false)
internal fun validRuleHttpUrl(raw: String): Boolean = runCatching {
    val u = URI(raw); val host = u.host?.lowercase()?.trimEnd('.').orEmpty()
    u.scheme == "https" && u.rawUserInfo == null && u.rawFragment == null && (u.port == -1 || u.port == 443) && listOf("fqnovel.com", "snssdk.com").any { host == it || host.endsWith(".$it") }
}.getOrDefault(false)
internal val ruleCookieNames = setOf("install_id", "ttreq", "store-region", "store-region-src")
