// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.serialization.json.*
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import rocks.aston.hongguotv.core.network.NetworkCrypto
import java.net.URI
import java.util.Base64

internal enum class RulePolicy(val product: String, val root: String, val extension: String, val maxBytes: Int) {
    PROFILE("hongguo-playback-profile", "https://raw.githubusercontent.com/aston314/hongguo-tv-releases/main/resolver-profile/", ".json", RuleLimits.PROFILE),
    SCRIPT("hongguo-playback-resolver", "https://raw.githubusercontent.com/aston314/hongguo-tv-releases/main/resolver-js/", ".js", RuleLimits.SCRIPT);
    val manifestUrl get() = root + "manifest.json"
    fun allows(raw: String): Boolean = runCatching {
        val u = URI(raw)
        if (u.scheme != "https" || u.rawAuthority != "raw.githubusercontent.com" || u.rawQuery != null || u.rawFragment != null || u.rawPath != u.path || !raw.startsWith(root)) return false
        when (this) {
            PROFILE -> raw == manifestUrl || Regex("[a-f0-9]{64}\\.json").matches(raw.removePrefix(root + "profiles/")) && raw.startsWith(root + "profiles/")
            SCRIPT -> !u.path.contains("..")
        }
    }.getOrDefault(false)
}

internal data class RuleArtifact(val version: String, val protocol: Int, val hostApi: Int, val url: String, val size: Int, val sha256: String) {
    fun json() = buildJsonObject { put("version", version); put("protocol", protocol); put("host_api", hostApi); put("url", url); put("size", size); put("sha256", sha256) }
}
internal data class RuleEnvelope(val payload: String, val signature: String) {
    fun json() = buildJsonObject { put("payload", payload); put("signature", signature) }
    companion object { fun parse(value: JsonElement): RuleEnvelope { val o = value.obj("payload", "signature"); return RuleEnvelope(o.string("payload"), o.string("signature")) } }
}
internal data class RuleControl(val schema: Int, val product: String, val revision: Long, val enabled: Boolean, val issuedAtSeconds: Long, val expiresAtSeconds: Long, val module: RuleArtifact?) {
    fun canonical(): ByteArray = RuleJson.canonical(buildJsonObject {
        put("schema", schema); put("product", product); put("revision", revision); put("enabled", enabled); put("issued_at", issuedAtSeconds); put("expires_at", expiresAtSeconds); put("module", module?.json() ?: JsonNull)
    }).toByteArray()
}

internal class SignedRuleVerifier(
    val policy: RulePolicy,
    publicKey: ByteArray = "3c438a588be5bdfd06832b210265b3961694f9f81063be6d495da22418c8aba0".unhex(),
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val key = publicKey.copyOf().also { require(it.size == 32) }
    fun verify(envelope: RuleEnvelope, incoming: Boolean): RuleControl {
        try {
            require(envelope.payload.length <= (RuleLimits.MANIFEST + 2) / 3 * 4 && envelope.signature.length <= 88)
            val payload = Base64.getDecoder().decode(envelope.payload); val signature = Base64.getDecoder().decode(envelope.signature)
            require(payload.size <= RuleLimits.MANIFEST && signature.size == 64)
            // Android's platform JCA providers need not expose Ed25519. Keep the
            // exact signed bytes and pinned raw key independent of that registry.
            require(Ed25519Signer().run {
                init(false, Ed25519PublicKeyParameters(key, 0))
                update(payload, 0, payload.size)
                verifySignature(signature)
            })
            val o = RuleJson.parse(payload, RuleLimits.MANIFEST).obj("schema", "product", "revision", "enabled", "issued_at", "expires_at", "module")
            val module = when (val m = o["module"]) { JsonNull -> null; null -> error("module_required"); else -> { val a = m.obj("version", "protocol", "host_api", "url", "size", "sha256"); RuleArtifact(a.string("version"), a.int("protocol"), a.int("host_api"), a.string("url"), a.int("size"), a.string("sha256")) } }
            val control = RuleControl(o.int("schema"), o.string("product"), o.long("revision"), o.boolean("enabled"), o.long("issued_at"), o.long("expires_at"), module)
            require(control.canonical().contentEquals(payload))
            require(control.schema == 1 && control.product == policy.product && control.revision in 1..9007199254740991)
            require(control.issuedAtSeconds > 0 && control.expiresAtSeconds > control.issuedAtSeconds && control.expiresAtSeconds - control.issuedAtSeconds <= 30 * 24 * 60 * 60)
            if (incoming) require(control.issuedAtSeconds <= nowMs() / 1000 + 300 && control.expiresAtSeconds > nowMs() / 1000)
            if (!control.enabled) require(module == null) else {
                require(module != null && Regex("[A-Za-z0-9._-]{1,64}").matches(module.version) && module.protocol == 1 && module.hostApi == 1 && module.size in 1..policy.maxBytes && validRuleDigest(module.sha256) && policy.allows(module.url))
            }
            return control
        } catch (_: Exception) { throw RuleFault(RuleFaultKind.VALIDATION, "SIGNED_CONTROL_REJECTED", "rule_update") }
    }
}

internal fun validRuleDigest(text: String) = Regex("[a-f0-9]{64}").matches(text)
internal fun ruleDigest(bytes: ByteArray) = NetworkCrypto.hash("sha256", bytes).hex()
