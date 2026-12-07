package rocks.aston.hongguotv.feature.settings

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import androidx.compose.ui.text.font.FontWeight
import rocks.aston.hongguotv.core.designsystem.TvDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import kotlinx.coroutines.launch
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.designsystem.TvAccountAction as TvButton
import rocks.aston.hongguotv.core.model.*

@Composable
fun SettingsRoute(viewModel: SettingsViewModel, modifier: Modifier = Modifier) {
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val rules by viewModel.ruleState.collectAsStateWithLifecycle()
    val update by viewModel.updateState.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val restartMessage = tvText("settings.restartRequired")
    val list = rememberLazyListState()
    val focus = LocalTvFocusRegistry.current
    val visibleAnnouncements = state.announcements.filter { it.id in state.unreadAnnouncements }
    LaunchedEffect(viewModel, context, restartMessage) {
        viewModel.restartRequired.collect { Toast.makeText(context, restartMessage, Toast.LENGTH_SHORT).show() }
    }
    LaunchedEffect(state.focusRequest, visibleAnnouncements.isNotEmpty()) {
        state.focusRequest?.let { key -> list.scrollToItem(if (visibleAnnouncements.isNotEmpty()) 2 else 1); withFrameNanos { }; focus?.request(key); viewModel.consumeFocusRequest() }
    }
    DisposableEffect(owner, viewModel) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshInstallPermission() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LazyColumn(modifier.fillMaxSize().padding(horizontal = tvDp(37)), state = list, contentPadding = PaddingValues(vertical = tvDp(24)), verticalArrangement = Arrangement.spacedBy(tvDp(24))) {
        item(key = "header") { Text(tvText("settings.title"), fontSize = tvSp(32), fontWeight = FontWeight.Bold); state.failure?.let { Text(it.message, color = HongguoColors.Accent); TvButton(tvText("common.retry"), { viewModel.refreshAnnouncements(true) }) } }
        if (visibleAnnouncements.isNotEmpty()) item(key = "announcements") {
            SettingsCard(tvText("settings.announcementsTitle"), null) {
                visibleAnnouncements.forEachIndexed { index, announcement ->
                    if (index > 0) Box(Modifier.fillMaxWidth().height(tvDp(1)).background(Color.White.copy(alpha = .1f)))
                    Column(Modifier.fillMaxWidth().padding(vertical = tvDp(12)), verticalArrangement = Arrangement.spacedBy(tvDp(7))) {
                        Text(tvContent(announcement.title), fontSize = tvSp(18), fontWeight = FontWeight.Bold, color = Color(0xFFF5F5F8))
                        if (announcement.summary.isNotBlank()) Text(tvContent(announcement.summary), fontSize = tvSp(16), color = Color(0xFFE1E1E7))
                        if (announcement.body.isNotBlank() && announcement.body != announcement.summary) Text(tvContent(announcement.body), fontSize = tvSp(16), color = Color(0xFFAAAAB7), lineHeight = tvSp(26))
                        AnnouncementActions(announcement, rules, viewModel)
                    }
                }
            }
        }
        item(key = "rules") { RulesSettingsCard(rules, viewModel) }
        item(key = "sidebar") { SettingsChoices("settings.sidebar", null, listOf(SidebarMode.EXPANDED to tvText("settings.sidebarExpanded"), SidebarMode.ICONS to tvText("settings.sidebarIcons")), preferences.sidebar) { viewModel.change(PreferenceChange.Sidebar(it)) } }
        item(key = "startup") { SettingsChoices("settings.startupPage", null, StartupPage.entries.map { it to tvText(when (it) { StartupPage.RECOMMENDED -> "nav.recommend"; StartupPage.RANKS -> "nav.rank"; StartupPage.NEW_SERIES -> "nav.new"; StartupPage.HISTORY -> "nav.history"; StartupPage.FAVORITES -> "nav.favorites" }) }, preferences.startupPage) { viewModel.change(PreferenceChange.Startup(it)) } }
        item(key = "locale") { SettingsChoices("settings.language", null, listOf(AppLocale.SIMPLIFIED_CHINESE to "简体中文", AppLocale.TRADITIONAL_CHINESE to "繁體中文", AppLocale.JAPANESE to "日本語"), preferences.locale) { viewModel.change(PreferenceChange.Locale(it)) } }
        item(key = "highResolutionUi") { SettingsToggle("settings.highResolutionUi", null, preferences.highResolutionUi) { viewModel.change(PreferenceChange.HighResolutionUi(it)) } }
        item(key = "direction") { SettingsChoices("settings.recommendationDirection", "settings.recommendationDirectionDescription", listOf(RecommendationDirection.ALL to tvText("settings.recommendationDirectionAll"), RecommendationDirection.LANDSCAPE to tvText("settings.recommendationDirectionLandscape"), RecommendationDirection.PORTRAIT to tvText("settings.recommendationDirectionPortrait")), preferences.recommendationDirection) { viewModel.change(PreferenceChange.Direction(it)) } }
        item(key = "autoCinema") { SettingsToggle("settings.autoCinema", "settings.autoCinemaDescription", preferences.autoCinema) { viewModel.change(PreferenceChange.AutoCinema(it)) } }
        item(key = "recommendationCinema") { SettingsToggle("settings.recommendationAutoCinema", "settings.recommendationAutoCinemaDescription", preferences.recommendationAutoCinema) { viewModel.change(PreferenceChange.RecommendationAutoCinema(it)) } }
        item(key = "portrait") { SettingsChoices("settings.portraitBackground", "settings.portraitBackgroundDescription", listOf(PortraitBackground.BLACK to tvText("settings.portraitBackgroundBlack"), PortraitBackground.BLUR to tvText("settings.portraitBackgroundBlur")), preferences.playback.portraitBackground) { viewModel.change(PreferenceChange.Portrait(it)) } }
        item(key = "danmakuRegion") { SettingsChoices("settings.danmakuRegion", null, listOf(DanmakuRegion.FULL to tvText("settings.danmakuRegionDefault"), DanmakuRegion.HALF to tvText("settings.danmakuRegionHalf"), DanmakuRegion.QUARTER to tvText("settings.danmakuRegionQuarter")), preferences.playback.danmaku.region) { viewModel.change(PreferenceChange.DanmakuArea(it)) } }
        item(key = "danmakuSize") { SettingsChoices("settings.danmakuSize", null, listOf(100, 125, 150, 175, 200).map { it to tvText("settings.danmakuSize$it") }, preferences.playback.danmaku.textScalePercent, contentBefore = { DanmakuSizePreview(preferences.playback.danmaku.textScalePercent) }) { viewModel.change(PreferenceChange.DanmakuTextScale(it)) } }
        item(key = "prefetch") { SettingsChoices("settings.episodePrefetch", "settings.episodePrefetchDescription", listOf(PrefetchMode.PARTIAL to tvText("settings.episodePrefetchRange"), PrefetchMode.FULL to tvText("settings.episodePrefetchFull")), preferences.playback.prefetch) { viewModel.change(PreferenceChange.Prefetch(it)) } }
        item(key = "decode") { SettingsChoices("settings.playback", "settings.playbackDescription", listOf(DecodeMode.AUTO to tvText("settings.autoDecode"), DecodeMode.SOFTWARE to tvText("settings.softwareDecode")), preferences.playback.decodeMode) { viewModel.change(PreferenceChange.Decode(it)) } }
        item(key = "updates") {
            SettingsCard(tvText("settings.updates"), tvText("settings.currentVersion") + update.currentVersionName) {
                updateLabel(update)?.let { Text(it, color = HongguoColors.Muted) }
                update.failure?.let { Text(it.message, color = HongguoColors.Accent) }
                update.release?.let { release ->
                    if (update.phase != AppUpdatePhase.AVAILABLE) Text(release.versionName, color = HongguoColors.Accent, fontSize = tvSp(23))
                    if (release.notes.isNotBlank()) Text(tvContent(release.notes), color = HongguoColors.Muted, fontSize = tvSp(15))
                }
                if (update.phase == AppUpdatePhase.DOWNLOADING) {
                    TvButton(tvText("common.cancel"), viewModel::cancelDownload)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(tvDp(10))) {
                        TvButton(tvText("settings.checkUpdates"), viewModel::checkUpdates, enabled = update.phase !in setOf(AppUpdatePhase.CHECKING, AppUpdatePhase.VERIFYING, AppUpdatePhase.INSTALLING), focusKey = "settings:update-check")
                        if (update.phase == AppUpdatePhase.AVAILABLE || update.phase == AppUpdatePhase.FAILED && update.release != null) TvButton(settingsLabel("下载更新", "下載更新", "更新をダウンロード"), viewModel::downloadUpdate)
                        if (update.verifiedApk != null) {
                            TvButton(tvText("ui.installUpdate"), viewModel::installUpdate)
                            TvButton(settingsLabel("保存安装包", "儲存安裝套件", "APKを保存"), viewModel::chooseSaveDestination)
                        }
                    }
                }
                state.savedApk?.let { Text(it.displayName, color = HongguoColors.Accent) }
                TvButton(tvText("settings.licenses"), { viewModel.licenses(true) }, focusKey = "settings:licenses")
            }
        }
    }
    state.selectedAnnouncement?.let { announcement -> SettingsModal(tvContent(announcement.title), viewModel::closeAnnouncement) {
        Text(tvContent(announcement.body.ifBlank { announcement.summary }), color = HongguoColors.Muted)
        if (announcement.action?.kind == AnnouncementActionKind.OPEN_RULES || announcement.action?.kind == AnnouncementActionKind.CHECK_RULES) Text(tvText(announcementRuleState(announcement, rules)), color = HongguoColors.Muted)
        announcement.action?.let { action -> TvButton(tvContent(action.label.ifBlank { tvText(if (action.kind == AnnouncementActionKind.CHECK_APP_UPDATE) "settings.checkUpdates" else "repair.check") }), { viewModel.announcementAction(announcement) }) }
        if (announcement.dismissible) TvButton(tvText("settings.announcementAcknowledge"), { viewModel.acknowledgeAnnouncement(announcement) })
    } }
    if (state.showLicenses) SettingsLicensesDialog(viewModel.information, state.selectedLicense, viewModel::license) { viewModel.licenses(false) }
}

