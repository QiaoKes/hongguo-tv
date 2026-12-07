package rocks.aston.hongguotv.feature.account

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import rocks.aston.hongguotv.core.designsystem.TvDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.designsystem.TvAccountAction as TvButton
import rocks.aston.hongguotv.core.model.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountRoute(viewModel: AccountViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val account by viewModel.account.collectAsStateWithLifecycle()
    val library by viewModel.libraryState.collectAsStateWithLifecycle()
    val input by viewModel.input.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val focus = LocalTvFocusRegistry.current
    var returnFocus by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    DisposableEffect(viewModel, owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.foreground(true)
            if (event == Lifecycle.Event.ON_PAUSE) viewModel.foreground(false)
        }
        owner.lifecycle.addObserver(observer)
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) viewModel.foreground(true)
        onDispose { owner.lifecycle.removeObserver(observer); viewModel.leave() }
    }
    val qrActive = state.method == LoginMethod.QR_CODE && !account.loggedIn &&
        (state.busy || account.qrLogin?.phase in setOf(QrLoginPhase.WAITING, QrLoginPhase.SCANNED, QrLoginPhase.CONFIRMED))
    BackHandler(state.editor != null || account.outgoingSms != null || qrActive) {
        if (state.editor != null) {
            returnFocus = if (state.editor == PhoneInputPurpose.PHONE_NUMBER) "account:phone-input" else "account:code-input"
            viewModel.closeEditor()
        } else {
            returnFocus = "account:phone-input"
            viewModel.cancelLogin()
        }
    }
    LaunchedEffect(returnFocus, state.editor, state.method, account.outgoingSms) {
        if (state.editor == null && state.method != LoginMethod.QR_CODE && account.outgoingSms == null) {
            returnFocus?.let { focus?.request(it); returnFocus = null }
        }
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = tvDp(37), vertical = tvDp(24)), verticalArrangement = Arrangement.spacedBy(tvDp(32))) {
        Text(tvText("account.title"), fontSize = tvSp(32), fontWeight = FontWeight.Bold)
        Row(Modifier.widthIn(max = tvDp(1120)).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(tvDp(24))) {
            AccountCard(Modifier.weight(1f).fillMaxHeight()) {
                if (account.loggedIn) {
                    account.profile?.let { profile ->
                        AccountProfileIcon()
                        Text(tvContent(profile.name), fontSize = tvSp(28), fontWeight = FontWeight.Bold)
                        Text(profile.phone, color = HongguoColors.Muted)
                    }
                    TvButton(tvText("account.logout"), viewModel::requestLogout, enabled = !state.busy, focusKey = "account:logout")
                } else if (account.outgoingSms != null) {
                    val sms = account.outgoingSms!!
                    Text(tvText("account.mfaTitle"), fontSize = tvSp(24))
                    Text(tvText("account.mfaDescription"), color = HongguoColors.Muted)
                    val expired = sms.safetyDeadlineMs?.let { it <= now } ?: false
                    sms.safetyDeadlineMs?.let { deadline -> Text(if (expired) tvText("ui.verificationExpired") else tvText("ui.verificationRemaining", "value" to "${((deadline - now).coerceAtLeast(0) / 60000)}:${"%02d".format(((deadline - now).coerceAtLeast(0) / 1000) % 60)}"), color = Color(0xFFA9A9B5), fontSize = tvSp(14)) }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(tvDp(12)), verticalArrangement = Arrangement.spacedBy(tvDp(12))) {
                        Column(Modifier.widthIn(min = tvDp(160)).weight(1f), verticalArrangement = Arrangement.spacedBy(tvDp(8))) {
                            Text(tvText("account.recipient"), color = Color(0xFFA9A9B5), fontSize = tvSp(14))
                            Text(sms.destination, Modifier.fillMaxWidth().background(Color(0xFF101016), RoundedCornerShape(tvDp(6))).padding(tvDp(10)), fontSize = tvSp(22))
                            Text(tvText("account.smsContent"), color = Color(0xFFA9A9B5), fontSize = tvSp(14))
                            Text(sms.content, Modifier.fillMaxWidth().background(Color(0xFF101016), RoundedCornerShape(tvDp(6))).padding(tvDp(10)), fontSize = tvSp(22))
                        }
                        if (sms.qr.isNotBlank()) {
                            val qrShape = RoundedCornerShape(tvDp(10))
                            Button({ viewModel.enlargeQr(sms.qr) }, Modifier.width(tvDp(194)).tvFocus("account:sms-qr").height(IntrinsicSize.Min), shape = ButtonDefaults.shape(qrShape), scale = ButtonDefaults.scale(focusedScale = 1f), colors = ButtonDefaults.colors(containerColor = Color.White, focusedContainerColor = Color.White), contentPadding = PaddingValues(tvDp(10))) {
                                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    AsyncImage(sms.qr, tvText("account.smsQrAlt"), Modifier.size(tvDp(170)))
                                    Text(tvText("account.scanSms"), Modifier.padding(top = tvDp(7)), color = Color(0xFF4A4A58), fontSize = tvSp(12))
                                }
                            }
                        }
                    }
                    Text(accountLabel("扫码填写短信，核对后手动发送", "掃碼填寫簡訊，核對後手動發送", "QRコードでSMSを作成し、内容を確認して送信してください"), color = HongguoColors.Muted, fontSize = tvSp(14))
                    Text(tvText("account.mfaSendHint"), color = HongguoColors.Muted, fontSize = tvSp(14))
                    Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                        TvButton(tvText(if (state.busy) "ui.waitingConfirm" else "account.sent"), viewModel::verifySms, enabled = !state.busy && !expired)
                        TvButton(tvText("account.cancelVerification"), viewModel::cancelLogin)
                    }
                } else {
                    if (account.qrLoginAvailable) FlowRow(Modifier.padding(bottom = tvDp(8)), horizontalArrangement = Arrangement.spacedBy(tvDp(13)), verticalArrangement = Arrangement.spacedBy(tvDp(8))) {
                        AccountLoginMethod(tvText("account.qrLogin"), state.method == LoginMethod.QR_CODE, { viewModel.chooseMethod(LoginMethod.QR_CODE) }, enabled = !state.busy, focusKey = "account:qr")
                        AccountLoginMethod(tvText("account.phoneLogin"), state.method != LoginMethod.QR_CODE, { viewModel.chooseMethod(LoginMethod.PHONE_CODE) }, enabled = !state.busy, focusKey = "account:phone")
                    }
                    if (state.method == LoginMethod.QR_CODE) {
                        Text(tvText("account.qrLogin"), fontSize = tvSp(23), fontWeight = FontWeight.Bold)
                        Text(tvText("account.qrHint"), color = HongguoColors.Muted)
                        account.qrLogin?.let { qr ->
                            if (qr.image.isNotBlank()) AsyncImage(qr.image, tvText("account.qrAlt"), Modifier.size(tvDp(280)).background(Color.White, RoundedCornerShape(tvDp(8))).align(Alignment.CenterHorizontally))
                            Text(tvText(when (qr.phase) {
                                QrLoginPhase.WAITING -> "account.qrPending"; QrLoginPhase.SCANNED -> "account.qrScanned"; QrLoginPhase.CONFIRMED -> "account.qrProcessing"; QrLoginPhase.EXPIRED -> "account.qrExpired"; QrLoginPhase.CANCELED -> "account.qrCancelled"; QrLoginPhase.FAILED -> "account.qrFailed"
                            }), Modifier.fillMaxWidth(), fontSize = tvSp(18), textAlign = TextAlign.Center)
                            if (qr.expiresAtMs > now) Text(tvText("account.qrExpiry", "value" to ((qr.expiresAtMs - now) / 1000)), Modifier.fillMaxWidth(), color = HongguoColors.Muted, textAlign = TextAlign.Center)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                            TvButton(tvText("account.qrRefresh"), viewModel::refreshQr, enabled = !state.busy, selected = true)
                            TvButton(tvText("common.cancel"), viewModel::cancelLogin)
                        }
                    } else {
                        val codePhase = account.phase == LoginPhase.CODE_SENT || account.appCodeAvailable || state.method == LoginMethod.APP_CODE || account.smsDeliveryState == SmsDeliveryState.UNCERTAIN
                        Text(tvText("account.phoneLogin"), fontSize = tvSp(23), fontWeight = FontWeight.Bold)
                        Text(tvText("ui.phoneLabel"), color = HongguoColors.Muted)
                        Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
                            AccountInput(tvText(state.country.labelKey) + " " + state.country.code + " ⌄", { viewModel.chooseCountry(true) }, Modifier.width(tvDp(164)), enabled = !state.busy && (state.method == LoginMethod.APP_CODE || account.phase != LoginPhase.CODE_SENT), focusKey = "account:country", country = true)
                            AccountInput(state.phone.ifEmpty { tvText("ui.inputPhone") }, { viewModel.edit(PhoneInputPurpose.PHONE_NUMBER) }, Modifier.weight(1f), enabled = !state.busy && (state.method == LoginMethod.APP_CODE || account.phase != LoginPhase.CODE_SENT), focusKey = "account:phone-input", empty = state.phone.isEmpty())
                        }
                        if (codePhase) {
                            Text(tvText("ui.codeLabel"), color = Color(0xFFBBBCC8), fontSize = tvSp(16))
                            AccountInput(state.code.ifEmpty { tvText("ui.inputCode") }, { viewModel.edit(if (state.method == LoginMethod.APP_CODE) PhoneInputPurpose.APP_CODE else PhoneInputPurpose.VERIFICATION_CODE) }, Modifier.fillMaxWidth(), enabled = !state.busy, focusKey = "account:code-input", empty = state.code.isEmpty())
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(tvDp(13)), verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
                            val seconds = ((account.retryAtMs ?: 0L) - now).coerceAtLeast(0) / 1000
                            TvButton(tvText("account.getCode") + if (seconds > 0) " ($seconds)" else "", viewModel::sendCode, enabled = !state.busy && seconds <= 0, focusKey = "account:send")
                            if (codePhase) TvButton(tvText("account.login"), viewModel::login, enabled = !state.busy && state.code.length >= 4, selected = true, focusKey = "account:login")
                            if (codePhase) TvButton(tvText("account.changePhone"), viewModel::changePhone, enabled = !state.busy)
                        }
                        when (account.smsDeliveryState) {
                            SmsDeliveryState.UNCERTAIN -> Text(accountLabel("短信发送结果待确认；如已收到，可直接填写验证码", "簡訊發送結果待確認；如已收到，可直接填寫驗證碼", "SMSの送信結果を確認できません。届いている場合は認証コードを入力してください"), color = HongguoColors.Muted, fontSize = tvSp(14))
                            SmsDeliveryState.SENT -> Text(accountLabel("验证码已发送", "驗證碼已發送", "認証コードを送信しました"), color = HongguoColors.Accent)
                            SmsDeliveryState.RATE_LIMITED -> Text(accountLabel("请求过于频繁，请等待后重试", "請求過於頻繁，請稍候重試", "しばらく待ってから再試行してください"), color = HongguoColors.Accent)
                            else -> Unit
                        }
                        if (account.appCodeAvailable || state.country.code != "+86") {
                            Text(tvText("ui.appCodePrehint"), color = HongguoColors.Muted, fontSize = tvSp(14))
                            TvButton(tvText("ui.appCodeFallbackTitle"), { viewModel.chooseMethod(LoginMethod.APP_CODE) }, enabled = !state.busy, selected = state.method == LoginMethod.APP_CODE)
                            if (state.method == LoginMethod.APP_CODE) (1..3).forEach { Text(tvText("ui.appCodeFallbackStep$it"), color = HongguoColors.Muted, fontSize = tvSp(14)) }
                        }
                    }
                }
                if (state.busy) Text(tvText("common.loading"), color = HongguoColors.Muted)
                (state.failure ?: account.failure)?.let { Text(it.message, color = HongguoColors.Accent, fontSize = tvSp(16)) }
            }
            AccountCard(Modifier.weight(1f).fillMaxHeight()) {
                Text(tvText("account.cloudSync"), fontSize = tvSp(24))
                Text(if (account.loggedIn) syncLabel(library.sync) else accountLabel("未登录", "未登入", "ログインしていません"), color = if (library.sync.failure != null) HongguoColors.Accent else Color.White, fontSize = tvSp(20))
                if (account.loggedIn && library.sync.pendingCount > 0) Text(tvText("ui.pendingRecords", "value" to library.sync.pendingCount), color = Color(0xFFA9A9B5))
                TvButton(tvText("account.syncNow"), viewModel::sync, enabled = account.loggedIn && !state.busy, selected = true, focusKey = "account:sync")
                TvButton(tvText("account.mergeHistory"), viewModel::importHistory, enabled = account.loggedIn && !state.busy && account.guestHistory.available > 0, focusKey = "account:import")
                if (account.loggedIn && account.guestHistory.available > 0) Text(tvText("ui.mergeAvailable", "value" to account.guestHistory.available), color = Color(0xFFA9A9B5), fontSize = tvSp(14))
                state.imported?.let { Text(tvText("ui.merged", "value" to it.imported), color = HongguoColors.Accent); if (it.remaining > 0) Text(tvText("ui.mergeRemaining", "value" to it.remaining), color = Color(0xFFA9A9B5)) }
            }
        }
    }
    if (state.choosingCountry) AccountCountryDialog(state.country, viewModel::country) { viewModel.chooseCountry(false) }
    if (state.editor != null) NumericInputDialog(state, input, viewModel, done = {
        val codePhase = account.phase == LoginPhase.CODE_SENT || account.appCodeAvailable || state.method == LoginMethod.APP_CODE || account.smsDeliveryState == SmsDeliveryState.UNCERTAIN
        returnFocus = if (state.editor == PhoneInputPurpose.PHONE_NUMBER) if (codePhase) "account:code-input" else "account:send" else "account:login"
        viewModel.closeEditor()
    }) {
        returnFocus = if (state.editor == PhoneInputPurpose.PHONE_NUMBER) "account:phone-input" else "account:code-input"
        viewModel.closeEditor()
    }
    state.enlargedQr?.let { qr -> AccountModal(tvText("account.smsQrAlt"), { viewModel.enlargeQr(null) }) { AsyncImage(qr, tvText("account.smsQrAlt"), Modifier.size(tvDp(380))) } }
    if (state.confirmLogout) AccountModal(tvText("ui.logoutTitle"), viewModel::dismissLogout, width = 540, showClose = false) {
        Text(tvText("ui.logoutCopy"), color = HongguoColors.Muted, fontSize = tvSp(16))
        Row(horizontalArrangement = Arrangement.spacedBy(tvDp(16))) { TvButton(tvText("common.cancel"), viewModel::dismissLogout); TvButton(tvText("ui.logout"), viewModel::logout, selected = true) }
    }
}

