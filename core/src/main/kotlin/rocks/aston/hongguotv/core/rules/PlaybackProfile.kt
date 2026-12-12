// SPDX-License-Identifier: GPL-3.0-only
// Schema adapted from miaoxiaohu/hongguoTV@312e7f2 PlaybackProfile.kt.
package rocks.aston.hongguotv.core.rules

import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.network.NetworkCrypto
import rocks.aston.hongguotv.core.network.PassportPrimitives
import rocks.aston.hongguotv.core.network.ProfilePrimitives
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.util.Base64

internal data class ProfileGate(val host: String, val hosts: List<String>, val path: String, val userAgent: String)
internal data class ProfileProcess(val nonce: String, val startedMs: Long, val nowMs: Long, val launch: Int, val pid: Int)
internal data class ProfileSignature(val query: String, val headers: Map<String, String>)
internal data class ProfileField(val tag: Int, val type: String, val reference: String?, val literal: Any?)
internal data class ProfileQueryField(val key: String, val value: String, val whenValue: String)

internal class PlaybackProfile private constructor(
    val revision: Long,
    val modelGate: ProfileGate,
    val tabGate: ProfileGate,
    private val deviceLevel: Int,
    private val deviceFields: List<ProfileQueryField>,
    private val tabFields: List<ProfileQueryField>,
    private val modelBody: String,
    private val magic: ByteArray,
    private val license: String,
    private val signKey: ByteArray,
    private val sbox: ByteArray,
    private val flags: ByteArray,
    private val tables: List<Pair<String, List<ProfileField>>>,
) {
    fun query(identity: Map<String, String>, id: String, tab: Boolean): List<Pair<String, String>> {
        val values = identity + mapOf("id" to id, "device_level" to deviceLevel.toString())
        return (deviceFields + if (tab) tabFields else emptyList()).mapNotNull { field ->
            if (field.whenValue == "rom" && !tab) return@mapNotNull null
            val value = reference(field.value)?.let { values[it].orEmpty() } ?: field.value
            if (field.whenValue == "nonEmpty" && value.isEmpty()) null else field.key to value
        }
    }

    fun body(id: String, contentType: String): ByteArray {
        require(Regex("[0-9]{1,32}").matches(id) && Regex("[0-9]{1,16}").matches(contentType))
        val text = modelBody.replace("\${id}", id).replace("\${content_type}", contentType).replace("\${device_level}", deviceLevel.toString())
        require(!text.contains("\${"))
        val body = RuleJson.parse(text.toByteArray(), 8192) as JsonObject
        val ids = body["mixed_video_id_map"] as? JsonObject ?: error("mixed_ids_required")
        require(ids.size == 1 && (ids[contentType] as? JsonArray)?.let { it.size == 1 && it[0] == JsonPrimitive(id) } == true)
        return text.toByteArray()
    }

    fun sign(pairs: List<Pair<String, String>>, body: ByteArray, stampMs: Long, random: IntArray, process: ProfileProcess, checkActive: () -> Unit = {}): ProfileSignature {
        require(random.size == 4 && stampMs >= 0)
        val ts = (stampMs / 1000).toInt(); val m = NetworkCrypto.hash("md5", body)
        var query = ""; var q = byteArrayOf(); var matched = false
        for (offset in 0 until 1024) {
            checkActive()
            query = (pairs.map { (key, value) -> key + "=" + escape(value) } + "_rticket=${stampMs + offset}").joinToString("&")
            q = NetworkCrypto.hash("sm3", query.toByteArray())
            if (PassportPrimitives.iv(le32(ts), PassportPrimitives.iv(m, PassportPrimitives.iv(q, 0x20230928))) and 15 == 12) { matched = true; break }
        }
        require(matched) { "signature_tuning_rejected" }
        val f13 = ProfilePrimitives.f13(q, m, ts)
        val token = if (process.nonce.length == 25 && process.nonce.startsWith("A")) process.nonce else "A" + (process.nonce + "A".repeat(24)).take(24)
        val values = mutableMapOf<String, Any>()
        pairs.forEach { values[it.first] = it.second }
        values.putAll(mapOf("ts" to unsigned(ts), "nowMs" to process.nowMs, "processStarted" to process.startedMs, "rand" to unsigned(random[0]), "envLaunch" to unsigned(process.launch), "envPid" to unsigned(process.pid), "f13" to f13, "query6" to q.copyOf(6), "secToken" to token, "magic" to magic, "license" to license, "flags" to flags))
        tables.forEach { (name, fields) -> values[name] = encode(fields, values) }
        val message = values.getValue("message") as ByteArray; require(message.size >= 4)
        val hash = NetworkCrypto.hash("sm3", signKey + le32(random[1]) + signKey)
        val high = (random[1] ushr 16) and 255
        val seed = le32((((high shl 11) or (random[1] ushr 24)) xor (high ushr 5) xor high).inv())
        val transformed = (flags + PassportPrimitives.xmXor(message, hash)).reversedArray()
        transformed.indices.forEach { transformed[it] = (transformed[it].toInt() xor seed[it.inv() and 3].toInt()).toByte() }
        val check = 0x18000001 or ((q[0].toInt() and 63) shl 14) or ((f13[0].toInt() and 63) shl 8)
        val packed = byteArrayOf(0xca.toByte()) + le32(random[2]) + le32(check) + transformed + le32(random[1]).copyOfRange(2, 4)
        val encrypted = ProfilePrimitives.aes(packed, ts, NetworkCrypto.hash("md5", signKey.copyOf(16)), NetworkCrypto.hash("md5", signKey.copyOfRange(16, 32)), sbox)
        val prefix = le32(5) + magic; val time = le32(ts)
        prefix.indices.forEach { prefix[it] = (prefix[it].toInt() xor time[it and 3].toInt()).toByte() }
        val wire = prefix + byteArrayOf(random[1].toByte(), (random[1] ushr 8).toByte(), 0, 1) + encrypted
        return ProfileSignature(query, mapOf("X-Khronos" to unsigned(ts).toString(), "X-Helios" to ProfilePrimitives.helios(ts, random[3], license), "X-Medusa" to Base64.getEncoder().encodeToString(wire)))
    }

    private fun encode(fields: List<ProfileField>, values: Map<String, Any>): ByteArray {
        val out = ByteArrayOutputStream()
        fun varint(value: Long) { var n = value; while (java.lang.Long.compareUnsigned(n, 127) > 0) { out.write(n.toInt() or 128); n = n ushr 7 }; out.write(n.toInt()) }
        fields.forEach { field ->
            val value = field.reference?.let { values[it] } ?: field.literal
            when (field.type) {
                "sint" -> { val n = value as Long; varint((field.tag shl 3).toLong()); varint((n shl 1) xor (n shr 63)) }
                "float" -> { varint(((field.tag shl 3) or 5).toLong()); out.write(le32((value as Double).toFloat().toRawBits())) }
                "string", "bytes" -> {
                    val bytes = if (field.type == "string") (value as String).toByteArray() else value as ByteArray
                    require(bytes.size <= 16 * 1024 - out.size() - 8)
                    if (bytes.isNotEmpty()) { varint(((field.tag shl 3) or 2).toLong()); varint(bytes.size.toLong()); out.write(bytes) }
                }
                else -> error("field_type_rejected")
            }
            require(out.size() <= 16 * 1024)
        }
        return out.toByteArray()
    }

    companion object {
        const val VERSION = "2026.11.25.1"
        private val refs = mapOf("ts" to "sint", "nowMs" to "sint", "processStarted" to "sint", "rand" to "sint", "envLaunch" to "sint", "envPid" to "sint", "f13" to "bytes", "query6" to "bytes", "secToken" to "string", "magic" to "bytes", "license" to "string", "flags" to "bytes", "device" to "bytes", "env" to "bytes", "envSub13" to "bytes", "nested" to "bytes", "device_id" to "string", "version_name" to "string", "device_type" to "string", "device_brand" to "string", "os_version" to "string", "channel" to "string")
        private val queryRefs = setOf("cdid", "iid", "device_id", "klink_egdi", "id", "device_level")
        private fun reference(value: String): String? = if (value.startsWith("\${") && value.endsWith('}')) value.substring(2, value.length - 1) else null
        private fun escape(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20").replace("%2A", "*").replace("%7E", "~")

        fun parse(bytes: ByteArray, checkActive: () -> Unit = {}): PlaybackProfile {
            try {
                checkActive()
                val p = RuleJson.parse(bytes, RuleLimits.PROFILE).obj("schema", "revision", "updatedAt", "note", "v5")
                require(p.int("schema") == 1 && p.long("revision") in 1..9007199254740991)
                p.string("updatedAt"); p.string("note")
                val v = p.getValue("v5").obj("magic", "license", "signKey", "sbox", "headers", "deviceLevel", "medusa", "gates", "deviceProfile", "tabQuery", "modelBody")
                fun hex(o: JsonObject, key: String, size: Int) = o.string(key).unhex().also { require(it.size == size) }
                val magic = hex(v, "magic", 16); val signKey = hex(v, "signKey", 32); val sbox = hex(v, "sbox", 1024)
                val license = v.string("license"); require(Regex("[0-9]{1,20}").matches(license))
                val level = v.int("deviceLevel"); require(level in 0..5)
                val headers = v.array("headers").map { it.jsonPrimitive.content }; require(headers.size == 3 && headers.toSet() == setOf("x-khronos", "x-helios", "x-medusa"))
                val gates = v.getValue("gates").obj("model", "tab")
                fun gate(key: String): ProfileGate {
                    val g = gates.getValue(key).obj("host", "hosts", "path", "userAgent")
                    val host = (g["host"] as? JsonPrimitive)?.content.orEmpty(); val hosts = (g["hosts"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
                    require(if (key == "model") host.isNotEmpty() && hosts.isEmpty() else host.isEmpty() && hosts.size in 1..3)
                    require((if (host.isNotEmpty()) listOf(host) else hosts).all { Regex("(?:[a-z0-9-]+\\.)*(?:fqnovel|snssdk)\\.com").matches(it) })
                    val path = g.string("path")
                    val route = if (key == "model") Regex("/novel/player/multi_video_model/player/v[1-9][0-9]?")
                        else Regex("/reading/bookapi/video_tab/multi_video_model/v[1-9][0-9]?/")
                    require(route.matches(path))
                    val ua = g.string("userAgent"); require(ua.isNotEmpty() && ua.toByteArray().size <= 512 && ua.none { it in "\r\n" })
                    return ProfileGate(host, hosts, path, ua)
                }
                fun query(key: String): List<ProfileQueryField> {
                    val fields = v.getValue(key).obj("fields").array("fields"); require(fields.size in 1..64)
                    val seen = mutableSetOf<String>()
                    return fields.map { item ->
                        val f = item.obj("key", "value", "when"); val name = f.string("key"); val value = f.string("value"); val whenValue = f.string("when")
                        require(Regex("[a-z0-9_]{1,40}").matches(name) && name != "_rticket" && seen.add(name) && value.toByteArray().size <= 1024 && value.none { it in "\r\n" })
                        require(whenValue in setOf("always", "rom", "nonEmpty"))
                        val ref = reference(value); require(if (ref == null) !value.contains("\${") else ref in queryRefs)
                        ProfileQueryField(name, value, whenValue)
                    }
                }
                val device = query("deviceProfile"); val tab = query("tabQuery"); val names = device.map { it.key }.toSet()
                require(names.containsAll(setOf("cdid", "iid", "device_id", "version_name", "device_type", "device_brand", "os_version", "channel")))
                device.filter { it.key in setOf("device_id", "iid", "cdid") }.forEach { require(it.value == "\${${it.key}}") }
                require(tab.none { it.key in names } && tab.any { it.key == "video_id" && it.value == "\${id}" })
                val medusa = v.getValue("medusa").obj("flags", "device", "env", "envSub13", "nested", "message")
                val flags = hex(medusa, "flags", 8)
                val available = refs.keys.minus(setOf("device", "env", "envSub13", "nested")).toMutableSet()
                val tables = listOf("device", "envSub13", "env", "nested", "message").map { name ->
                    val rows = medusa.array(name); require(rows.size in 1..96); val tags = mutableSetOf<Int>()
                    val fields = rows.map { item ->
                        val f = item.obj("tag", "type", "value"); val tag = f.int("tag"); val type = f.string("type"); val raw = f.getValue("value") as? JsonPrimitive ?: error("field_literal_rejected")
                        require(tag in 1..2047 && tags.add(tag))
                        val ref = if (raw.isString) reference(raw.content) else null
                        val literal: Any? = if (ref != null) { require(ref in available && refs[ref] == type); null } else when (type) {
                            "sint" -> { require(!raw.isString); (raw.longOrNull ?: error("sint_required")).also { require(it in -4503599627370495..4503599627370495) } }
                            "float" -> { require(!raw.isString); (raw.doubleOrNull ?: error("float_required")).also { require(it.isFinite() && kotlin.math.abs(it) <= Float.MAX_VALUE) } }
                            "string" -> { require(raw.isString && raw.content.toByteArray().size <= 4096 && !raw.content.contains("\${")); raw.content }
                            "bytes" -> { require(raw.isString && raw.content.length <= 8192); raw.content.unhex() }
                            else -> error("field_type_rejected")
                        }
                        ProfileField(tag, type, ref, literal)
                    }
                    available += name; name to fields
                }
                val modelBody = v.string("modelBody"); require(modelBody.toByteArray().size <= 8192 && listOf("\${id}", "\${device_level}", "\${content_type}").all(modelBody::contains))
                val result = PlaybackProfile(p.long("revision"), gate("model"), gate("tab"), level, device, tab, modelBody, magic, license, signKey, sbox, flags, tables)
                result.body("123", "1004")
                repeat(4) { i ->
                    val stamp = 1800000000000L + i * 1000
                    listOf(true, false).forEach { isTab -> result.sign(result.query(mapOf("device_id" to "123", "iid" to "456", "cdid" to "synthetic"), "789", isTab), byteArrayOf(), stamp, intArrayOf(1,2,3,4), ProfileProcess("A" + "B".repeat(24), stamp, stamp, 110, 11001), checkActive) }
                }
                return result
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { throw RuleFault(RuleFaultKind.VALIDATION, "PROFILE_REJECTED", "profile") }
        }
    }
}
