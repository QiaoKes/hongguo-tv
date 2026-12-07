// SPDX-License-Identifier: GPL-3.0-only
package rocks.aston.hongguotv.core.rules

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import rocks.aston.hongguotv.core.model.*
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/** Pass the retained files/hongguo-tv directory. Existing signed state is verified in place. */
class NativeRuleUpdateRepository(
    private val dataDirectory: File,
    private val assets: (String) -> ByteArray,
    private val transport: RuleHttpTransport = AnonymousRuleTransport(),
) : RuleUpdateRepository {
    private val initialization = Mutex()
    private val updates = Mutex()
    private val preferenceGate = Mutex()
    private val scriptInitialization = Mutex()
    private val followups = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var profile: RuleArtifactManager? = null
    private var repair: RuleArtifactManager? = null
    private var initialized = false
    private var preferenceWarning: AppFailure? = null
    private var customDeviceWarning: AppFailure? = null
    @Volatile private var customIds: Pair<String, String>? = null
    private val generation = AtomicLong()
    @Volatile private var repairEnabled = false
    @Volatile private var repairCheckJob: Job? = null
    private val profileBytes by lazy { assets("rules/profile.json").copyOf() }
    private val scriptBytes by lazy { assets("rules/resolver.js").copyOf() }
    private val profileHash by lazy { ruleDigest(profileBytes) }
    private val scriptHash by lazy { ruleDigest(scriptBytes) }
    private val mutableState = MutableStateFlow(RuleUpdateState())
    override val state: StateFlow<RuleUpdateState> = mutableState.asStateFlow()
    private val mutableCustomDevice = MutableStateFlow(CustomPlaybackDevice())
    override val customDevice: StateFlow<CustomPlaybackDevice> = mutableCustomDevice.asStateFlow()
    private val pending = linkedMapOf<RulePolicy, RuleCandidate>()

    override suspend fun initialize() = initialization.withLock {
        if (initialized) return@withLock
        withContext(Dispatchers.IO) {
            val preference = File(dataDirectory, "playback-repair/preference.json")
            if (preference.exists()) {
                try { repairEnabled = preference.inputStream().use { RuleJson.parse(boundedRuleRead(it, 1024), 1024) }.obj("enabled").boolean("enabled") }
                catch (_: Exception) { preferenceWarning = AppFailure(FailureKind.MIGRATION, "播放修复设置读取失败", "REPAIR_PREFERENCE_REJECTED", "rule_migration") }
            }
            val custom = File(dataDirectory, "playback-custom-device.json")
            if (custom.exists()) {
                try {
                    val value = custom.inputStream().use { RuleJson.parse(boundedRuleRead(it, 4096), 4096) }.obj("did", "uid")
                    customIds = validateCustomIds(if ("did" in value) value.string("did") else "", if ("uid" in value) value.string("uid") else "")
                    mutableCustomDevice.value = customIds?.let { CustomPlaybackDevice(it.first, it.second) } ?: CustomPlaybackDevice()
                } catch (_: Exception) { customDeviceWarning = AppFailure(FailureKind.MIGRATION, "手机播放设备配置读取失败", "CUSTOM_PLAYBACK_DEVICE_REJECTED", "rule_migration") }
            }
            val automatic = RuleArtifactManager(File(dataDirectory, "playback-profile"), SignedRuleVerifier(RulePolicy.PROFILE), profileBytes, PlaybackProfile.VERSION, { bytes, version -> createNativeProfileRuntime(bytes, version, transport) })
            automatic.initialize(); profile = automatic
            initialized = true
            publish(RuleUpdatePhase.IDLE)
        }
    }

    private suspend fun repairManager(): RuleArtifactManager = scriptInitialization.withLock {
        repair?.let { return@withLock it }
        val buffer = assets("rules/vendor/buffer.js"); val vectors = assets("rules/signing-v5-wire.json")
        // Let Rhino's CPU watchdog finish before the outer load deadline cancels it.
        val manager = RuleArtifactManager(File(dataDirectory, "playback-repair/modules"), SignedRuleVerifier(RulePolicy.SCRIPT), scriptBytes, "2026.11.24.1", { bytes, version -> RhinoRuleRuntime.create(buffer, bytes, version, vectors, transport) },
            loadTimeoutMs = RhinoRuleRuntime.INITIALIZATION_TIMEOUT_MS + 1000L)
        manager.initialize(); repair = manager; manager
    }

    internal val repairAvailable: Boolean get() = repairEnabled && repair?.status?.active?.enabled == true
    internal fun customDevicePair(): Pair<String, String>? = customIds
    internal suspend fun resolveProfile(request: RuleRequest): List<RuleOption> {
        initialize()
        try { return checkNotNull(profile).resolve(request) }
        finally { publish(if (profile?.status?.event == "rolled_back") RuleUpdatePhase.ROLLED_BACK else mutableState.value.phase) }
    }
    internal suspend fun resolveRepair(request: RuleRequest): List<RuleOption> {
        initialize()
        if (!repairEnabled) return emptyList()
        val manager = repairManager()
        if (!repairEnabled || manager.status.active?.enabled != true) return emptyList()
        try { return manager.resolve(request) }
        finally { publish(if (manager.status.event == "rolled_back") RuleUpdatePhase.ROLLED_BACK else mutableState.value.phase) }
    }

    override suspend fun check() {
        initialize()
        updates.withLock {
            mutableState.update { it.copy(phase = RuleUpdatePhase.CHECKING, failure = null) }
            var failure: AppFailure? = null
            try {
                withTimeout(70_000) {
                    val automatic = checkNotNull(profile)
                    try { automatic.check()?.let { candidate -> remember(RulePolicy.PROFILE, candidate); automatic.apply(candidate); forget(RulePolicy.PROFILE) } }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { failure = safeRuleFailure(e) }
                    if (repairEnabled) {
                        val captured = generation.get()
                        coroutineScope {
                            val job = async {
                                val manager = repairManager()
                                manager.check()?.let { candidate ->
                                    if (repairEnabled && captured == generation.get()) { remember(RulePolicy.SCRIPT, candidate); manager.apply(candidate); forget(RulePolicy.SCRIPT) }
                                }
                            }
                            repairCheckJob = job
                            try { job.await() }
                            catch (e: CancellationException) { coroutineContext.ensureActive(); if (repairEnabled && captured == generation.get()) throw e }
                            catch (e: Exception) { failure = safeRuleFailure(e) }
                            finally { if (repairCheckJob === job) repairCheckJob = null }
                        }
                    }
                }
                mutableState.update { it.copy(checkedAtMs = System.currentTimeMillis(), failure = failure) }
                publish(if (failure == null) RuleUpdatePhase.ACTIVE else RuleUpdatePhase.FAILED)
            } catch (e: CancellationException) {
                publish(RuleUpdatePhase.IDLE); throw e
            } catch (e: Exception) {
                mutableState.update { it.copy(checkedAtMs = System.currentTimeMillis(), failure = safeRuleFailure(e)) }; publish(RuleUpdatePhase.FAILED)
            }
        }
    }

    /** Check preserves the old automatic-activation behavior; failed downloads remain retryable here. */
    override suspend fun applyAvailable() {
        initialize()
        updates.withLock {
            mutableState.update { it.copy(phase = RuleUpdatePhase.VERIFYING, failure = null) }
            try {
                pending.toMap().forEach { (policy, candidate) ->
                    if (policy == RulePolicy.SCRIPT && !repairEnabled) return@forEach
                    val manager = if (policy == RulePolicy.PROFILE) checkNotNull(profile) else repairManager()
                    manager.apply(candidate); forget(policy)
                }
                publish(RuleUpdatePhase.ACTIVE)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableState.update { it.copy(failure = safeRuleFailure(e)) }; publish(RuleUpdatePhase.FAILED) }
        }
    }

    override suspend fun rollback(kind: RuleArtifactKind) {
        initialize()
        try { (if (kind == RuleArtifactKind.PROFILE) checkNotNull(profile) else repairManager()).rollback(); publish(RuleUpdatePhase.ROLLED_BACK) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { throw AppException(safeRuleFailure(e)) }
    }

    override suspend fun setRepairEnabled(enabled: Boolean) = preferenceGate.withLock {
        initialize()
        try { withContext(Dispatchers.IO) { atomicWrite(File(dataDirectory, "playback-repair/preference.json"), RuleJson.canonical(buildJsonObject { put("enabled", enabled) }).toByteArray()) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { throw AppException(AppFailure(FailureKind.STORAGE, "播放修复设置保存失败", "REPAIR_PREFERENCE_STORAGE", "rule_update")) }
        preferenceWarning = null
        repairEnabled = enabled; generation.incrementAndGet()
        if (!enabled) repairCheckJob?.cancel()
        mutableState.update { it.copy(repairEnabled = enabled, failure = null) }
        if (enabled) followups.launch { check() }
    }

    override suspend fun setCustomDevice(value: CustomPlaybackDevice) = preferenceGate.withLock {
        initialize()
        val ids = try { validateCustomIds(value.did, value.uid) }
        catch (_: Exception) { throw AppException(AppFailure(FailureKind.INVALID_INPUT, "手机播放设备参数无效", "INVALID_CUSTOM_PLAYBACK_DEVICE", "source_select")) }
        try {
            withContext(Dispatchers.IO) { atomicWrite(File(dataDirectory, "playback-custom-device.json"), RuleJson.canonical(buildJsonObject { put("did", ids?.first.orEmpty()); if (!ids?.second.isNullOrEmpty()) put("uid", ids!!.second) }).toByteArray()) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { throw AppException(AppFailure(FailureKind.STORAGE, "手机播放设备配置保存失败", "CUSTOM_PLAYBACK_DEVICE_STORAGE", "source_select")) }
        customDeviceWarning = null
        customIds = ids; mutableCustomDevice.value = ids?.let { CustomPlaybackDevice(it.first, it.second) } ?: CustomPlaybackDevice()
    }

    override suspend fun importExistingArtifacts(): MigrationReport {
        initialize()
        val warnings = mutableListOf<AppFailure>()
        preferenceWarning?.let(warnings::add)
        customDeviceWarning?.let(warnings::add)
        if (profile?.status?.event == "state_rejected") warnings += AppFailure(FailureKind.MIGRATION, "自动播放规则记录校验失败", "PROFILE_STATE_REJECTED", "rule_migration")
        // Verify optional persisted artifacts during migration even while the user's switch is off.
        if (File(dataDirectory, "playback-repair/modules/state.json").exists()) {
            try { if (repairManager().status.event == "state_rejected") warnings += AppFailure(FailureKind.MIGRATION, "播放修复规则记录校验失败", "REPAIR_STATE_REJECTED", "rule_migration") }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { warnings += safeRuleFailure(e).copy(kind = FailureKind.MIGRATION) }
        }
        return MigrationReport(warnings.isEmpty(), setOf("playback-profile", "playback-repair", "playback-custom-device.json"), warnings)
    }

    private fun publish(phase: RuleUpdatePhase) {
        fun version(manager: RuleArtifactManager?, kind: RuleArtifactKind): RuleArtifactVersion? = manager?.let {
            val active = it.status.active; val artifact = active?.module
            RuleArtifactVersion(kind, artifact?.version ?: it.embeddedVersion, active?.revision?.toString() ?: "0", artifact?.sha256 ?: if (kind == RuleArtifactKind.PROFILE) profileHash else scriptHash, active?.issuedAtSeconds?.times(1000), active?.expiresAtSeconds?.times(1000))
        }
        mutableState.update { old -> old.copy(phase = phase, activeProfile = version(profile, RuleArtifactKind.PROFILE), activeRepair = version(repair, RuleArtifactKind.REPAIR_SCRIPT), repairEnabled = repairEnabled) }
    }

    private fun remember(policy: RulePolicy, candidate: RuleCandidate) {
        pending[policy] = candidate
        publishPending()
    }
    private fun forget(policy: RulePolicy) { pending.remove(policy); publishPending() }
    private fun publishPending() {
        val available = pending.mapNotNull { (policy, candidate) -> candidate.control.module?.let { artifact ->
            RuleArtifactVersion(if (policy == RulePolicy.PROFILE) RuleArtifactKind.PROFILE else RuleArtifactKind.REPAIR_SCRIPT, artifact.version, candidate.control.revision.toString(), artifact.sha256, candidate.control.issuedAtSeconds * 1000, candidate.control.expiresAtSeconds * 1000)
        } }
        mutableState.update { it.copy(available = available) }
    }

    suspend fun close() { followups.cancel(); repairCheckJob?.cancelAndJoin(); updates.withLock { profile?.close(); repair?.close() } }
}

internal fun validateCustomIds(did: String, uid: String): Pair<String, String>? {
    val device = did.trim(); val install = uid.trim()
    if (device.isEmpty()) { require(install.isEmpty()); return null }
    require(device != "0" && Regex("[0-9]{1,32}").matches(device))
    require(install.isEmpty() || install != "0" && Regex("[0-9]{1,32}").matches(install))
    return device to install
}

internal fun RuleFault.toAppException(): AppException = AppException(safeRuleFailure(this))
internal fun safeRuleFailure(error: Exception): AppFailure {
    if (error is AppException) return error.failure
    val fault = error as? RuleFault
    val kind = when (fault?.kind) {
        RuleFaultKind.INPUT -> FailureKind.INVALID_INPUT
        RuleFaultKind.BUSINESS -> FailureKind.BUSINESS
        RuleFaultKind.UPSTREAM -> when {
            fault.code.contains("TIMEOUT") -> FailureKind.TIMEOUT
            fault.code == "UPSTREAM_TLS" -> FailureKind.TLS
            fault.code in setOf("VIDEO_MODEL_THROTTLED", "VIDEO_MODEL_RATE_LIMITED", "RATE_LIMITED") -> FailureKind.RATE_LIMITED
            fault.code.endsWith("_HTTP") -> FailureKind.HTTP
            else -> FailureKind.NETWORK
        }
        RuleFaultKind.EXECUTION, RuleFaultKind.ABI -> FailureKind.RULE_RUNTIME
        RuleFaultKind.STORAGE -> FailureKind.STORAGE
        else -> FailureKind.RULE_VALIDATION
    }
    return AppFailure(kind, "播放规则操作失败", fault?.code ?: "RULE_OPERATION_FAILED", fault?.stage ?: "rule_update", retryable = kind == FailureKind.NETWORK || kind == FailureKind.TIMEOUT)
}