@Composable
private fun AccountCountryDialog(selected: PhoneCountry, choose: (PhoneCountry) -> Unit, close: () -> Unit) {
    val list = rememberLazyListState()
    val focus = LocalTvFocusRegistry.current
    val height = (LocalConfiguration.current.screenHeightDp * .82f).dp
    LaunchedEffect(Unit) {
        list.scrollToItem(phoneCountries.indexOf(selected).coerceAtLeast(0))
        focus?.request("country:${selected.code}")
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(tvDp(12))
        Column(Modifier.width(tvDp(620)).heightIn(min = tvDp(280), max = tvDp(680)).height(height).background(Color(0xFF1C1D27), shape).border(tvDp(1), Color(0xFF474653), shape).padding(horizontal = tvDp(24), vertical = tvDp(20))) {
            Row(Modifier.fillMaxWidth().heightIn(min = tvDp(44)).padding(bottom = tvDp(8)), verticalAlignment = Alignment.CenterVertically) {
                Text(tvText("modal.country"), Modifier.weight(1f), fontSize = tvSp(22), fontWeight = FontWeight.Bold)
                val closeShape = RoundedCornerShape(tvDp(6))
                Button(close, Modifier.size(tvDp(42)).tvFocus("country:close"), shape = ButtonDefaults.shape(closeShape), scale = ButtonDefaults.scale(focusedScale = 1f), colors = ButtonDefaults.colors(containerColor = Color.Transparent, contentColor = Color(0xFFC2C3CE), focusedContainerColor = Color(0xFF393A47)), border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(2), Color.White), shape = closeShape)), contentPadding = PaddingValues(0.dp)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("×", fontSize = tvSp(30)) }
                }
            }
            LazyColumn(Modifier.weight(1f), state = list) {
                items(phoneCountries, key = { it.code }) { country ->
                    val isSelected = country == selected
                    val itemShape = RoundedCornerShape(tvDp(5))
                    Button({ choose(country) }, Modifier.fillMaxWidth().heightIn(min = tvDp(48)).tvFocus("country:${country.code}").semantics { this.selected = isSelected }.height(IntrinsicSize.Min), shape = ButtonDefaults.shape(itemShape), scale = ButtonDefaults.scale(focusedScale = 1f), colors = ButtonDefaults.colors(containerColor = if (isSelected) Color(0xFFE64254).copy(alpha = .16f) else Color.Transparent, contentColor = Color(0xFFECECF1), focusedContainerColor = Color(0xFF343541)), border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(2), Color.White), shape = itemShape)), contentPadding = PaddingValues(horizontal = tvDp(12), vertical = tvDp(8))) {
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(tvText(country.labelKey), fontSize = tvSp(16))
                            Text(country.code, color = if (isSelected) Color(0xFFFFC3CB) else Color(0xFFAEB0BD), fontSize = tvSp(16))
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(tvDp(1)).background(Color.White.copy(alpha = .08f)))
                }
            }
        }
    }
}

