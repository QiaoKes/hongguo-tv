package rocks.aston.hongguotv.feature.account

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalCoroutinesApi::class)
class AccountViewModelTest {
    @Test fun appCodeUsesEditedPhoneAndCountryInsteadOfFailedSmsAttempt() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = FormAccounts()
            val vm = AccountViewModel(accounts, FormLibrary(), FormPhoneInput(), FormSettings(), FormNavigator())
            store.put("account", vm)
            vm.foreground(true)
            runCurrent()
            vm.edit(PhoneInputPurpose.PHONE_NUMBER); vm.editValue("13800138000"); vm.closeEditor()
            vm.sendCode()
            runCurrent()
            assertEquals(listOf("13800138000" to "+86"), accounts.sent)
            vm.chooseMethod(LoginMethod.APP_CODE)
            vm.country(phoneCountries.single { it.code == "+852" })
            runCurrent()
            vm.edit(PhoneInputPurpose.PHONE_NUMBER); vm.editValue("81234567"); vm.closeEditor()
            vm.edit(PhoneInputPurpose.APP_CODE); vm.editValue("123456"); vm.closeEditor()
            vm.login()
            runCurrent()
            assertEquals(listOf(FormLogin("81234567", "+852", "123456")), accounts.appLogins)
            assertEquals(1, accounts.sent.size)
            assertEquals(0, accounts.cancellations)
            assertTrue(accounts.phoneLogins.isEmpty())
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun appCodeCanSubmitExplicitFormWithoutSendingSmsAndRejectsInvalidInput() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = FormAccounts()
            val vm = AccountViewModel(accounts, FormLibrary(), FormPhoneInput(), FormSettings(), FormNavigator())
            store.put("account", vm)
            vm.foreground(true)
            runCurrent()
            vm.chooseMethod(LoginMethod.APP_CODE)
            vm.country(phoneCountries.single { it.code == "+81" })
            runCurrent()
            vm.edit(PhoneInputPurpose.PHONE_NUMBER); vm.editValue("09012345678"); vm.closeEditor()
            vm.edit(PhoneInputPurpose.APP_CODE); vm.editValue("654321"); vm.closeEditor()
            vm.login()
            runCurrent()
            assertEquals(listOf(FormLogin("09012345678", "+81", "654321")), accounts.appLogins)
            assertTrue(accounts.sent.isEmpty())
            vm.edit(PhoneInputPurpose.PHONE_NUMBER); vm.editValue(""); vm.closeEditor()
            vm.login()
            runCurrent()
            assertEquals(1, accounts.appLogins.size)
            assertEquals(FailureKind.INVALID_INPUT, vm.state.value.failure?.kind)
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun backgroundRevokesLanEditorAndKeepsTheFormWithoutAcceptingLateInput() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = FormAccounts()
            val input = FormPhoneInput()
            val vm = AccountViewModel(accounts, FormLibrary(), input, FormSettings(), FormNavigator())
            store.put("account", vm); vm.foreground(true); runCurrent()
            vm.edit(PhoneInputPurpose.PHONE_NUMBER); vm.editValue("13800138000"); vm.closeEditor()
            vm.edit(PhoneInputPurpose.APP_CODE); vm.editValue("123456"); runCurrent()
            val session = vm.state.value.editorSessionId!!
            vm.foreground(false)
            runCurrent()
            input.submissions.emit(PhoneInputSubmission("late-code", session, PhoneInputPurpose.APP_CODE, "999999"))
            vm.editValue("888888")
            runCurrent()
            assertNull(vm.state.value.editor)
            assertNull(vm.state.value.editorSessionId)
            assertEquals("13800138000", vm.state.value.phone)
            assertEquals("123456", vm.state.value.code)
            assertEquals(listOf(session), input.canceled)
            assertTrue(input.acknowledged.isEmpty())
            assertEquals(1, accounts.cancellations)
            vm.foreground(true); runCurrent()
            assertNull(vm.state.value.editor)
            assertEquals("123456", vm.state.value.code)
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun oldOwnerInputCannotEditTheReplacementOwnerForm() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = FormAccounts()
            val input = FormPhoneInput()
            val vm = AccountViewModel(accounts, FormLibrary(), input, FormSettings(), FormNavigator())
            store.put("account", vm); vm.foreground(true); runCurrent()
            vm.edit(PhoneInputPurpose.PHONE_NUMBER); vm.editValue("13800138000"); runCurrent()
            val session = vm.state.value.editorSessionId!!
            accounts.state.value = AccountState(RequestContext("next-owner", 2), AccountProfile("next-owner", "next"))
            input.submissions.emit(PhoneInputSubmission("old-owner", session, PhoneInputPurpose.PHONE_NUMBER, "13900139000", "+86"))
            runCurrent()
            assertEquals("", vm.state.value.phone)
            assertEquals("", vm.state.value.code)
            assertNull(vm.state.value.editor)
            assertEquals(listOf(session), input.canceled)
            assertTrue(input.acknowledged.isEmpty())
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun lateEditorQrCannotReplaceNewForegroundEditorOfTheSamePurpose() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val input = FormPhoneInput()
            lateinit var late: Continuation<PhoneInputSession>
            input.start = { number, purpose ->
                if (number == 1) suspendCoroutine { late = it }
                else PhoneInputSession("new-editor", purpose, PhoneInputPhase.WAITING, "new-qr", null)
            }
            val vm = AccountViewModel(FormAccounts(), FormLibrary(), input, FormSettings(), FormNavigator())
            store.put("account", vm); vm.foreground(true); runCurrent()
            vm.edit(PhoneInputPurpose.PHONE_NUMBER); runCurrent()
            vm.foreground(false); runCurrent()
            vm.foreground(true); vm.edit(PhoneInputPurpose.PHONE_NUMBER); runCurrent()
            assertEquals("new-editor", vm.state.value.editorSessionId)
            late.resume(PhoneInputSession("old-editor", PhoneInputPurpose.PHONE_NUMBER, PhoneInputPhase.WAITING, "old-qr", null))
            runCurrent()
            assertEquals("new-editor", vm.state.value.editorSessionId)
            assertTrue("old-editor" in input.canceled)
            assertFalse("new-editor" in input.canceled)
        } finally { store.clear(); Dispatchers.resetMain() }
    }
    @Test fun pauseCancelsLoginAndLateQrFailureCannotReplaceResumedLogin() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = FormAccounts()
            accounts.state.value = accounts.state.value.copy(qrLoginAvailable = true)
            lateinit var late: Continuation<Unit>
            accounts.qr = { if (accounts.qrRequests == 1) suspendCoroutine { late = it } }
            val vm = AccountViewModel(accounts, FormLibrary(), FormPhoneInput(), FormSettings(), FormNavigator())
            store.put("account", vm); vm.foreground(true); runCurrent()
            assertTrue(vm.state.value.busy)
            vm.foreground(false); runCurrent()
            assertEquals(1, accounts.cancellations)
            assertFalse(vm.state.value.busy)
            vm.foreground(true); runCurrent()
            assertEquals(2, accounts.qrRequests)
            late.resumeWithException(AppException(AppFailure(FailureKind.NETWORK, "old QR failed")))
            runCurrent()
            assertNull(vm.state.value.failure)
            assertFalse(vm.state.value.busy)
            vm.cancelLogin(); runCurrent()
            assertEquals(LoginMethod.PHONE_CODE, vm.state.value.method)
            assertEquals(2, accounts.cancellations)
        } finally { store.clear(); Dispatchers.resetMain() }
    }
}

