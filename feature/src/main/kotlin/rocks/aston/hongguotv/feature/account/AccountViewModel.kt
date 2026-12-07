package rocks.aston.hongguotv.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rocks.aston.hongguotv.core.model.*

data class PhoneCountry(val code: String, val labelKey: String, val minimum: Int, val maximum: Int)
val phoneCountries = listOf(
    PhoneCountry("+86", "country.mainlandChina", 11, 11), PhoneCountry("+852", "country.hongKong", 8, 8),
    PhoneCountry("+853", "country.macao", 8, 8), PhoneCountry("+886", "country.taiwan", 9, 10),
    PhoneCountry("+60", "country.malaysia", 9, 10), PhoneCountry("+65", "country.singapore", 8, 8),
    PhoneCountry("+62", "country.indonesia", 10, 13), PhoneCountry("+95", "country.myanmar", 9, 10),
    PhoneCountry("+63", "country.philippines", 7, 10), PhoneCountry("+84", "country.vietnam", 9, 10),
    PhoneCountry("+855", "country.cambodia", 8, 9), PhoneCountry("+81", "country.japan", 9, 11),
    PhoneCountry("+82", "country.korea", 8, 11), PhoneCountry("+971", "country.uae", 9, 9),
)
fun validAccountPhone(value: String, country: PhoneCountry): Boolean =
    value.length in country.minimum..country.maximum && value.all { it in '0'..'9' } &&
        (country.code != "+86" || Regex("1[3-9][0-9]{9}").matches(value))

data class AccountUiState(
    val phone: String = "",
    val code: String = "",
    val country: PhoneCountry = phoneCountries.first(),
    val method: LoginMethod = LoginMethod.PHONE_CODE,
    val busy: Boolean = false,
    val failure: AppFailure? = null,
    val editor: PhoneInputPurpose? = null,
    val editorSessionId: String? = null,
    val choosingCountry: Boolean = false,
    val confirmLogout: Boolean = false,
    val enlargedQr: String? = null,
    val imported: GuestHistoryImport? = null,
)