@Composable
internal fun SettingsLicensesDialog(information: AppInformation, selected: ThirdPartyLicense?, select: (ThirdPartyLicense?) -> Unit, close: () -> Unit) {
    val focus = LocalTvFocusRegistry.current
    var lastLicense by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(selected?.name) {
        if (selected != null) focus?.request("settings-licenses:back")
        else lastLicense?.let { focus?.request("settings-license:$it") }
    }
    SettingsModal(tvText("settings.licenses"), close) {
        Text("${information.versionName} (${information.versionCode})", color = HongguoColors.Muted)
        selected?.let { license ->
            TvButton(tvText("common.back"), { select(null) }, focusKey = "settings-licenses:back")
            Text(license.name + " · " + license.license, fontWeight = FontWeight.Bold)
            Text(license.sourceUrl.orEmpty(), color = HongguoColors.Muted)
            key(license.name) { SettingsLicenseBody(license.text) }
        } ?: information.licenses.forEach { license -> TvButton(license.name + " " + license.version.orEmpty(), { lastLicense = license.name; select(license) }, focusKey = "settings-license:${license.name}") }
    }
}

@Composable
private fun SettingsLicenseBody(text: String) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val focus = LocalTvFocusRegistry.current
    var focused by remember { mutableStateOf(false) }
    val step = with(LocalDensity.current) { tvDp(120).toPx() }
    Box(Modifier.fillMaxWidth().heightIn(max = tvDp(260)).testTag("settings-license-body").tvFocus("settings-licenses:body").onFocusChanged { focused = it.isFocused }.onPreviewKeyEvent { event ->
        if (event.key != Key.DirectionDown && event.key != Key.DirectionUp) return@onPreviewKeyEvent false
        if (event.type == KeyEventType.KeyDown) {
            if (event.key == Key.DirectionUp && scroll.value == 0) focus?.request("settings-licenses:back")
            else scope.launch { scroll.scrollBy(if (event.key == Key.DirectionDown) step else -step) }
        }
        true
    }.focusable().border(if (focused) tvDp(2) else tvDp(0), if (focused) Color.White else Color.Transparent, RoundedCornerShape(tvDp(5))).padding(tvDp(6)).verticalScroll(scroll)) {
        Text(text, fontSize = tvSp(14))
    }
}

