// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.serialization.json.*

/** Strict, bounded JSON for signed artifacts. Reject duplicates before any map can erase them. */
internal object RuleJson {
    val json = Json { ignoreUnknownKeys = false; isLenient = false; allowSpecialFloatingPointValues = false }

    fun parse(bytes: ByteArray, limit: Int, depthLimit: Int = 16): JsonElement {
        require(bytes.isNotEmpty() && bytes.size <= limit) { "json_size_rejected" }
        val text = bytes.toString(Charsets.UTF_8)
        require(text.toByteArray().contentEquals(bytes)) { "json_utf8_rejected" }
        return Parser(text, depthLimit).parse()
    }

    private class Parser(val text: String, val depthLimit: Int) {
        var index = 0
        fun space() { while (index < text.length && text[index] in " \r\n\t") index++ }
        fun parse(): JsonElement { val value = value(0); space(); require(index == text.length); return value }
        fun value(depth: Int): JsonElement {
            require(depth <= depthLimit); space(); require(index < text.length)
            return when (text[index]) {
                '{' -> {
                    index++; space(); val values = linkedMapOf<String, JsonElement>()
                    if (take('}')) JsonObject(values) else {
                        do { space(); val key = string(); require(!values.containsKey(key)); space(); require(take(':')); values[key] = value(depth + 1); space() } while (take(','))
                        require(take('}')); JsonObject(values)
                    }
                }
                '[' -> {
                    index++; space(); val values = mutableListOf<JsonElement>()
                    if (take(']')) JsonArray(values) else { do { values += value(depth + 1); space() } while (take(',')); require(take(']')); JsonArray(values) }
                }
                '"' -> JsonPrimitive(string())
                else -> {
                    val start = index
                    while (index < text.length && text[index] !in " \r\n\t,]}") index++
                    val token = text.substring(start, index)
                    require(token in listOf("null", "true", "false") || Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?").matches(token))
                    json.parseToJsonElement(token)
                }
            }
        }
        fun take(char: Char): Boolean { if (index < text.length && text[index] == char) { index++; return true }; return false }
        fun string(): String {
            require(index < text.length && text[index] == '"'); val start = index++
            while (index < text.length) {
                val c = text[index++]
                require(c.code >= 32)
                if (c == '"') return json.parseToJsonElement(text.substring(start, index)).jsonPrimitive.content.also { decoded ->
                    decoded.forEachIndexed { i, char ->
                        if (char.isHighSurrogate()) require(i + 1 < decoded.length && decoded[i + 1].isLowSurrogate())
                        if (char.isLowSurrogate()) require(i > 0 && decoded[i - 1].isHighSurrogate())
                    }
                }
                if (c == '\\') { require(index < text.length); val escaped = text[index++]; require(escaped in "\"\\/bfnrtu"); if (escaped == 'u') { require(index + 4 <= text.length); require(text.substring(index, index + 4).all { it in "0123456789abcdefABCDEF" }); index += 4 } }
            }
            error("json_string_rejected")
        }
    }

    /** Go encoding/json canonical string rules, required by the existing signed channel. */
    fun canonical(value: JsonElement): String = when (value) {
        is JsonObject -> value.entries.joinToString(",", "{", "}") { quote(it.key) + ":" + canonical(it.value) }
        is JsonArray -> value.joinToString(",", "[", "]") { canonical(it) }
        is JsonPrimitive -> if (value.isString) quote(value.content) else value.toString()
    }
    fun quote(value: String): String = buildString {
        append('"')
        value.forEach { c -> when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\b' -> append("\\b"); '\u000c' -> append("\\f"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            '<', '>', '&', '\u2028', '\u2029' -> append("\\u%04x".format(c.code))
            else -> if (c.code < 32) append("\\u%04x".format(c.code)) else append(c)
        } }
        append('"')
    }
}

internal fun JsonElement.obj(vararg allowed: String): JsonObject = (this as? JsonObject ?: error("object_required")).also { value -> require(value.keys.all { it in allowed }) { "unknown_field" } }
internal fun JsonObject.string(key: String): String = (getValue(key) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("string_required")
internal fun JsonObject.long(key: String): Long = (getValue(key) as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: error("integer_required")
internal fun JsonObject.int(key: String): Int = long(key).also { require(it in Int.MIN_VALUE..Int.MAX_VALUE) }.toInt()
internal fun JsonObject.boolean(key: String): Boolean = (getValue(key) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: error("boolean_required")
internal fun JsonObject.array(key: String): JsonArray = getValue(key) as? JsonArray ?: error("array_required")
internal fun String.unhex(): ByteArray { require(length % 2 == 0 && all { it in "0123456789abcdefABCDEF" }); return chunked(2).map { it.toInt(16).toByte() }.toByteArray() }
internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 255) }
