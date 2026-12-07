// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.coroutines.coroutineContext

internal data class RuleDiskState(val activeVerified: Boolean = false, val control: RuleEnvelope? = null, val active: RuleEnvelope? = null, val previous: RuleEnvelope? = null, val quarantine: List<String> = emptyList()) {
    fun bytes(): ByteArray = RuleJson.canonical(buildJsonObject { put("active_verified", activeVerified); put("schema", 1); put("control", control?.json() ?: JsonNull); put("active", active?.json() ?: JsonNull); put("previous", previous?.json() ?: JsonNull); put("quarantine", JsonArray(quarantine.map(::JsonPrimitive))) }).toByteArray()
    companion object {
        fun parse(bytes: ByteArray): RuleDiskState {
            val o = RuleJson.parse(bytes, RuleLimits.MANIFEST * 4).obj("active_verified", "schema", "control", "active", "previous", "quarantine")
            require(o.int("schema") == 1)
            fun envelope(name: String): RuleEnvelope? = o[name]?.takeUnless { it == JsonNull }?.let(RuleEnvelope::parse)
            val quarantine = (o["quarantine"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }; require(quarantine.size <= 8 && quarantine.all(::validRuleDigest))
            return RuleDiskState(o.boolean("active_verified"), envelope("control"), envelope("active"), envelope("previous"), quarantine)
        }
    }
}
internal data class RuleCandidate(val envelope: RuleEnvelope, val control: RuleControl)
internal data class RuleManagerStatus(val control: RuleControl?, val active: RuleControl?, val verifiedByResolve: Boolean, val event: String)

/** One writer and one activation gate. Signed control survives fallback and expiry. */
internal class RuleArtifactManager(
    val directory: File,
    val verifier: SignedRuleVerifier,
    private val embedded: ByteArray,
    val embeddedVersion: String,
    private val loader: suspend (ByteArray, String) -> RuleRuntime,
    private val downloads: RuleDownloadTransport = AnonymousRuleDownloads(),
    private val routes: (String) -> List<String> = { raw -> listOf("https://gh-proxy.com/", "https://v4.gh-proxy.org/", "https://gh-proxy.org/", "https://ghfast.top/").map { it + raw } + raw },
    private val loadTimeoutMs: Long = 3000,
) {
    private val gate = Mutex()
    private val updater = Mutex()
    private var disk = RuleDiskState()
    private var runtime: RuleRuntime? = null
    private var closed = false
    @Volatile var status = RuleManagerStatus(null, null, false, "not_initialized"); private set
    val policy get() = verifier.policy

    suspend fun initialize() = gate.withLock {
        check(!closed)
        if (runtime != null) return@withLock
        require(directory.isDirectory || directory.mkdirs())
        runtime = load(embedded, embeddedVersion)
        val saved = File(directory, "state.json")
        if (saved.exists()) {
            try {
                val restored = RuleDiskState.parse(read(saved, RuleLimits.MANIFEST * 4))
                val control = verifier.verify(restored.control ?: error("control_required"), false)
                disk = restored
                if (!control.enabled) { disk = disk.copy(active = null, previous = null, activeVerified = false); updateStatus("disabled_restored") }
                else {
                    try { val next = savedRuntime(disk.active, disk); runtime?.close(); runtime = next; updateStatus("restored") }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { rollbackLocked() }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { updateStatus("state_rejected") }
        } else updateStatus("embedded_ready")
        if (status.event != "state_rejected") prune()
    }

    suspend fun resolve(request: RuleRequest): List<RuleOption> = gate.withLock {
        check(!closed); val current = runtime ?: error("rules_not_initialized")
        try {
            val result = current.resolve(request)
            if (disk.active != null && !disk.activeVerified) {
                val next = disk.copy(activeVerified = true)
                try { persist(next); disk = next; updateStatus("resolve_verified") } catch (_: Exception) { updateStatus("verification_storage_failed") }
            }
            result
        } catch (e: CancellationException) { throw e }
        catch (e: RuleFault) {
            if (e.kind in setOf(RuleFaultKind.EXECUTION, RuleFaultKind.ABI) && disk.active != null) withContext(NonCancellable) { rollbackLocked() }
            throw e // No implicit request replay with a second algorithm.
        }
    }

    suspend fun check(): RuleCandidate? = updater.withLock {
        check(!closed)
        withTimeout(60_000) {
            var envelope: RuleEnvelope? = null; var control: RuleControl? = null
            fetch(policy.manifestUrl, RuleLimits.MANIFEST) { bytes ->
                val candidate = RuleEnvelope.parse(RuleJson.parse(bytes, RuleLimits.MANIFEST))
                val parsed = verifier.verify(candidate, true); envelope = candidate; control = parsed
            }
            val candidate = RuleCandidate(checkNotNull(envelope), checkNotNull(control))
            gate.withLock {
                validateNext(candidate)
                if (status.control?.revision == candidate.control.revision) null else candidate
            }
        }
    }

    suspend fun apply(candidate: RuleCandidate) = updater.withLock {
        check(!closed)
        withTimeout(60_000) {
            require(verifier.verify(candidate.envelope, true) == candidate.control)
            gate.withLock { validateNext(candidate) }
            val bytes = candidate.control.module?.let { artifact -> fetch(artifact.url, artifact.size) { downloaded -> require(downloaded.size == artifact.size && ruleDigest(downloaded) == artifact.sha256) } }
            gate.withLock {
                check(!closed); validateNext(candidate); coroutineContext.ensureActive()
                val nextRuntime = load(bytes ?: embedded, candidate.control.module?.version ?: embeddedVersion)
                var accepted = false
                try {
                    val artifact = candidate.control.module
                    val nextState = if (artifact == null) disk.copy(control = candidate.envelope, active = null, previous = null, activeVerified = false) else {
                        val oldArtifact = disk.active?.let { verifier.verify(it, false).module }
                        val previous = if (disk.active != null && disk.activeVerified && oldArtifact?.sha256 != artifact.sha256) disk.active else disk.previous
                        atomicWrite(path(artifact.sha256), checkNotNull(bytes))
                        disk.copy(control = candidate.envelope, active = candidate.envelope, previous = previous, activeVerified = disk.activeVerified && oldArtifact?.sha256 == artifact.sha256)
                    }
                    persist(nextState)
                    val old = runtime; runtime = nextRuntime; disk = nextState; accepted = true
                    updateStatus(if (artifact == null) "remote_disabled" else "activated")
                    old?.close(); prune()
                } finally { if (!accepted) nextRuntime.close() }
            }
        }
    }

    private fun validateNext(candidate: RuleCandidate) {
        val current = disk.control?.let { verifier.verify(it, false) }
        require(candidate.control.revision >= (current?.revision ?: 0)) { "revision_replayed" }
        if (candidate.control.revision == current?.revision) require(candidate.envelope == disk.control) { "revision_conflict" }
        candidate.control.module?.let { next ->
            require(next.sha256 !in disk.quarantine) { "module_quarantined" }
            listOfNotNull(disk.active, disk.previous).forEach { old -> val a = verifier.verify(old, false).module; require(a == null || a.version != next.version || a.sha256 == next.sha256) { "version_content_conflict" } }
        }
    }

    suspend fun rollback() = gate.withLock { if (disk.control == null) updateStatus("rolled_back") else rollbackLocked() }
    private suspend fun rollbackLocked() {
        val active = disk.active?.let { runCatching { verifier.verify(it, false).module }.getOrNull() }
        val quarantine = (disk.quarantine + listOfNotNull(active?.sha256)).takeLast(8)
        var state = disk.copy(active = null, previous = null, activeVerified = false, quarantine = quarantine)
        var next: RuleRuntime? = null
        val previous = disk.previous?.takeIf { old -> runCatching { verifier.verify(old, false).module?.sha256 != active?.sha256 }.getOrDefault(false) }
        if (previous != null) {
            try { next = savedRuntime(previous, state); state = state.copy(active = previous, activeVerified = true) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Embedded remains an authenticated, bounded fallback. */ }
        }
        if (next == null) next = load(embedded, embeddedVersion)
        try { persist(state) } catch (_: Exception) { next.close(); updateStatus("rollback_storage_failed"); return }
        val old = runtime; runtime = next; disk = state; old?.close(); updateStatus("rolled_back"); prune()
    }

    private suspend fun load(bytes: ByteArray, version: String): RuleRuntime =
        withTimeoutOrNull(loadTimeoutMs) {
            require(bytes.isNotEmpty() && bytes.size <= policy.maxBytes)
            loader(bytes, version)
        } ?: throw RuleFault(RuleFaultKind.EXECUTION, "RULE_INITIALIZATION_TIMEOUT", "rule_init")
    private suspend fun savedRuntime(envelope: RuleEnvelope?, state: RuleDiskState): RuleRuntime {
        require(envelope != null)
        val control = verifier.verify(envelope, false); val highWater = verifier.verify(checkNotNull(state.control), false)
        val artifact = checkNotNull(control.module)
        require(control.enabled && highWater.enabled && control.revision <= highWater.revision && artifact.sha256 !in state.quarantine)
        val bytes = read(path(artifact.sha256), artifact.size); require(bytes.size == artifact.size && ruleDigest(bytes) == artifact.sha256)
        return load(bytes, artifact.version)
    }

    private suspend fun fetch(url: String, limit: Int, accept: (ByteArray) -> Unit): ByteArray {
        require(policy.allows(url))
        for (route in routes(url)) {
            coroutineContext.ensureActive()
            try { val bytes = withTimeout(4000) { downloads.get(route, limit) }; require(bytes.size <= limit); accept(bytes); return bytes }
            catch (e: TimeoutCancellationException) { coroutineContext.ensureActive() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Validate each route before accepting; bad HTTP-200 HTML cannot pin it. */ }
        }
        throw RuleFault(RuleFaultKind.UPSTREAM, "ALL_UPDATE_ROUTES_FAILED", "rule_update")
    }

    private fun updateStatus(event: String) {
        status = RuleManagerStatus(disk.control?.let { verifier.verify(it, false) }, disk.active?.let { verifier.verify(it, false) }, disk.activeVerified, event)
    }
    private fun persist(state: RuleDiskState) = atomicWrite(File(directory, "state.json"), state.bytes())
    private fun path(hash: String): File { require(validRuleDigest(hash)); return File(directory, hash + policy.extension) }
    private fun read(file: File, limit: Int): ByteArray = file.inputStream().use { boundedRuleRead(it, limit) }
    private fun prune() {
        val keep = listOfNotNull(disk.active, disk.previous).mapNotNull { runCatching { verifier.verify(it, false).module?.sha256?.plus(policy.extension) }.getOrNull() }.toSet()
        directory.listFiles()?.filter { !it.isDirectory && (it.name.startsWith(".staged-") || it.name.endsWith(policy.extension) && validRuleDigest(it.name.removeSuffix(policy.extension)) && it.name !in keep) }?.forEach { it.delete() }
    }
    suspend fun close() = updater.withLock { gate.withLock { closed = true; runtime?.close(); runtime = null } }
}

internal fun atomicWrite(file: File, bytes: ByteArray) {
    val directory = checkNotNull(file.parentFile); require(directory.isDirectory || directory.mkdirs())
    val staged = File.createTempFile(".staged-", "", directory)
    try {
        staged.setReadable(false, false); staged.setWritable(false, false); staged.setReadable(true, true); staged.setWritable(true, true)
        FileOutputStream(staged).use { it.write(bytes); it.fd.sync() }
        try { Files.move(staged.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
        catch (_: java.nio.file.AtomicMoveNotSupportedException) { Files.move(staged.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        // Rename commits. Directory fsync cannot turn a committed success into a memory/disk split.
        runCatching { java.nio.channels.FileChannel.open(directory.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) } }
    } finally { staged.delete() }
}
