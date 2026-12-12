package rocks.aston.hongguotv.core.designsystem

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Offline OpenCC 1.4.2 s2twp display conversion using the preserved, licensed trie data. */
class TraditionalConverter private constructor(
    private val dictionaries: Map<String, Dictionary>,
    private val valueOffsets: IntArray,
    private val valueUnits: CharArray,
) {
    private data class Dictionary(val starts: IntArray, val terminal: IntArray, val edges: CharArray)
    private data class Match(val end: Int, val id: Int)
    private val cache = LinkedHashMap<String, String>()
    private var cachedCharacters = 0

    @Synchronized
    fun convert(input: String): String {
        if (input.isEmpty() || input.length > 8192) return input
        cache[input]?.let { return it }
        val normalized = replace(input) { text, position -> lookup("CJK_Compatibility_Ideographs", text, position) }
        val result = buildString {
            for (part in segments(normalized)) {
                val first = replace(part) { text, position ->
                    union(text, position) ?: lookup("STCharacters", text, position)
                }
                append(replace(first) { text, position ->
                    lookup("TWPhrases", text, position)
                        ?: lookup("TWVariantsPhrases", text, position)
                        ?: lookup("TWVariants", text, position)
                })
            }
        }
        val size = input.length + result.length
        while (cache.isNotEmpty() && (cache.size >= 256 || cachedCharacters + size > 65536)) {
            val oldest = cache.entries.first()
            cachedCharacters -= oldest.key.length + oldest.value.length
            cache.remove(oldest.key)
        }
        if (size <= 65536) { cache[input] = result; cachedCharacters += size }
        return result
    }

    private fun lookup(name: String, text: String, position: Int): Match? {
        val dictionary = dictionaries.getValue(name)
        var node = 0
        var best: Match? = null
        for (index in position until text.length) {
            val char = text[index]
            var low = dictionary.starts[node]
            var high = dictionary.starts[node + 1] - 1
            var found = -1
            while (low <= high) {
                val middle = (low + high) ushr 1
                val value = dictionary.edges[middle]
                when {
                    value == char -> { found = middle; break }
                    value < char -> low = middle + 1
                    else -> high = middle - 1
                }
            }
            if (found < 0) break
            node = found + 1
            if (dictionary.terminal[node] != 0) best = Match(index + 1, dictionary.terminal[node])
        }
        return best
    }

    private fun union(text: String, position: Int): Match? {
        val a = lookup("STPhrases", text, position)
        val b = lookup("STPhrases_GeneratedFromRegionalPhrases", text, position)
        return when { a == null -> b; b == null || a.end >= b.end -> a; else -> b }
    }

    private fun replace(text: String, match: (String, Int) -> Match?): String = buildString {
        var start = 0
        var position = 0
        while (position < text.length) {
            val found = match(text, position)
            if (found == null) position += unmatchedLength(text, position) else {
                append(text, start, position)
                append(valueUnits, valueOffsets[found.id - 1], valueOffsets[found.id] - valueOffsets[found.id - 1])
                position = found.end
                start = position
            }
        }
        append(text, start, text.length)
    }

    private fun segments(text: String): List<String> = buildList {
        var start = 0
        var position = 0
        while (position < text.length) {
            val found = union(text, position)
            if (found == null) position += unmatchedLength(text, position) else {
                if (start < position) add(text.substring(start, position))
                add(text.substring(position, found.end))
                position = found.end
                start = position
            }
        }
        if (start < text.length) add(text.substring(start))
    }

    /** Preserve complete ideographic description sequences and surrogate pairs. */
    private fun unmatchedLength(text: String, start: Int): Int {
        var position = start
        var remaining = 1
        while (position < text.length && remaining > 0) {
            val code = Character.codePointAt(text, position)
            val arity = when {
                code == 0x2ff2 || code == 0x2ff3 -> 3
                code in 0x2ff0..0x2ffd || code == 0x31ef -> 2
                code == 0x2ffe || code == 0x2fff -> 1
                else -> 0
            }
            remaining += arity - 1
            position += Character.charCount(code)
        }
        return if (remaining > 0) Character.charCount(Character.codePointAt(text, start)) else position - start
    }

    companion object {
        fun load(bytes: ByteArray, indexText: String): TraditionalConverter {
            val index = Json.parseToJsonElement(indexText).jsonObject
            fun JsonObject.number(key: String): Int = getValue(key).jsonPrimitive.int
            require(bytes.size >= 16 && index.number("format") == 1 && index.number("byteLength") == bytes.size)
            require(index.getValue("config").jsonPrimitive.content == "s2twp")
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(buffer.getInt(0) == 0x43434748 && buffer.getInt(4) == 1 && buffer.getInt(8) == bytes.size)
            fun table(item: JsonObject, width: Int): Pair<Int, Int> {
                val offset = item.number("offset")
                val length = item.number("length")
                require(offset >= 16 && offset % width == 0 && length > 0)
                require(offset.toLong() + length.toLong() * width <= bytes.size)
                return offset to length
            }
            fun integers(item: JsonObject): IntArray {
                val (offset, length) = table(item, 4)
                return IntArray(length) { buffer.getInt(offset + it * 4).also { value -> require(value >= 0) } }
            }
            fun characters(item: JsonObject): CharArray {
                val (offset, length) = table(item, 2)
                return CharArray(length) { buffer.getChar(offset + it * 2) }
            }
            val offsets = integers(index.getValue("valueOffsets").jsonObject)
            val units = characters(index.getValue("valueUnits").jsonObject)
            require(offsets.first() == 0 && offsets.last() <= units.size)
            require(offsets.asSequence().zipWithNext().all { (a, b) -> a <= b })
            val dicts = index.getValue("dicts").jsonObject
            val names = listOf("CJK_Compatibility_Ideographs", "STPhrases", "STPhrases_GeneratedFromRegionalPhrases", "STCharacters", "TWPhrases", "TWVariantsPhrases", "TWVariants")
            val dictionaries = names.associateWith { name ->
                val descriptor = dicts.getValue(name).jsonObject
                val starts = integers(descriptor.getValue("starts").jsonObject)
                val terminal = integers(descriptor.getValue("terminal").jsonObject)
                val edges = characters(descriptor.getValue("edges").jsonObject)
                require(starts.size == terminal.size + 1 && edges.size == terminal.size - 1)
                require(starts.first() == 0 && starts.last() == edges.size)
                require(starts.asSequence().zipWithNext().all { (a, b) -> a <= b })
                require(terminal.all { it < offsets.size })
                Dictionary(starts, terminal, edges)
            }
            return TraditionalConverter(dictionaries, offsets, units)
        }
    }
}