@Composable
private fun NumericInputDialog(state: AccountUiState, input: PhoneInputState, viewModel: AccountViewModel, done: () -> Unit, close: () -> Unit) {
    val isPhone = state.editor == PhoneInputPurpose.PHONE_NUMBER
    val value = if (isPhone) state.phone else state.code
    var invalid by remember(value) { mutableStateOf(false) }
    AccountModal(tvText(if (isPhone) "ui.keypadPhone" else "ui.keypadCode"), close, width = 780, showClose = false) {
        Row(Modifier.onPreviewKeyEvent { event ->
            val native = event.nativeKeyEvent
            if (native.action == AndroidKeyEvent.ACTION_UP && native.keyCode in AndroidKeyEvent.KEYCODE_0..AndroidKeyEvent.KEYCODE_9) {
                viewModel.editValue(value + (native.keyCode - AndroidKeyEvent.KEYCODE_0)); true
            } else if (native.action == AndroidKeyEvent.ACTION_UP && native.keyCode == AndroidKeyEvent.KEYCODE_DEL) { viewModel.editValue(value.dropLast(1)); true } else false
        }, horizontalArrangement = Arrangement.spacedBy(tvDp(30))) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(tvDp(10))) {
                Text(value.ifEmpty { "—" }, Modifier.fillMaxWidth().background(Color(0xFF101016), RoundedCornerShape(tvDp(8))).padding(tvDp(12)), fontSize = tvSp(if (value.isEmpty()) 22 else 30), color = if (value.isEmpty()) Color(0xFF9293A3) else Color.White, textAlign = TextAlign.Center, letterSpacing = tvSp(2))
                listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("delete", "0", "done")).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(tvDp(10))) { row.forEach { digit -> NumericKey(digit, {
                        when (digit) {
                            "delete" -> viewModel.editValue(value.dropLast(1))
                            "done" -> if (if (isPhone) validAccountPhone(value, state.country) else value.length in 4..8) done() else invalid = true
                            else -> viewModel.editValue(value + digit)
                        }
                    }, Modifier.weight(1f)) } }
                }
                if (invalid) Text(if (isPhone) tvText("content.phoneInvalid", "country" to tvText(state.country.labelKey)) else tvText("content.codeInvalid"), color = HongguoColors.Accent, fontSize = tvSp(14))
            }
            Column(Modifier.width(tvDp(270)), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tvText("ui.phoneInputByMobile"), Modifier.padding(bottom = tvDp(14)), fontSize = tvSp(20))
                input.editor?.takeIf { it.id == state.editorSessionId }?.let { editor ->
                    AsyncImage(editor.qr, tvText("ui.phoneQrAlt"), Modifier.size(tvDp(240)).background(Color.White, RoundedCornerShape(tvDp(8))))
                    if (editor.phase == PhoneInputPhase.EXPIRED || editor.phase == PhoneInputPhase.FAILED) TvButton(tvText("common.retry"), { state.editor?.let(viewModel::edit) })
                }
                input.failure?.let { Text(it.message, color = HongguoColors.Accent, fontSize = tvSp(14)) }
            }
        }
    }
}

