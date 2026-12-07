package rocks.aston.hongguotv.core.model

import kotlinx.coroutines.flow.StateFlow

enum class RuleArtifactKind { PROFILE, REPAIR_SCRIPT }
enum class RuleUpdatePhase { IDLE, CHECKING, AVAILABLE, DOWNLOADING, VERIFYING, ACTIVE, ROLLED_BACK, FAILED }
data class RuleArtifactVersion(
    val kind: RuleArtifactKind,
    val version: String,
    /** Decimal string preserves the full unsigned server revision range. */
    val revision: String,
    val sha256: String,
    val publishedAtMs: Long?,
    val expiresAtMs: Long?,
)

data class RuleUpdateState(
    val phase: RuleUpdatePhase = RuleUpdatePhase.IDLE,
    val activeProfile: RuleArtifactVersion? = null,
    val activeRepair: RuleArtifactVersion? = null,
    val available: List<RuleArtifactVersion> = emptyList(),
    val repairEnabled: Boolean = false,
    val checkedAtMs: Long? = null,
    val downloadedBytes: Long = 0,
    val totalBytes: Long? = null,
    val failure: AppFailure? = null,
)

/** Rules alone owns artifact files; the general data migration only invokes this adapter. */
interface RuleMigrationAdapter {
    suspend fun importExistingArtifacts(): MigrationReport
}

data class CustomPlaybackDevice(val did: String = "", val uid: String = "")

interface RuleUpdateRepository : RuleMigrationAdapter {
    val state: StateFlow<RuleUpdateState>
    val customDevice: StateFlow<CustomPlaybackDevice>
    suspend fun initialize()
    suspend fun check()
    suspend fun applyAvailable()
    suspend fun rollback(kind: RuleArtifactKind)
    suspend fun setRepairEnabled(enabled: Boolean)
    suspend fun setCustomDevice(value: CustomPlaybackDevice)
}

data class AppRelease(
    val versionName: String,
    val versionCode: Long,
    val channel: String,
    val downloadUrl: String,
    val sha256: String,
    val sizeBytes: Long?,
    val notes: String,
    val certificateSha256: String?,
)

enum class AppUpdatePhase { IDLE, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, VERIFYING, READY, INSTALLING, FAILED }
data class VerifiedApk(val path: String, val release: AppRelease, val verifiedAtMs: Long)
data class AppUpdateState(
    val currentVersionName: String,
    val currentVersionCode: Long,
    val channel: String,
    val phase: AppUpdatePhase = AppUpdatePhase.IDLE,
    val release: AppRelease? = null,
    val downloadedBytes: Long = 0,
    val totalBytes: Long? = null,
    val verifiedApk: VerifiedApk? = null,
    val canRequestPackageInstalls: Boolean = false,
    val failure: AppFailure? = null,
)

enum class InstallResult { PERMISSION_REQUIRED, INSTALLER_STARTED }
data class SavedApk(val displayName: String, val destinationUri: String, val sizeBytes: Long)

interface AppUpdateRepository {
    val state: StateFlow<AppUpdateState>
    suspend fun check()
    suspend fun download()
    suspend fun cancelDownload()
    suspend fun refreshInstallPermission()
    suspend fun install(): InstallResult
    /** destinationUri comes from the system document picker; never overwrite by guessing a filename. */
    suspend fun save(destinationUri: String): SavedApk
}

enum class AnnouncementLevel { INFO, WARNING, CRITICAL }
enum class AnnouncementActionKind { CHECK_RULES, OPEN_RULES, CHECK_APP_UPDATE, UNKNOWN }
data class AnnouncementAction(val kind: AnnouncementActionKind, val label: String, val minimumRuleRevision: String?)
data class Announcement(
    val id: String,
    val title: String,
    val summary: String,
    val body: String,
    val level: AnnouncementLevel,
    val publishedAtMs: Long?,
    val dismissible: Boolean,
    val action: AnnouncementAction? = null,
)

interface AnnouncementRepository {
    suspend fun announcements(forceRefresh: Boolean = false): List<Announcement>
}

data class ThirdPartyLicense(val name: String, val version: String?, val license: String, val sourceUrl: String?, val text: String)
data class AppInformation(val versionName: String, val versionCode: Long, val sourceRevision: String, val licenses: List<ThirdPartyLicense>)
