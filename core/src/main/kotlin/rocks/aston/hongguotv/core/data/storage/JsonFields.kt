package rocks.aston.hongguotv.core.data.storage

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

internal fun JsonObject.text(name: String, default: String = ""): String =
    (get(name) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content ?: default
internal fun JsonObject.number(name: String, default: Long = 0): Long = (get(name) as? JsonPrimitive)?.longOrNull ?: default
internal fun JsonObject.decimal(name: String, default: Double = 0.0): Double = (get(name) as? JsonPrimitive)?.doubleOrNull ?: default
internal fun JsonObject.flag(name: String, default: Boolean = false): Boolean = (get(name) as? JsonPrimitive)?.booleanOrNull ?: default
internal fun JsonObject.obj(name: String): JsonObject = get(name) as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.array(name: String): JsonArray = get(name) as? JsonArray ?: JsonArray(emptyList())
internal fun JsonObject.fields(vararg values: Pair<String, JsonElement>): JsonObject = JsonObject(toMutableMap().apply { putAll(values) })
internal fun JsonObject.without(vararg names: String): JsonObject = JsonObject(filterKeys { it !in names })
internal fun validId(value: String): Boolean = value.isNotEmpty() && value.length <= 32 && value.all { it in '0'..'9' }
