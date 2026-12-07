// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RulesCompatibilityTest {
    private fun asset(name: String): ByteArray = File("src/main/assets/rules/$name").readBytes()
    private fun fixture(name: String): ByteArray = checkNotNull(javaClass.getResourceAsStream("/rules/$name")).use { it.readBytes() }
    private suspend fun engine() = RhinoRuleRuntime.create(asset("vendor/buffer.js"), asset("resolver.js"), "2026.11.24.1", fixture("signing-v5-wire.json"), RuleHttpTransport { error("test must not access network") })

    @Test fun embeddedScriptPassesIndependentVectorsAndByteSemantics() = runBlocking {
        val engine = engine()
        try {
            assertEquals("9|中文😃|9007199254740994", engine.evaluateForTest("(function(){var b=Buffer.from([1,2,3]);b.slice(1)[0]=9;return [b[1],Buffer.from('中文😃').toString(),(BigInt('9007199254740993')+1n).toString()].join('|')})()"))
            assertEquals("e4b8ade69687f09f9883", engine.evaluateForTest("Buffer.from('中文😃').toString('hex')"))
            assertEquals("undefined|undefined|undefined|undefined", engine.evaluateForTest("[typeof Packages,typeof java,typeof JavaAdapter,typeof require].join('|')"))
            val exactInput = """{"id":7704857946630409240,"negative":-7704857946630409240,"small":123,"text":"中文 😃"}"""
            val exactExpected = """{"id":"7704857946630409240","negative":"-7704857946630409240","small":123,"text":"中文 😃"}"""
            assertEquals(exactExpected, engine.evaluateForTest("JSON.stringify(__testAPI.test.model.parseExactJSON(${RuleJson.quote(exactInput)}))"))
            val vector = RuleJson.parse(fixture("passport-device-vector.json"), 256 * 1024).jsonObject
            val cipher = vector.string("ciphertext")
            val plain = engine.evaluateForTest("__testAPI.test.device.ttDecrypt(Buffer.from(${RuleJson.quote(cipher)},'base64')).toString('utf8')")
            assertEquals(vector.string("plain"), plain)
            assertEquals(vector.string("derived_key"), engine.evaluateForTest("__testAPI.test.device.deviceKey(Buffer.from(${RuleJson.quote(vector.string("seed"))},'hex')).toString('hex')"))
        } finally { engine.close() }
    }

    @Test fun watchdogIsNotCatchableAndRuntimeCanBeReused() = runBlocking {
        val engine = engine()
        try {
            val start = System.nanoTime()
            try { engine.evaluateForTest("try { while(true){} } catch(e) { while(true){} }", 30); fail("infinite loop returned") } catch (error: RuleFault) { assertEquals("UPSTREAM_TIMEOUT", error.code) }
            assertTrue((System.nanoTime() - start) / 1_000_000 < 1000)
            assertEquals("2", engine.evaluateForTest("1+1"))
            val operation = async { engine.evaluateForTest("while(true){}", 10_000) }
            delay(30); operation.cancelAndJoin()
            assertEquals("2", engine.evaluateForTest("1+1"))
        } finally { engine.close() }
    }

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
        assertFalse(RulePolicy.PROFILE.allows(RulePolicy.SCRIPT.manifestUrl))
        assertFalse(RulePolicy.SCRIPT.allows(RulePolicy.SCRIPT.root + "../x.js"))
    }
}