private data class FormLogin(val phone: String, val country: String, val code: String)
private class FormAccounts : AccountRepository {
    override val state = MutableStateFlow(AccountState(RequestContext("", 1), appCodeAvailable = true))
    val sent = mutableListOf<Pair<String, String>>()
    val appLogins = mutableListOf<FormLogin>()
    val phoneLogins = mutableListOf<FormLogin>()
    var cancellations = 0
    var qrRequests = 0
    var qr: suspend () -> Unit = {}
    override suspend fun requestPhoneCode(phone: String, countryCode: String) { sent += phone to countryCode; throw AppException(AppFailure(FailureKind.NETWORK, "registration failed")) }
    override suspend fun loginWithAppCode(phone: String, countryCode: String, code: String) { appLogins += FormLogin(phone, countryCode, code) }
    override suspend fun loginWithPhoneCode(phone: String, countryCode: String, code: String) { phoneLogins += FormLogin(phone, countryCode, code) }
    override suspend fun cancelLogin() { cancellations++ }
    override suspend fun initialize() = Unit
    override suspend fun refresh(context: RequestContext) = Unit
    override suspend fun confirmOutgoingSms() = error("unused")
    override suspend fun startQrLogin() { qrRequests++; qr() }
    override suspend fun logout(context: RequestContext) = error("unused")
    override suspend fun importGuestHistory(context: RequestContext): GuestHistoryImport = error("unused")
}
private class FormSettings : SettingsRepository {
    override val preferences = MutableStateFlow(AppPreferences())
    override val searchHistory = MutableStateFlow<List<String>>(emptyList())
    override suspend fun initialize() = MigrationReport(true, emptySet())
    override suspend fun update(change: PreferenceChange) { if (change is PreferenceChange.CountryCode) preferences.value = preferences.value.copy(countryCode = change.value) }
    override suspend fun recordSearch(query: String) = Unit
    override suspend fun removeSearch(query: String) = Unit
    override suspend fun clearSearchHistory() = Unit
    override suspend fun markAnnouncementRead(id: String) = Unit
    override suspend fun isAnnouncementRead(id: String) = false
}
private class FormPhoneInput : PhoneInputRepository {
    override val state = MutableStateFlow(PhoneInputState())
    override val submissions = MutableSharedFlow<PhoneInputSubmission>(extraBufferCapacity = 16)
    val canceled = mutableListOf<String>()
    val acknowledged = mutableListOf<String>()
    var editorRequests = 0
    var start: (suspend (Int, PhoneInputPurpose) -> PhoneInputSession)? = null
    override suspend fun initialize() = Unit
    override suspend fun acquireSearchLease(): PhoneInputLease = error("unused")
    override suspend fun renewSearchLease(leaseId: String): PhoneInputLease = error("unused")
    override suspend fun releaseSearchLease(leaseId: String) = Unit
    override suspend fun startEditor(purpose: PhoneInputPurpose, initialValue: String, countryCode: String): PhoneInputSession {
        val number = ++editorRequests
        return start?.invoke(number, purpose) ?: PhoneInputSession("input-$number", purpose, PhoneInputPhase.WAITING, "", null)
    }
    override suspend fun cancelEditor(sessionId: String) { canceled += sessionId }
    override suspend fun acknowledge(submissionId: String, sessionId: String) { acknowledged += submissionId }
    override suspend fun close() = Unit
}
private class FormLibrary : LibraryRepository {
    override val state = MutableStateFlow(LibraryState(RequestContext("", 1)))
    override fun observeStatistics(context: RequestContext) = emptyFlow<WatchStatistics>()
    override suspend fun load(context: RequestContext) = Unit
    override suspend fun page(context: RequestContext, query: LibraryQuery, cursor: PageCursor?): Page<LibraryEntry> = error("unused")
    override suspend fun progress(context: RequestContext, seriesId: String): LibraryEntry? = null
    override suspend fun saveProgress(context: RequestContext, progress: PlaybackProgress): MutationReceipt = error("unused")
    override suspend fun setFavorite(context: RequestContext, drama: Drama, favorite: Boolean): MutationReceipt = error("unused")
    override suspend fun setVideoLike(context: RequestContext, drama: Drama, videoId: String, episode: Int, liked: Boolean): MutationReceipt = error("unused")
    override suspend fun remove(context: RequestContext, kind: LibraryKind, seriesIds: Set<String>): MutationReceipt = error("unused")
    override suspend fun clear(context: RequestContext, kind: LibraryKind): MutationReceipt = error("unused")
    override suspend fun synchronize(context: RequestContext) = Unit
    override suspend fun setFollow(context: RequestContext, drama: Drama, followed: Boolean): FollowState = error("unused")
    override suspend fun setReservation(context: RequestContext, drama: Drama, reserved: Boolean): ReservationState = error("unused")
    override suspend fun notifications(context: RequestContext, forceRefresh: Boolean): NotificationInbox = error("unused")
    override suspend fun markNotificationsRead(context: RequestContext, ids: Set<String>) = Unit
    override suspend fun markNotificationPopupsSeen(context: RequestContext, ids: Set<String>) = Unit
    override suspend fun recordWatch(context: RequestContext, batch: WatchBatch) = Unit
    override suspend fun resetStatistics(context: RequestContext): WatchStatistics = error("unused")
}
private class FormNavigator : Navigator {
    override fun open(destination: Destination, origin: NavigationOrigin?) = Unit
    override fun play(intent: PlayIntent) = Unit
    override fun back() = Unit
    override fun restoreFocus(key: FocusKey) = Unit
    override fun openInstallPermission() = Unit
    override fun chooseApkSaveDestination(suggestedName: String) = Unit
}
