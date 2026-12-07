// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Validate the exact candidate bytes before the workflow exposes its signing seed. */
class RulePublicationTest {
    private fun asset(name: String) = File("src/main/assets/rules/$name").readBytes()
    private val noNetwork = RuleHttpTransport { error("publication validation cannot use HTTP") }

    @Test fun candidateUsesTheProductionKotlinRuntime() = runBlocking {
        val directory = System.getenv("PLAYBACK_RULE_CANDIDATE_DIR")?.takeIf(String::isNotBlank)?.let(::File)
        if (directory == null) {
            // The ordinary core test task also exercises this gate without publication inputs.
            RhinoRuleRuntime.create(asset("vendor/buffer.js"), asset("resolver.js"), "2026.11.24.1", asset("signing-v5-wire.json"), noNetwork).close()
            return@runBlocking
        }
        val descriptorBytes = File(directory, "candidate.json").inputStream().use { boundedRuleRead(it, 4096) }
        val descriptor = RuleJson.parse(descriptorBytes, 4096).obj("schema", "kind", "version", "disabled", "file", "sha256", "size")
        assertEquals(1, descriptor.int("schema"))
        val kind = descriptor.string("kind")
        assertTrue(kind in setOf("js", "json"))
        if (descriptor.boolean("disabled")) {
            assertEquals(JsonNull, descriptor["file"])
            assertEquals(JsonNull, descriptor["sha256"])
            assertEquals(0, descriptor.int("size"))
        } else {
            val file = if (kind == "js") "module.js" else "module.json"
            assertEquals(file, descriptor.string("file"))
            val limit = if (kind == "js") RuleLimits.SCRIPT else RuleLimits.PROFILE
            val bytes = File(directory, file).inputStream().use { boundedRuleRead(it, limit) }
            assertEquals(descriptor.int("size"), bytes.size)
            assertEquals(descriptor.string("sha256"), ruleDigest(bytes))
            val version = descriptor.string("version")
            assertTrue(Regex("[A-Za-z0-9._-]{1,64}").matches(version))
            if (kind == "js") {
                RhinoRuleRuntime.create(asset("vendor/buffer.js"), bytes, version, asset("signing-v5-wire.json"), noNetwork).close()
            } else {
                // This loader parses all schema limits and runs the same eight dry signs.
                createNativeProfileRuntime(bytes, version, noNetwork).close()
            }
        }
        val receipt = RuleJson.canonical(buildJsonObject {
            put("schema", 1)
            put("descriptor_sha256", ruleDigest(descriptorBytes))
            put("validated_by", "kotlin-rules-runtime")
        })
        atomicWrite(File(directory, "validated.json"), receipt.toByteArray())
    }
}