class AccountViewModel(
    private val accounts: AccountRepository,
    private val library: LibraryRepository,
    private val phoneInput: PhoneInputRepository,
    private val settings: SettingsRepository,
    private val navigator: Navigator,
) : ViewModel() {
    val account = accounts.state
    val libraryState = library.state
    val input = phoneInput.state
    private val mutable = MutableStateFlow(AccountUiState(country = phoneCountries.firstOrNull { it.code == settings.preferences.value.countryCode } ?: phoneCountries.first()))
    val state = mutable.asStateFlow()
    private var action: Job? = null
    private var actionGeneration = 0L
    private var inputJob: Job? = null
    private var inputGeneration = 0L
    private var inputOwner: RequestContext? = null
    private var active = false
    private var entered = false
    private var observedOwner = account.value.context
    private var loginCleanup: Job? = null
    init {
        viewModelScope.launch {
            accounts.state.collect { next ->
                if (next.context != observedOwner) {
                    observedOwner = next.context
                    closeEditor()
                    cancelAction()
                    mutable.update { it.copy(phone = "", code = "", failure = null, choosingCountry = false, confirmLogout = false, enlargedQr = null, imported = null) }
                }
            }
        }
        viewModelScope.launch {
            phoneInput.submissions.collect { submission ->
                val current = state.value
                val generation = inputGeneration
                val owner = inputOwner
                if (!active || owner != account.value.context || submission.sessionId != current.editorSessionId || submission.purpose != current.editor) return@collect
                when (submission.purpose) {
                    PhoneInputPurpose.PHONE_NUMBER -> {
                        val selected = phoneCountries.firstOrNull { it.code == submission.countryCode } ?: current.country
                        if (!validAccountPhone(submission.value, selected)) return@collect
                        mutable.update { it.copy(phone = submission.value, country = selected) }
                        settings.update(PreferenceChange.CountryCode(selected.code))
                    }
                    PhoneInputPurpose.VERIFICATION_CODE, PhoneInputPurpose.APP_CODE -> {
                        if (!validCode(submission.value)) return@collect
                        mutable.update { it.copy(code = submission.value) }
                    }
                    else -> return@collect
                }
                if (active && generation == inputGeneration && owner == account.value.context) {
                    phoneInput.acknowledge(submission.id, submission.sessionId)
                    if (active && generation == inputGeneration && owner == account.value.context) closeEditor()
                }
            }
        }
    }
    fun chooseMethod(method: LoginMethod) {
        if (!active) return
        closeEditor()
        cancelAction()
        mutable.update { it.copy(method = method, failure = null) }
        if (method == LoginMethod.QR_CODE) runAction { accounts.startQrLogin() }
        else if (method != LoginMethod.APP_CODE) runAction { accounts.cancelLogin() }
    }
    fun refreshQr() = runAction { accounts.startQrLogin() }
    fun cancelLogin() {
        closeEditor()
        cancelAction()
        mutable.update { it.copy(method = LoginMethod.PHONE_CODE, failure = null, enlargedQr = null) }
        cleanupLogin()
    }
    fun foreground(value: Boolean) {
        if (active == value) return
        active = value
        if (value) enter() else {
            closeEditor()
            cancelAction()
            mutable.update { it.copy(choosingCountry = false, enlargedQr = null) }
            cleanupLogin()
        }
    }
    fun enter() {
        if (!active) return
        val qr = account.value.qrLogin
        if (!account.value.loggedIn && account.value.qrLoginAvailable && (!entered || state.value.method == LoginMethod.QR_CODE) &&
            (qr == null || qr.phase in setOf(QrLoginPhase.CANCELED, QrLoginPhase.EXPIRED, QrLoginPhase.FAILED))) chooseMethod(LoginMethod.QR_CODE)
        entered = true
    }
    fun leave() = foreground(false)
    fun chooseCountry(show: Boolean) { mutable.update { it.copy(choosingCountry = show) } }
    fun country(country: PhoneCountry) = runAction {
        val owner = account.value.context
        settings.update(PreferenceChange.CountryCode(country.code))
        currentCoroutineContext().ensureActive()
        if (owner == account.value.context) mutable.update { it.copy(country = country, phone = if (it.country != country) "" else it.phone, code = "", choosingCountry = false) }
    }
    fun edit(purpose: PhoneInputPurpose) {
        if (!active) return
        closeEditor()
        val token = inputGeneration
        val owner = account.value.context
        inputOwner = owner
        mutable.update { it.copy(editor = purpose, failure = null) }
        inputJob = viewModelScope.launch {
            try {
                val initial = if (purpose == PhoneInputPurpose.PHONE_NUMBER) state.value.phone else state.value.code
                val session = phoneInput.startEditor(purpose, initial, state.value.country.code)
                if (active && token == inputGeneration && owner == account.value.context && state.value.editor == purpose) mutable.update { it.copy(editorSessionId = session.id) }
                else withContext(NonCancellable) { phoneInput.cancelEditor(session.id) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (active && token == inputGeneration && owner == account.value.context) mutable.update { it.copy(failure = error.failure()) } }
        }
    }
    fun editValue(value: String) {
        if (!active || state.value.editor == null || inputOwner != account.value.context) return
        val digits = value.filter { it in '0'..'9' }
        mutable.update { if (it.editor == PhoneInputPurpose.PHONE_NUMBER) it.copy(phone = digits.take(it.country.maximum)) else it.copy(code = digits.take(8)) }
    }
    fun closeEditor() {
        inputGeneration++
        inputOwner = null
        inputJob?.cancel()
        val id = state.value.editorSessionId
        mutable.update { it.copy(editor = null, editorSessionId = null) }
        if (id != null) viewModelScope.launch { phoneInput.cancelEditor(id) }
    }
    fun sendCode() {
        val current = state.value
        if (!validAccountPhone(current.phone, current.country)) { mutable.update { it.copy(failure = AppFailure(FailureKind.INVALID_INPUT, "请输入正确的手机号")) }; return }
        runAction { accounts.requestPhoneCode(current.phone, current.country.code) }
    }
    fun login() {
        val current = state.value
        if (!validCode(current.code) || !validAccountPhone(current.phone, current.country)) { mutable.update { it.copy(failure = AppFailure(FailureKind.INVALID_INPUT, "请检查手机号和验证码")) }; return }
        runAction {
            if (current.method == LoginMethod.APP_CODE) accounts.loginWithAppCode(current.phone, current.country.code, current.code)
            else accounts.loginWithPhoneCode(current.phone, current.country.code, current.code)
        }
    }
    fun changePhone() = runAction { accounts.cancelLogin(); currentCoroutineContext().ensureActive(); mutable.update { it.copy(code = "", failure = null) } }
    fun verifySms() = runAction { accounts.confirmOutgoingSms() }
    fun enlargeQr(qr: String?) { mutable.update { it.copy(enlargedQr = qr) } }
    fun requestLogout() { mutable.update { it.copy(confirmLogout = true) } }
    fun dismissLogout() { mutable.update { it.copy(confirmLogout = false) } }
    fun logout() { val captured = account.value.context; mutable.update { it.copy(confirmLogout = false) }; runAction { accounts.logout(captured) } }
    fun sync() { val captured = account.value.context; runAction { library.synchronize(captured) } }
    fun importHistory() { val captured = account.value.context; runAction { val result = accounts.importGuestHistory(captured); currentCoroutineContext().ensureActive(); if (captured == account.value.context) mutable.update { it.copy(imported = result) } } }
    fun openSettings() = navigator.open(Destination.Settings)
    private fun runAction(block: suspend () -> Unit) {
        if (!active || state.value.busy) return
        val owner = account.value.context
        val token = ++actionGeneration
        val cleanup = loginCleanup
        mutable.update { it.copy(busy = true, failure = null) }
        action = viewModelScope.launch {
            try { cleanup?.join(); currentCoroutineContext().ensureActive(); if (active && owner == account.value.context && token == actionGeneration) block() }
            catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (active && owner == account.value.context && token == actionGeneration) mutable.update { it.copy(failure = error.failure()) } }
            finally { if (active && owner == account.value.context && token == actionGeneration) mutable.update { it.copy(busy = false) } }
        }
    }
    private fun cancelAction() {
        actionGeneration++
        action?.cancel()
        action = null
        mutable.update { it.copy(busy = false) }
    }
    private fun cleanupLogin() {
        if (account.value.loggedIn) return
        val owner = account.value.context
        val previous = loginCleanup
        loginCleanup = viewModelScope.launch {
            previous?.join()
            if (owner == account.value.context) {
                try { accounts.cancelLogin() }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { /* Background cleanup cannot replace the preserved form with an error. */ }
            }
        }
    }
}
private fun validCode(value: String) = value.length in 4..8 && value.all { it in '0'..'9' }
private fun Exception.failure() = (this as? AppException)?.failure ?: AppFailure(FailureKind.NETWORK, "操作未完成，请重试", retryable = true)