@Composable
private fun AccountModal(title: String, close: () -> Unit, width: Int = 650, showClose: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(tvDp(width)).heightIn(max = tvDp(650)).background(Color(0xFF1C1D27), RoundedCornerShape(tvDp(16))).border(tvDp(1), Color(0xFF474653), RoundedCornerShape(tvDp(16))).verticalScroll(rememberScrollState()).padding(tvDp(24)), verticalArrangement = Arrangement.spacedBy(tvDp(16))) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Text(title, fontSize = tvSp(24)); if (showClose) TvButton(tvText("common.close"), close) }
            content()
        }
    }
}
@Composable
private fun syncLabel(sync: SyncState): String = sync.failure?.message ?: when (sync.phase) {
    SyncPhase.IDLE -> tvText(if (sync.pendingCount > 0) "ui.syncPending" else if ((sync.lastSyncedAtMs ?: 0) > 0) "ui.synced" else "ui.notSynced")
    SyncPhase.PULLING, SyncPhase.UPLOADING -> tvText("ui.syncing")
    SyncPhase.COMPLETE -> tvText("ui.synced")
    SyncPhase.FAILED -> tvText("ui.syncIncomplete")
}
@Composable
private fun accountLabel(zh: String, tw: String, ja: String) = when (LocalTvStrings.current.locale) { "zh-TW" -> tw; "ja-JP" -> ja; else -> zh }

