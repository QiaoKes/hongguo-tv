package rocks.aston.hongguotv.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import rocks.aston.hongguotv.core.model.*

data class SettingsUiState(
    val failure: AppFailure? = null,
    val busy: Boolean = false,
    val announcements: List<Announcement> = emptyList(),
    val unreadAnnouncements: Set<String> = emptySet(),
    val selectedAnnouncement: Announcement? = null,
    val showLicenses: Boolean = false,
    val selectedLicense: ThirdPartyLicense? = null,
    val savedApk: SavedApk? = null,
    val focusRequest: String? = null,
)

class SettingsViewModel(
    private val settings: SettingsRepository,
    private val rules: RuleUpdateRepository,
    private val updates: AppUpdateRepository,
    private val announcements: AnnouncementRepository,
    val information: AppInformation,
    private val navigator: Navigator,
) : ViewModel() {
    val preferences = settings.preferences
    val ruleState = rules.state
    val updateState = updates.state
    private val mutable = MutableStateFlow(SettingsUiState())
    val state = mutable.asStateFlow()
    private val restartNotices = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val restartRequired = restartNotices.asSharedFlow()
    init { refreshAnnouncements() }
    fun change(change: PreferenceChange) = operation {
        settings.update(change)
        if (change is PreferenceChange.HighResolutionUi) restartNotices.emit(Unit)
    }
    fun checkRules() = operation { rules.check() }
    fun applyRules() = operation { rules.applyAvailable() }
    fun rollbackRules(kind: RuleArtifactKind) = operation { rules.rollback(kind) }
    fun enableRepair(enabled: Boolean) = operation { rules.setRepairEnabled(enabled) }
    fun checkUpdates() = operation { updates.check() }
    fun downloadUpdate() = operation { updates.download() }
    fun cancelDownload() { viewModelScope.launch { updates.cancelDownload() } }
    fun refreshInstallPermission() { viewModelScope.launch { updates.refreshInstallPermission() } }
    fun installUpdate() = operation { if (updates.install() == InstallResult.PERMISSION_REQUIRED) navigator.openInstallPermission() }
    fun chooseSaveDestination() {
        val version = updateState.value.release?.versionName ?: return
        navigator.chooseApkSaveDestination("hongguo-tv-mpv-$version.apk")
    }
    fun saveApk(destinationUri: String) = operation { val saved = updates.save(destinationUri); mutable.update { it.copy(savedApk = saved) } }
    fun refreshAnnouncements(force: Boolean = false) = operation {
        val items = announcements.announcements(force)
        val unread = items.filterNot { settings.isAnnouncementRead(it.id) }.map { it.id }.toSet()
        mutable.update { it.copy(announcements = items, unreadAnnouncements = unread) }
    }
    fun openAnnouncement(item: Announcement) { mutable.update { it.copy(selectedAnnouncement = item) } }
    fun closeAnnouncement() { mutable.update { it.copy(selectedAnnouncement = null) } }
    fun acknowledgeAnnouncement(item: Announcement) = operation {
        settings.markAnnouncementRead(item.id)
        mutable.update { it.copy(unreadAnnouncements = it.unreadAnnouncements - item.id, selectedAnnouncement = null) }
    }
    fun announcementAction(item: Announcement) {
        when (item.action?.kind) {
            AnnouncementActionKind.CHECK_APP_UPDATE -> { closeAnnouncement(); checkUpdates() }
            AnnouncementActionKind.CHECK_RULES, AnnouncementActionKind.OPEN_RULES -> {
                val enabled = ruleState.value.repairEnabled
                mutable.update { it.copy(selectedAnnouncement = null, focusRequest = if (enabled) "settings:repair-check" else "settings:repair-toggle") }
                if (enabled) checkRules()
            }
            else -> Unit
        }
    }
    fun consumeFocusRequest() { mutable.update { it.copy(focusRequest = null) } }
    fun licenses(show: Boolean) { mutable.update { it.copy(showLicenses = show, selectedLicense = null) } }
    fun license(license: ThirdPartyLicense?) { mutable.update { it.copy(selectedLicense = license) } }
    private fun operation(block: suspend () -> Unit) {
        mutable.update { it.copy(failure = null) }
        viewModelScope.launch {
            try { block() }
            catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { mutable.update { it.copy(failure = (error as? AppException)?.failure ?: AppFailure(FailureKind.NETWORK, "操作未完成，请重试", retryable = true)) } }
        }
    }
}
