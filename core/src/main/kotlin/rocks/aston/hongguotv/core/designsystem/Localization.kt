package rocks.aston.hongguotv.core.designsystem

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap

class TvStrings internal constructor(
    val locale: String,
    private val entries: Map<String, String>,
    private val fallback: Map<String, String>,
    private val converter: TraditionalConverter?,
) {
    fun text(key: String, vararg arguments: Pair<String, Any?>): String {
        val template = entries[key] ?: fallback[key] ?: key
        if (arguments.isEmpty()) return template
        val values = arguments.toMap()
        return PLACEHOLDER.replace(template) { match ->
            values[match.groupValues[1]]?.toString() ?: ""
        }
    }

    /** Only display content is converted. Wire IDs, searches and saved data stay intact. */
    fun content(value: String): String = if (locale == "zh-TW") converter?.convert(value) ?: value else value

    private companion object {
        // Android uses ICU: both literal braces must be escaped, unlike permissive JVM parsing.
        val PLACEHOLDER = Regex("\\{([A-Za-z0-9_]+)\\}")
    }
}

val LocalTvStrings = staticCompositionLocalOf { TvStrings("zh-CN", emptyMap(), emptyMap(), null) }

internal object BundledTvStrings {
    private val catalogs = ConcurrentHashMap<String, Map<String, String>>()
    @Volatile private var traditional: TraditionalConverter? = null

    fun load(context: Context, requested: String): TvStrings {
        val locale = requested.takeIf { it in setOf("zh-CN", "zh-TW", "ja-JP") } ?: "zh-CN"
        fun catalog(tag: String): Map<String, String> = catalogs.getOrPut(tag) {
            context.assets.open("designsystem/locales/$tag.json").bufferedReader().use { reader ->
                Json.parseToJsonElement(reader.readText()).jsonObject.mapValues { it.value.jsonPrimitive.content }
            }
        }
        val converter = if (locale == "zh-TW") traditional ?: synchronized(this) {
            traditional ?: TraditionalConverter.load(
                context.assets.open("designsystem/chinese-content/s2twp.bin").use { it.readBytes() },
                context.assets.open("designsystem/chinese-content/index.json").bufferedReader().use { it.readText() },
            ).also { traditional = it }
        } else null
        return TvStrings(locale, catalog(locale), catalog("zh-CN"), converter)
    }
}

@Composable
internal fun TvLocaleProvider(locale: String, content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val strings = remember(context, locale) { BundledTvStrings.load(context, locale) }
    CompositionLocalProvider(LocalTvStrings provides strings, content = content)
}

@Composable
fun tvText(key: String, vararg arguments: Pair<String, Any?>): String = LocalTvStrings.current.text(key, *arguments)

@Composable
fun tvContent(value: String): String = LocalTvStrings.current.content(value)
