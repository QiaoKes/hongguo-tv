// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RulesCompatibilityTest {
    private fun asset(name: String): ByteArray = File("src/main/assets/rules/$name").readBytes()
    private fun fixture(name: String): ByteArray = checkNotNull(javaClass.getResourceAsStream("/rules/$name")).use { it.readBytes() }

    @Test fun jsonProfilePassesOriginalIndependentOfficialVectors() {
        val profile = PlaybackProfile.parse(asset("profile.json"))
        val rows = RuleJson.parse(fixture("signing-v5-official.json"), 256 * 1024).jsonArray
        assertEquals(4, rows.size)
        rows.forEach { element ->
            val row = element.jsonObject
            val stamp = row["stamp"]?.jsonPrimitive?.longOrNull?.takeIf { it != 0L } ?: row.long("ts") * 1000
            val query = row.string("query")
            val values = row.getValue("values").jsonObject
            val pairs = query.substringBefore("&_rticket=").split('&').map { val key = it.substringBefore('='); key to values.getValue(key).jsonPrimitive.content }
            val actual = profile.sign(pairs, byteArrayOf(), stamp, IntArray(4) { Int.MIN_VALUE }, ProfileProcess("synthetic", 1800000000000, 1800000000000, 110, 11001))
            assertEquals(query, actual.query); assertEquals(row.string("medusa"), actual.headers["X-Medusa"]); assertEquals(row.string("helios"), actual.headers["X-Helios"])
        }
        assertTrue(profile.body("7704857946630409240", "1003").toString(Charsets.UTF_8).contains("\"1003\":[\"7704857946630409240\"]"))
    }

    @Test fun upstreamMyDouyinProfileRemainsParserCompatible() {
        val profile = PlaybackProfile.parse(fixture("profile-mydouyin-v5-upstream.json"))
        assertEquals(2L, profile.revision)
        assertEquals("api5-normal-sinfonlineb.fqnovel.com", profile.modelGate.host)
        assertEquals("/novel/player/multi_video_model/player/v1", profile.modelGate.path)
        assertEquals("/reading/bookapi/video_tab/multi_video_model/v1/", profile.tabGate.path)
        val query = profile.query(
            mapOf("cdid" to "synthetic-cdid", "iid" to "123456", "device_id" to "789012"),
            "7704857946630409240",
            false,
        )
        assertEquals("xiaomi_8662_64", query.first { it.first == "channel" }.second)
        assertEquals("1200*2670", query.first { it.first == "resolution" }.second)
        assertEquals("23127PN0CC", query.first { it.first == "device_type" }.second)
        assertEquals("789012", query.first { it.first == "device_id" }.second)
        assertFalse(query.any { it.first == "rom_version" })
        assertTrue(query.none { it.first == "video_id" })
        val tabQuery = profile.query(
            mapOf("cdid" to "synthetic-cdid", "iid" to "123456", "device_id" to "789012"),
            "7704857946630409240",
            true,
        )
        assertEquals("7704857946630409240", tabQuery.first { it.first == "video_id" }.second)
        assertEquals("789012", tabQuery.first { it.first == "device_id" }.second)
        val signed = profile.sign(
            query,
            byteArrayOf(),
            1800000000000L,
            intArrayOf(1, 2, 3, 4),
            ProfileProcess("A" + "B".repeat(24), 1800000000000L, 1800000000000L, 110, 11001),
        )
        assertTrue(signed.query.contains("channel=xiaomi_8662_64"))
        assertTrue(signed.headers.getValue("X-Medusa").isNotEmpty())
        assertEquals("1800000000", signed.headers.getValue("X-Khronos"))
    }

    @Test fun signedProfileCanSelectOnlyBoundedVersionsOfTheSameRoutes() {
        val original = asset("profile.json").toString(Charsets.UTF_8)
        val model = "/novel/player/multi_video_model/player/v1"
        val tab = "/reading/bookapi/video_tab/multi_video_model/v1/"
        val updated = PlaybackProfile.parse(original.replace(model, model + "2").replace(tab, tab.replace("v1", "v99")).toByteArray())
        assertEquals(model + "2", updated.modelGate.path)
        assertEquals(tab.replace("v1", "v99"), updated.tabGate.path)
        for (path in listOf(model, tab)) {
            for (invalid in listOf("v0", "v01", "v100", "v1?x", "v2/a", "../v2")) {
                assertThrows(RuleFault::class.java) { PlaybackProfile.parse(original.replace(path, path.replace("v1", invalid)).toByteArray()) }
            }
            val other = if (path == model) tab else model
            assertThrows(RuleFault::class.java) { PlaybackProfile.parse(original.replace(path, other).toByteArray()) }
            assertThrows(RuleFault::class.java) { PlaybackProfile.parse(original.replace(path, if (path == model) "$path/" else path.dropLast(1)).toByteArray()) }
        }
    }

    @Test fun profileRejectsDuplicateUnknownForwardReferenceAndBadHost() {
        val valid = asset("profile.json").toString(Charsets.UTF_8)
        for (invalid in listOf(valid.replaceFirst("\"schema\": 1", "\"schema\": 1,\"schema\":1"), valid.replaceFirst("\"schema\": 1", "\"unexpected\":true,\"schema\":1"), valid.replaceFirst("api5-normal-sinfonlineb.fqnovel.com", "evil.example"))) {
            try { PlaybackProfile.parse(invalid.toByteArray()); fail("invalid profile accepted") } catch (error: RuleFault) { assertEquals("PROFILE_REJECTED", error.code) }
        }
    }

    @Test fun wirePreservesUppercaseKeysBase64KeysAndOrderedBackups() {
        val text = """{"options":[{"URL":"https://cdn.example/a","BackupURLs":["https://cdn.example/b","https://cdn.example/c"],"Key":"AQID","Codec":"h264","Width":1080,"Height":1920,"Quality":"1080p","Duration":12}]}"""
        val option = decodeRuleOptions(text).single()
        assertArrayEquals(byteArrayOf(1,2,3), option.key); assertEquals(listOf("https://cdn.example/b", "https://cdn.example/c"), option.backupUrls)
        try { decodeRuleOptions(text.replace("\"AQID\"", "[1,2,3]")); fail("array key accepted") } catch (error: RuleFault) { assertEquals(RuleFaultKind.ABI, error.kind) }
        try { decodeRuleOptions("""{"error_code":"VIDEO_MODEL_BUSINESS","error_stage":"multi_video_model"}"""); fail("business error swallowed") } catch (error: RuleFault) { assertEquals(RuleFaultKind.BUSINESS, error.kind) }
    }

    @Test fun httpAndUpdateUrlPoliciesStaySeparate() {
        assertTrue(validRuleHttpUrl("https://api.fqnovel.com/v1/"))
        for (url in listOf("http://api.fqnovel.com/v1/", "https://fqnovel.com.evil.example/", "https://u:p@fqnovel.com/", "https://fqnovel.com:444/", "https://fqnovel.com/#x")) assertFalse(url, validRuleHttpUrl(url))
        assertTrue(RulePolicy.PROFILE.allows(RulePolicy.PROFILE.root + "profiles/" + "a".repeat(64) + ".json"))
        assertFalse(RulePolicy.PROFILE.allows(RulePolicy.PROFILE.root + "../x.json"))
    }
}