@Composable
private fun SettingsCard(title: String, description: String?, heading: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.widthIn(max = tvDp(1120)).fillMaxWidth().background(Color(0xFF181820), RoundedCornerShape(tvDp(16))).border(tvDp(1), Color(0xFF30303A), RoundedCornerShape(tvDp(16))).padding(tvDp(32)), verticalArrangement = Arrangement.spacedBy(tvDp(16))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f), fontSize = tvSp(23), fontWeight = FontWeight.Bold); heading() }
        if (!description.isNullOrBlank()) Text(description, color = Color(0xFFA9A9B5), fontSize = tvSp(16), lineHeight = tvSp(26))
        content()
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> SettingsChoices(titleKey: String, descriptionKey: String?, options: List<Pair<T, String>>, selected: T, contentBefore: (@Composable () -> Unit)? = null, onSelect: (T) -> Unit) {
    SettingsCard(tvText(titleKey), descriptionKey?.let { tvText(it) }) {
        contentBefore?.invoke()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(tvDp(13)), verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
            options.forEach { (value, text) -> TvButton(text, { onSelect(value) }, selected = value == selected, focusKey = "settings:$titleKey:$value") }
        }
    }
}
@Composable
private fun SettingsToggle(titleKey: String, descriptionKey: String?, enabled: Boolean, onChange: (Boolean) -> Unit) {
    SettingsCard(tvText(titleKey), descriptionKey?.let { tvText(it) }) { TvButton(tvText(if (enabled) "settings.autoCinemaEnabled" else "settings.autoCinemaDisabled"), { onChange(!enabled) }, selected = enabled, focusKey = "settings:$titleKey") }
}
@Composable
private fun SettingsModal(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(tvDp(720)).heightIn(max = tvDp(600)).background(HongguoColors.Surface, RoundedCornerShape(tvDp(18))).verticalScroll(rememberScrollState()).padding(tvDp(26)), verticalArrangement = Arrangement.spacedBy(tvDp(16))) {
            Text(title, fontSize = tvSp(26), fontWeight = FontWeight.Bold)
            TvButton(tvText("common.close"), close, focusKey = "settings-modal:close")
            content()
        }
    }
}
@Composable
private fun updateLabel(state: AppUpdateState): String? = when (state.phase) {
    AppUpdatePhase.CHECKING -> tvText("ui.checking")
    AppUpdatePhase.DOWNLOADING -> tvText("ui.downloadingPercent", "percent" to (state.downloadedBytes * 100 / (state.totalBytes ?: 1).coerceAtLeast(1)))
    AppUpdatePhase.AVAILABLE -> tvText("ui.newVersionNotice", "version" to state.release?.versionName.orEmpty())
    AppUpdatePhase.CURRENT -> settingsLabel("已是最新版本", "已是最新版本", "最新バージョンです")
    AppUpdatePhase.READY -> settingsLabel("安装包已验证，可以安装", "安裝套件已驗證，可以安裝", "APKの検証が完了しました")
    AppUpdatePhase.VERIFYING -> settingsLabel("正在校验安装包", "正在驗證安裝套件", "APKを検証中")
    AppUpdatePhase.INSTALLING -> settingsLabel("请在系统界面完成安装", "請在系統畫面完成安裝", "システム画面でインストールしてください")
    AppUpdatePhase.FAILED -> tvText("common.operationFailed")
    AppUpdatePhase.IDLE -> null
}
private fun ruleStatusKey(phase: RuleUpdatePhase) = when (phase) {
    RuleUpdatePhase.IDLE -> "repair.notChecked"; RuleUpdatePhase.CHECKING, RuleUpdatePhase.DOWNLOADING, RuleUpdatePhase.VERIFYING -> "repair.checking"; RuleUpdatePhase.AVAILABLE -> "repair.available"; RuleUpdatePhase.ACTIVE -> "repair.ready"; RuleUpdatePhase.ROLLED_BACK -> "repair.rolledBack"; RuleUpdatePhase.FAILED -> "repair.failed"
}
@Composable
internal fun settingsLabel(zh: String, tw: String, ja: String) = when (LocalTvStrings.current.locale) { "zh-TW" -> tw; "ja-JP" -> ja; else -> zh }

