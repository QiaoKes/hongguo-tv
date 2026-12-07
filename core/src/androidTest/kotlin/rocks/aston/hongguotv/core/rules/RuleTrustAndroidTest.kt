// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.Base64

/** Android must verify the existing signed channel without optional JCA providers. */
class RuleTrustAndroidTest {
    private val verifier get() = SignedRuleVerifier(RulePolicy.SCRIPT, PUBLIC_KEY.unhex()) { NOW_MS }

    @Test fun verifiesIndependentSignatureAndRejectsTampering() {
        val control = verifier.verify(ENVELOPE, incoming = true)
        assertEquals(7L, control.revision)
        assertEquals(DIGEST, control.module?.sha256)
        assertEquals(16, control.module?.size)
        assertTrue(control.enabled)

        val signature = Base64.getDecoder().decode(ENVELOPE.signature).also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertRejected(verifier, ENVELOPE.copy(signature = Base64.getEncoder().encodeToString(signature)))
        val payload = Base64.getDecoder().decode(ENVELOPE.payload).also { it[it.lastIndex - 1] = (it[it.lastIndex - 1].toInt() xor 1).toByte() }
        assertRejected(verifier, ENVELOPE.copy(payload = Base64.getEncoder().encodeToString(payload)))

        val afterExpiry = SignedRuleVerifier(RulePolicy.SCRIPT, PUBLIC_KEY.unhex()) { NOW_MS + 7_200_000 }
        assertEquals(control, afterExpiry.verify(ENVELOPE, incoming = false))
        assertRejected(afterExpiry, ENVELOPE)
    }

    @Test fun restoresLegacySignedStateWithoutNetworkOrRewritingSource() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "rule-trust-").toFile()
        val artifact = File(directory, "$DIGEST.js").apply { writeText("rule-test-module") }
        val saved = File(directory, "state.json")
        // Go's zero-value quarantine slice is null, unlike the native writer's [].
        val original = RuleJson.canonical(buildJsonObject {
            put("active_verified", true); put("schema", 1)
            put("control", ENVELOPE.json()); put("active", ENVELOPE.json())
            put("previous", JsonNull); put("quarantine", JsonNull)
        }).toByteArray()
        saved.writeBytes(original)
        val loaded = mutableListOf<String>()
        val manager = RuleArtifactManager(
            directory, verifier, "embedded".toByteArray(), "embedded",
            loader = { bytes, _ ->
                loaded += bytes.toString(Charsets.UTF_8)
                object : RuleRuntime {
                    override suspend fun resolve(request: RuleRequest): List<RuleOption> = emptyList()
                    override fun close() {}
                }
            },
            downloads = RuleDownloadTransport { _, _ -> error("restore must not request network") },
        )
        try {
            manager.initialize()
            assertEquals("restored", manager.status.event)
            assertEquals(7L, manager.status.control?.revision)
            assertEquals(7L, manager.status.active?.revision)
            assertTrue(manager.status.verifiedByResolve)
            assertEquals(listOf("embedded", "rule-test-module"), loaded)
            assertArrayEquals(original, saved.readBytes())
            assertEquals("rule-test-module", artifact.readText())
        } finally {
            manager.close()
            directory.deleteRecursively()
        }
    }

    private fun assertRejected(verifier: SignedRuleVerifier, envelope: RuleEnvelope) {
        try {
            verifier.verify(envelope, incoming = true)
            fail("invalid signed control accepted")
        } catch (failure: RuleFault) {
            assertEquals(RuleFaultKind.VALIDATION, failure.kind)
            assertEquals("SIGNED_CONTROL_REJECTED", failure.code)
        }
    }

    companion object {
        private const val NOW_MS = 1_800_000_000_000L
        // RFC 8032 test key 1. This public test vector is unrelated to the release key.
        private const val PUBLIC_KEY = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
        private const val DIGEST = "ac0ca7715e32436e71a8a409e23d29bc8a5af542ee91a61526aa15e461a3898a"
        // Fixed canonical control signed independently with the RFC test key by JDK Ed25519.
        private val ENVELOPE = RuleEnvelope(
            "eyJzY2hlbWEiOjEsInByb2R1Y3QiOiJob25nZ3VvLXBsYXliYWNrLXJlc29sdmVyIiwicmV2aXNpb24iOjcsImVuYWJsZWQiOnRydWUsImlzc3VlZF9hdCI6MTc5OTk5OTk0MCwiZXhwaXJlc19hdCI6MTgwMDAwMzYwMCwibW9kdWxlIjp7InZlcnNpb24iOiJhbmRyb2lkLXRlc3QtMSIsInByb3RvY29sIjoxLCJob3N0X2FwaSI6MSwidXJsIjoiaHR0cHM6Ly9yYXcuZ2l0aHVidXNlcmNvbnRlbnQuY29tL2FzdG9uMzE0L2hvbmdndW8tdHYtcmVsZWFzZXMvbWFpbi9yZXNvbHZlci1qcy9tb2R1bGVzL2FjMGNhNzcxNWUzMjQzNmU3MWE4YTQwOWUyM2QyOWJjOGE1YWY1NDJlZTkxYTYxNTI2YWExNWU0NjFhMzg5OGEuanMiLCJzaXplIjoxNiwic2hhMjU2IjoiYWMwY2E3NzE1ZTMyNDM2ZTcxYThhNDA5ZTIzZDI5YmM4YTVhZjU0MmVlOTFhNjE1MjZhYTE1ZTQ2MWEzODk4YSJ9fQ==",
            "tovCTmXtv6FjxXUNixr0uu3m5sZY8Xly0NPkMwHuaB5Zvecybac079dW5eAEUFA2Ac8Oo8QsHhzAeizbVZE9AQ==",
        )
    }
}
