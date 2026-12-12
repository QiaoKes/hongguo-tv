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

/** Pass the retained files/hongguo-tv directory. Existing signed state is verified in place. */
class NativeRuleUpdateRepository(
    private val dataDirectory: File,
    private val assets: (String) -> ByteArray,
    private val transport: RuleHttpTransport = AnonymousRuleTransport(),
) : RuleUpdateRepository {
    private val initialization = Mutex()
    private val updates = Mutex()
    private val preferenceGate = Mutex()
    private var profile: RuleArtifactManager? = null
    private var initialized = false
    private var customDeviceWarning: AppFailure? = null
    @Volatile private var customIds: Pair<String, String>? = null
    private val profileBytes by lazy { assets("rules/profile.json").copyOf() }
    private val profileHash by lazy { ruleDigest(profileBytes) }
    private val mutableState = MutableStateFlow(RuleUpdateState())
    override val state: StateFlow<RuleUpdateState> = mutableState.asStateFlow()
    private val mutableCustomDevice = MutableStateFlow(CustomPlaybackDevice())
    override val customDevice: StateFlow<CustomPlaybackDevice> = mutableCustomDevice.asStateFlow()
    private var pending: RuleCandidate? = null

    override suspend fun initialize() = initialization.withLock {
        if (initialized) return@withLock
        withContext(Dispatchers.IO) {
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

    internal fun customDevicePair(): Pair<String, String>? = customIds
    internal suspend fun resolveProfile(request: RuleRequest): List<RuleOption> {
        initialize()
        try { return checkNotNull(profile).resolve(request) }
        finally { publish(if (profile?.status?.event == "rolled_back") RuleUpdatePhase.ROLLED_BACK else mutableState.value.phase) }
    }

    override suspend fun check() {
        initialize()
        updates.withLock {
            mutableState.update { it.copy(phase = RuleUpdatePhase.CHECKING, failure = null) }
            try {
                val automatic = checkNotNull(profile)
                withTimeout(70_000) {
                    automatic.check()?.let { candidate ->
                        remember(candidate)
                        automatic.apply(candidate)
                        remember(null)
                    }
                }
                mutableState.update { it.copy(checkedAtMs = System.currentTimeMillis(), failure = null) }
                publish(RuleUpdatePhase.ACTIVE)
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                mutableState.update { it.copy(checkedAtMs = System.currentTimeMillis(), failure = AppFailure(FailureKind.TIMEOUT, "播放规则更新超时", "RULE_UPDATE_TIMEOUT", "rule_update", retryable = true)) }
                publish(RuleUpdatePhase.FAILED)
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
                pending?.let { candidate ->
                    checkNotNull(profile).apply(candidate)
                    remember(null)
                }
                publish(RuleUpdatePhase.ACTIVE)
            } catch (e: CancellationException) { publish(RuleUpdatePhase.IDLE); throw e }
            catch (e: Exception) { mutableState.update { it.copy(failure = safeRuleFailure(e)) }; publish(RuleUpdatePhase.FAILED) }
        }
    }

    override suspend fun rollback(kind: RuleArtifactKind) {
        initialize()
        try { checkNotNull(profile).rollback(); publish(RuleUpdatePhase.ROLLED_BACK) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { throw AppException(safeRuleFailure(e)) }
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
        customDeviceWarning?.let(warnings::add)
        if (profile?.status?.event == "state_rejected") warnings += AppFailure(FailureKind.MIGRATION, "自动播放规则记录校验失败", "PROFILE_STATE_REJECTED", "rule_migration")
        return MigrationReport(warnings.isEmpty(), setOf("playback-profile", "playback-custom-device.json"), warnings)
    }

    private fun publish(phase: RuleUpdatePhase) {
        val manager = checkNotNull(profile)
        val active = manager.status.active
        val artifact = active?.module
        val version = RuleArtifactVersion(RuleArtifactKind.PROFILE, artifact?.version ?: manager.embeddedVersion,
            active?.revision?.toString() ?: "0", artifact?.sha256 ?: profileHash,
            active?.issuedAtSeconds?.times(1000), active?.expiresAtSeconds?.times(1000))
        mutableState.update { it.copy(phase = phase, activeProfile = version) }
    }

    private fun remember(candidate: RuleCandidate?) {
        pending = candidate
        val control = candidate?.control
        val version = control?.module?.let { artifact ->
            RuleArtifactVersion(RuleArtifactKind.PROFILE, artifact.version, control.revision.toString(),
                artifact.sha256, control.issuedAtSeconds * 1000, control.expiresAtSeconds * 1000)
        }
        mutableState.update { it.copy(available = listOfNotNull(version)) }
    }

    suspend fun close() = updates.withLock { profile?.close() }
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