internal fun announcementRuleState(announcement: Announcement, rules: RuleUpdateState): String {
    if (!rules.repairEnabled) return "repair.announcementOff"
    if (rules.phase in setOf(RuleUpdatePhase.CHECKING, RuleUpdatePhase.DOWNLOADING, RuleUpdatePhase.VERIFYING)) return "repair.checking"
    val minimum = announcement.action?.minimumRuleRevision?.toBigIntegerOrNull()
    val active = rules.activeRepair?.revision?.toBigIntegerOrNull()
    return if (minimum != null && minimum.signum() > 0 && active != null && active >= minimum) "repair.announcementReady" else "repair.announcementPending"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnnouncementActions(announcement: Announcement, rules: RuleUpdateState, viewModel: SettingsViewModel) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(tvDp(13)), verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
        announcement.action?.let { action -> TvButton(tvContent(action.label.ifBlank { tvText(if (action.kind == AnnouncementActionKind.CHECK_APP_UPDATE) "settings.checkUpdates" else "repair.announcementAction") }), { viewModel.announcementAction(announcement) }, focusKey = "announcement:${announcement.id}:action") }
        if (announcement.dismissible) TvButton(tvText("settings.announcementAcknowledge"), { viewModel.acknowledgeAnnouncement(announcement) }, focusKey = "announcement:${announcement.id}:ack")
    }
    if (announcement.action?.kind in setOf(AnnouncementActionKind.OPEN_RULES, AnnouncementActionKind.CHECK_RULES)) Text(tvText(announcementRuleState(announcement, rules)), color = Color(0xFFA9A9B5), fontSize = tvSp(14))
}
@Composable
private fun DanmakuSizePreview(percent: Int) {
    val scale = percent.coerceIn(100, 200) / 100f
    val shape = RoundedCornerShape(tvDp(10))
    Row(Modifier.fillMaxWidth().heightIn(min = tvDp(88)).background(Color(0xFF101015), shape).border(tvDp(1), Color(0xFF30303A), shape).padding(horizontal = tvDp(16), vertical = tvDp(8)), verticalAlignment = Alignment.CenterVertically) {
        Text(tvText("settings.danmakuSizeSample").substringBefore('['), fontSize = tvSp((20 * scale).toInt()), maxLines = 1, overflow = TextOverflow.Ellipsis)
        // The same bundled source emoji used by playback, with the same 1.25em geometry.
        AsyncImage("file:///android_asset/player/emoji/20.webp", "[笑哭]", Modifier.size(tvDp((25 * scale).toInt())))
        Text(" ♥128", fontSize = tvSp((20 * scale).toInt()))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RulesSettingsCard(rules: RuleUpdateState, viewModel: SettingsViewModel) {
    SettingsCard(tvText("repair.eyebrow"), null) {
        Column(Modifier.padding(vertical = tvDp(19)), verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
            val repair = rules.activeRepair?.takeIf { rules.repairEnabled }
            val active = repair ?: rules.activeProfile
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(13))) {
                Text(tvText(if (repair != null) "repair.repairRule" else if (active != null) "repair.defaultRule" else "repair.builtinRule"), fontSize = tvSp(26), fontWeight = FontWeight.SemiBold)
            }
            active?.let { Text(tvText("repair.version", "version" to it.version), color = Color(0xFFB7B7C2), fontSize = tvSp(15)) }
        }
        Box(Modifier.fillMaxWidth().height(tvDp(1)).background(Color(0xFF30303A)))
        Row(Modifier.fillMaxWidth().padding(vertical = tvDp(17)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(16))) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(tvDp(6))) {
                Text(tvText("repair.title"), fontSize = tvSp(16), fontWeight = FontWeight.Bold)
            }
            val shape = RoundedCornerShape(tvDp(10))
            Button({ viewModel.enableRepair(!rules.repairEnabled) }, Modifier.tvFocus("settings:repair-toggle"), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
                colors = ButtonDefaults.colors(containerColor = Color(0xFF26262E), focusedContainerColor = Color(0xFF484856)), border = ButtonDefaults.border(border = Border(BorderStroke(tvDp(1), Color(0xFF45454F)), shape = shape), focusedBorder = Border(BorderStroke(tvDp(2), Color.White), shape = shape)), contentPadding = PaddingValues(horizontal = tvDp(16), vertical = tvDp(13))) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(13))) {
                    Text(tvText(if (rules.repairEnabled) "repair.onLabel" else "repair.offLabel"), fontSize = tvSp(16))
                    Box(Modifier.width(tvDp(43)).height(tvDp(24)).background(if (rules.repairEnabled) Color(0xFFBD7F4C) else Color(0xFF50505B), RoundedCornerShape(tvDp(16))).padding(tvDp(3)), contentAlignment = if (rules.repairEnabled) Alignment.CenterEnd else Alignment.CenterStart) {
                        Box(Modifier.size(tvDp(18)).background(if (rules.repairEnabled) Color.White else Color(0xFFD5D5DB), RoundedCornerShape(tvDp(16))))
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(tvDp(1)).background(Color(0xFF30303A)))
        rules.checkedAtMs?.let { Text(tvText("repair.checked", "time" to DateFormats.dateTime(it, includeSeconds = true)), color = Color(0xFFB7B7C2), fontSize = tvSp(15)) }
        Text(tvText(ruleStatusKey(rules.phase)), color = Color(0xFFB7B7C2), fontSize = tvSp(16))
        rules.failure?.let { Text(it.message, color = HongguoColors.Accent) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(tvDp(13)), verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
            TvButton(tvText("repair.check"), viewModel::checkRules, enabled = rules.phase !in setOf(RuleUpdatePhase.CHECKING, RuleUpdatePhase.DOWNLOADING, RuleUpdatePhase.VERIFYING), focusKey = "settings:repair-check")
            if (rules.available.isNotEmpty()) TvButton(tvText("repair.announcementAction"), viewModel::applyRules)
        }
    }
}
