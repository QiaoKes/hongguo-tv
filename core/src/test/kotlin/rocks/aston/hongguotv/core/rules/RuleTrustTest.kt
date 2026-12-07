// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class RuleTrustTest {
    private val key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val rawKey = key.public.encoded.takeLast(32).toByteArray()
    private val now = 1800000000000L
    private fun envelope(control: RuleControl, payload: ByteArray = control.canonical()): RuleEnvelope = RuleEnvelope(Base64.getEncoder().encodeToString(payload), Base64.getEncoder().encodeToString(Signature.getInstance("Ed25519").run { initSign(key.private); update(payload); sign() }))
    private fun candidate(revision: Long, text: String?, version: String = revision.toString()): RuleCandidate {
        val artifact = text?.toByteArray()?.let { bytes -> RuleArtifact(version, 1, 1, RulePolicy.SCRIPT.root + "modules/" + ruleDigest(bytes) + ".js", bytes.size, ruleDigest(bytes)) }
        val control = RuleControl(1, RulePolicy.SCRIPT.product, revision, artifact != null, now / 1000 - 60, now / 1000 + 3600, artifact)
        return RuleCandidate(envelope(control), control)
    }
    private val result = listOf(RuleOption("https://cdn.example/a", emptyList(), byteArrayOf(), "h264", 1920, 1080, "1080p", 10))
    private class FakeRuntime(val text: String, val output: List<RuleOption>, val calls: MutableList<String>, val fault: () -> RuleFault?) : RuleRuntime {
        override suspend fun resolve(request: RuleRequest): List<RuleOption> { calls += text; fault()?.let { throw it }; return output }
        override fun close() {}
    }

    @Test fun verifiesCanonicalControlAndSeparatesStoredFreshness() {
        val verifier = SignedRuleVerifier(RulePolicy.SCRIPT, rawKey) { now }
        val candidate = candidate(1, "one")
        assertEquals(candidate.control, verifier.verify(candidate.envelope, true))
        for (bad in listOf(envelope(candidate.control, (" " + candidate.control.canonical().toString(Charsets.UTF_8)).toByteArray()), candidate.envelope.copy(signature = Base64.getEncoder().encodeToString(ByteArray(64))), envelope(candidate.control.copy(product = RulePolicy.PROFILE.product)), envelope(candidate.control.copy(enabled = false)))) {
            try { verifier.verify(bad, true); fail("invalid control accepted") } catch (e: RuleFault) { assertEquals(RuleFaultKind.VALIDATION, e.kind) }
        }
        val expired = candidate.control.copy(issuedAtSeconds = now / 1000 - 7200, expiresAtSeconds = now / 1000 - 3600)
        assertEquals(expired, verifier.verify(envelope(expired), false))
        try { verifier.verify(envelope(expired), true); fail("expired incoming accepted") } catch (_: RuleFault) {}
        val disabled = candidate(2, null); assertNull(verifier.verify(disabled.envelope, true).module)
    }

    @Test fun strictJsonRejectsDuplicatesDepthAndMalformedUtf8() {
        for (text in listOf("{\"x\":1,\"x\":2}", "{\"x\":1}[]", "[01]", "[NaN]", "[".repeat(18) + "0" + "]".repeat(18))) {
            try { RuleJson.parse(text.toByteArray(), 8192); fail("invalid JSON accepted: $text") } catch (_: IllegalArgumentException) {}
        }
        try { RuleJson.parse(byteArrayOf(34, -1, 34), 8192); fail("malformed UTF8 accepted") } catch (_: IllegalArgumentException) {}
        assertEquals("{\"x\":\"\\u003c\\u003e\\u0026\\u2028\\u2029\"}", RuleJson.canonical(buildJsonObject { put("x", "<>&\u2028\u2029") }))
    }

    @Test fun executionRollbackPreservesHighWaterAndNeverReplaysRequest() = runBlocking {
        val directory = FilesDirectory()
        val calls = mutableListOf<String>(); var bad = false
        val artifacts = mutableMapOf<String, ByteArray>()
        fun newManager() = RuleArtifactManager(directory.file, SignedRuleVerifier(RulePolicy.SCRIPT, rawKey) { now }, "embedded".toByteArray(), "embedded", { bytes, _ -> FakeRuntime(bytes.toString(Charsets.UTF_8), result, calls) { if (bad && bytes.toString(Charsets.UTF_8) == "two") RuleFault(RuleFaultKind.EXECUTION, "RESOLVER_SCRIPT_FAILED") else null } }, RuleDownloadTransport { url, _ -> artifacts.getValue(url) }, routes = { listOf(it) })
        try {
            var manager = newManager(); manager.initialize()
            val first = candidate(1, "one"); artifacts[first.control.module!!.url] = "one".toByteArray(); manager.apply(first)
            manager.resolve(RuleRequest("123", "default", "1004")); assertTrue(manager.status.verifiedByResolve)
            val second = candidate(2, "two"); artifacts[second.control.module!!.url] = "two".toByteArray(); manager.apply(second); bad = true
            try { manager.resolve(RuleRequest("123", "default", "1004")); fail("script failure hidden") } catch (_: RuleFault) {}
            assertEquals(listOf("one", "two"), calls)
            assertEquals(2L, manager.status.control!!.revision); assertEquals(1L, manager.status.active!!.revision); assertEquals("rolled_back", manager.status.event)
            try { manager.apply(candidate(1, "one")); fail("replay accepted") } catch (_: IllegalArgumentException) {}
            val quarantined = candidate(3, "two"); try { manager.apply(quarantined); fail("quarantine accepted") } catch (_: IllegalArgumentException) {}
            manager.close(); manager = newManager(); manager.initialize()
            assertEquals(2L, manager.status.control!!.revision); assertEquals(1L, manager.status.active!!.revision)
            val disabled = candidate(4, null); manager.apply(disabled); assertFalse(manager.status.control!!.enabled); assertNull(manager.status.active)
            manager.close()
        } finally { directory.close() }
    }

    @Test fun businessFailureDoesNotRollBackAndBadProxyCannotPinUpdate() = runBlocking {
        val directory = FilesDirectory(); val candidate = candidate(1, "business"); var firstRoute = true
        val manager = RuleArtifactManager(directory.file, SignedRuleVerifier(RulePolicy.SCRIPT, rawKey) { now }, "embedded".toByteArray(), "embedded", { bytes, _ -> FakeRuntime(bytes.toString(Charsets.UTF_8), result, mutableListOf()) { RuleFault(RuleFaultKind.BUSINESS, "VIDEO_MODEL_BUSINESS") } }, RuleDownloadTransport { url, _ ->
            if (url.endsWith("manifest.json")) {
                if (firstRoute) { firstRoute = false; "<html>proxy denied</html>".toByteArray() } else RuleJson.canonical(candidate.envelope.json()).toByteArray()
            } else "business".toByteArray()
        }, routes = { listOf("https://proxy.example/$it", it) })
        try {
            manager.initialize(); val checked = manager.check(); assertNotNull(checked); manager.apply(checked!!)
            try { manager.resolve(RuleRequest("123", "default", "1004")); fail("business failure hidden") } catch (e: RuleFault) { assertEquals(RuleFaultKind.BUSINESS, e.kind) }
            assertEquals(1L, manager.status.active!!.revision); assertEquals("activated", manager.status.event)
            manager.close()
        } finally { directory.close() }
    }

    private class FilesDirectory : AutoCloseable {
        val file: File = java.nio.file.Files.createTempDirectory("rules-test-").toFile()
        override fun close() { file.deleteRecursively() }
    }
}