@Composable
private fun AccountCard(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(tvDp(16))
    Column(modifier.background(Color(0xFF181820), shape).border(tvDp(1), Color(0xFF30303A), shape).padding(tvDp(32)), verticalArrangement = Arrangement.spacedBy(tvDp(16)), content = content)
}
@Composable
private fun AccountInput(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean, focusKey: String, empty: Boolean = false, country: Boolean = false) {
    val shape = RoundedCornerShape(tvDp(10))
    Button(onClick, modifier.heightIn(min = tvDp(52)).tvFocus(focusKey).width(IntrinsicSize.Max).height(IntrinsicSize.Min), enabled = enabled, shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = Color(0xFF101016), contentColor = if (empty) Color(0xFFA9A9B5) else Color.White, focusedContainerColor = Color(0xFF242432), focusedContentColor = Color.White),
        border = ButtonDefaults.border(border = Border(BorderStroke(tvDp(2), Color(0xFF41414C)), shape = shape), focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)), contentPadding = PaddingValues(horizontal = tvDp(16), vertical = tvDp(14))) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            Text(text, Modifier.fillMaxWidth(), fontSize = tvSp(if (country) 16 else 21), textAlign = TextAlign.Start, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun AccountLoginMethod(text: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean, focusKey: String, modifier: Modifier = Modifier) {
    val layout = LocalTvLayout.current
    val shape = RoundedCornerShape(layout.dp(9.6f))
    Button(onClick, modifier.heightIn(min = tvDp(55)).tvFocus(focusKey).semantics { this.selected = selected }.width(IntrinsicSize.Max).height(IntrinsicSize.Min), enabled = enabled,
        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (selected) Color(0xFFB92F45) else Color(0xFF333340), focusedContainerColor = Color(0xFF484856)),
        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(2), Color.White), shape = shape)),
        contentPadding = PaddingValues(horizontal = layout.dp(22.8f), vertical = layout.dp(16.4f))) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text, fontSize = layout.sp(18.4f), lineHeight = layout.sp(22.08f), maxLines = 1)
        }
    }
}

/** Original account symbol from the app's own SVG sprite, rendered natively. */
@Composable
private fun AccountProfileIcon() {
    Canvas(Modifier.size(tvDp(56))) {
        val unit = size.minDimension / 24f
        drawCircle(Color.White, 3.5f * unit, Offset(12f * unit, 8f * unit), style = Stroke(1.7f * unit))
        drawArc(Color.White, 180f, 180f, false, Offset(5f * unit, 13f * unit), Size(14f * unit, 14f * unit), style = Stroke(1.7f * unit))
    }
}

@Composable
internal fun NumericKey(digit: String, onClick: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(tvDp(9))
    Button(onClick, modifier.heightIn(min = tvDp(if (LocalConfiguration.current.screenHeightDp <= 600) 48 else 58)).tvFocus("keypad:$digit").width(IntrinsicSize.Max).height(IntrinsicSize.Min), shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
        colors = ButtonDefaults.colors(containerColor = if (digit == "done") Color(0xFFC73555) else Color(0xFF333440), contentColor = Color.White, focusedContainerColor = Color(0xFF585B73), focusedContentColor = Color.White), border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)), contentPadding = PaddingValues(tvDp(8))) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(when (digit) { "delete" -> tvText("ui.keypadDelete"); "done" -> tvText("ui.keypadDone"); else -> digit }, fontSize = tvSp(if (digit == "delete" || digit == "done") 21 else 26), maxLines = 1)
        }
    }
}
