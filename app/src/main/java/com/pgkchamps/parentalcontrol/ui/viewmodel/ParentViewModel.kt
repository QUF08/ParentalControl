package com.pgkchamps.parentalcontrol.ui.viewmodel

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pgkchamps.parentalcontrol.BuildConfig
import com.pgkchamps.parentalcontrol.R
import com.pgkchamps.parentalcontrol.data.firebase.FirebaseRepository
import com.pgkchamps.parentalcontrol.data.model.AppUsageStat
import com.pgkchamps.parentalcontrol.data.model.ChildLocation
import com.pgkchamps.parentalcontrol.data.model.FamilyMeta
import com.pgkchamps.parentalcontrol.data.model.FamilySettings
import com.pgkchamps.parentalcontrol.data.model.InstalledAppMeta
import com.pgkchamps.parentalcontrol.data.model.RequestStatus
import com.pgkchamps.parentalcontrol.data.model.RequestType
import com.pgkchamps.parentalcontrol.data.model.UnlockRequest
import com.pgkchamps.parentalcontrol.data.security.LocalStorage
import com.pgkchamps.parentalcontrol.monitor.GitHubReleaseInfo
import com.pgkchamps.parentalcontrol.monitor.UpdateManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ParentUiState(
    val familyId: String = "",
    val familyMeta: FamilyMeta? = null,
    val serverSettings: FamilySettings = FamilySettings(),
    val draftSettings: FamilySettings = FamilySettings(),
    val usageStats: List<AppUsageStat> = emptyList(),
    val installedApps: List<InstalledAppMeta> = emptyList(),
    val childLocation: ChildLocation? = null,
    val requests: List<UnlockRequest> = emptyList(),
    val pairingCode: String? = null,
    val latestRelease: GitHubReleaseInfo? = null,
    val isCheckingUpdate: Boolean = false,
    val isSaving: Boolean = false,
    val isPinChanging: Boolean = false,
    val showSavePinDialog: Boolean = false,
    val showChangePinDialog: Boolean = false,
    val showReleaseControlDialog: Boolean = false,
    val showUnsavedExitDialog: Boolean = false,
    val pinDialogError: String? = null,
    val statusMessage: String? = null
) {
    val hasUnsavedChanges: Boolean
        get() = draftSettings != serverSettings

    val totalUsedMinutesToday: Int
        get() = (usageStats.sumOf { it.totalMillis } / 60_000L).toInt()
}

class ParentViewModel(application: Application) : AndroidViewModel(application) {

    private val localStorage = LocalStorage(application)
    private val repository = FirebaseRepository(localStorage)
    private val updateManager = UpdateManager(application)

    private val _uiState = MutableStateFlow(
        ParentUiState(
            familyId = localStorage.getFamilyId() ?: "",
            serverSettings = localStorage.getCachedSettings(),
            draftSettings = localStorage.getCachedSettings()
        )
    )
    val uiState: StateFlow<ParentUiState> = _uiState.asStateFlow()

    private val notifiedRequestIds = mutableSetOf<String>()
    private var initialRequestsLoaded = false

    init {
        startObserving()
    }

    fun startObserving() {
        val familyId = localStorage.getFamilyId() ?: return
        _uiState.update { it.copy(familyId = familyId) }

        viewModelScope.launch {
            repository.ensureSignedIn()

            launch {
                repository.observeFamilyMeta(familyId)
                    .catch { }
                    .collect { meta -> _uiState.update { it.copy(familyMeta = meta) } }
            }

            launch {
                repository.observeSettings(familyId)
                    .catch { }
                    .collect { remote ->
                        _uiState.update { current ->
                            val nextDraft = if (!current.hasUnsavedChanges) remote else current.draftSettings
                            current.copy(serverSettings = remote, draftSettings = nextDraft)
                        }
                    }
            }

            launch {
                repository.observeSecurityConfig(familyId)
                    .catch { }
                    .collect { /* Хэш PIN синхронизируется автоматически */ }
            }

            launch {
                repository.observeDailyUsageStats(familyId)
                    .catch { }
                    .collect { stats -> _uiState.update { it.copy(usageStats = stats) } }
            }

            launch {
                repository.observeInstalledApps(familyId)
                    .catch { }
                    .collect { apps -> _uiState.update { it.copy(installedApps = apps) } }
            }

            launch {
                repository.observeLocation(familyId)
                    .catch { }
                    .collect { loc -> _uiState.update { it.copy(childLocation = loc) } }
            }

            launch {
                repository.observeRequests(familyId)
                    .catch { }
                    .collect { list ->
                        if (!initialRequestsLoaded) {
                            list.forEach { notifiedRequestIds.add(it.id) }
                            initialRequestsLoaded = true
                        } else {
                            list.filter {
                                it.statusEnum() == RequestStatus.PENDING && it.id !in notifiedRequestIds
                            }.forEach { req ->
                                notifiedRequestIds.add(req.id)
                                showRequestNotification(req)
                            }
                        }
                        _uiState.update { it.copy(requests = list) }
                    }
            }
        }
    }

    // --- Редактирование черновика настроек (без немедленной записи в БД) ---

    fun setDraftDailyLimit(minutes: Int) {
        _uiState.update {
            it.copy(draftSettings = it.draftSettings.copy(dailyLimitMinutes = minutes.coerceIn(15, 720)))
        }
    }
    fun setDraftDailyLimitEnabled(enabled: Boolean) {
        _uiState.update {
            it.copy(draftSettings = it.draftSettings.copy(dailyLimitEnabled = enabled))
        }
    }

    fun setDraftForceLocked(locked: Boolean) {
        _uiState.update {
            it.copy(draftSettings = it.draftSettings.copy(forceLocked = locked))
        }
    }

    fun toggleDraftBlockedApp(packageName: String) {
        _uiState.update { state ->
            val currentBlocked = state.draftSettings.blockedPackages.toMutableList()
            val currentAllowed = state.draftSettings.lockScreenAllowedPackages.toMutableList()
            if (packageName in currentBlocked) {
                currentBlocked.remove(packageName)
            } else {
                currentBlocked.add(packageName)
                currentAllowed.remove(packageName)
            }
            state.copy(
                draftSettings = state.draftSettings.copy(
                    blockedPackages = currentBlocked.distinct(),
                    lockScreenAllowedPackages = currentAllowed.distinct()
                )
            )
        }
    }

    fun toggleDraftLockScreenAllowed(packageName: String) {
        _uiState.update { state ->
            val currentAllowed = state.draftSettings.lockScreenAllowedPackages.toMutableList()
            val currentBlocked = state.draftSettings.blockedPackages.toMutableList()
            if (packageName in currentAllowed) {
                currentAllowed.remove(packageName)
            } else {
                currentAllowed.add(packageName)
                currentBlocked.remove(packageName)
            }
            state.copy(
                draftSettings = state.draftSettings.copy(
                    lockScreenAllowedPackages = currentAllowed.distinct(),
                    blockedPackages = currentBlocked.distinct()
                )
            )
        }
    }

    fun discardDraftChanges() {
        _uiState.update {
            it.copy(draftSettings = it.serverSettings, showUnsavedExitDialog = false)
        }
    }

    fun requestSaveChanges() {
        _uiState.update { it.copy(showSavePinDialog = true, pinDialogError = null) }
    }

    fun confirmSaveWithPin(pin: String) {
        val familyId = _uiState.value.familyId
        if (familyId.isBlank()) return

        if (!localStorage.verifyPinLocally(pin)) {
            _uiState.update { it.copy(pinDialogError = "Неверный PIN-код") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, pinDialogError = null) }
            val result = repository.updateSettings(familyId, _uiState.value.draftSettings)
            result.onSuccess {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        showSavePinDialog = false,
                        serverSettings = it.draftSettings,
                        statusMessage = "Настройки сохранены и применены"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        pinDialogError = err.localizedMessage ?: "Ошибка сохранения"
                    )
                }
            }
        }
    }

    fun resolveRequest(request: UnlockRequest, approved: Boolean) {
        val familyId = _uiState.value.familyId
        if (familyId.isBlank()) return
        viewModelScope.launch {
            val minutes = when (request.requestTypeEnum()) {
                RequestType.INSTALL_ACCESS,
                RequestType.EXTRA_TIME -> 15
                else -> 10
            }
            repository.resolveRequest(familyId, request, approved, grantMinutes = minutes)
                .onSuccess {
                    val label = if (approved) "Запрос разрешён" else "Запрос отклонён"
                    _uiState.update { it.copy(statusMessage = label) }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(statusMessage = "Ошибка: ${err.localizedMessage}") }
                }
        }
    }

    fun changePin(oldPin: String, newPin: String) {
        val familyId = _uiState.value.familyId
        if (familyId.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isPinChanging = true, pinDialogError = null) }
            repository.changePin(familyId, oldPin, newPin)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isPinChanging = false,
                            showChangePinDialog = false,
                            statusMessage = "PIN-код обновлён на обоих устройствах"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isPinChanging = false,
                            pinDialogError = err.localizedMessage ?: "Не удалось сменить PIN"
                        )
                    }
                }
        }
    }

    fun generateNewPairingCode() {
        val familyId = _uiState.value.familyId
        if (familyId.isBlank()) return
        viewModelScope.launch {
            repository.generateAndReservePairingCode(familyId)
                .onSuccess { code ->
                    _uiState.update {
                        it.copy(
                            pairingCode = code,
                            statusMessage = "Новый код действует 15 минут"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(statusMessage = "Ошибка: ${err.localizedMessage}") }
                }
        }
    }

    fun checkGitHubUpdates() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingUpdate = true) }
            updateManager.checkLatestRelease()
                .onSuccess { info ->
                    val msg = when {
                        info == null -> "APK-файл в последнем релизе не найден"
                        info.versionCode > BuildConfig.VERSION_CODE -> "Найдена новая версия: ${info.tagName}"
                        else -> "Установлена актуальная версия (${BuildConfig.VERSION_NAME})"
                    }
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            latestRelease = info,
                            statusMessage = msg
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            statusMessage = "Ошибка проверки GitHub: ${err.localizedMessage}"
                        )
                    }
                }
        }
    }

    fun sendUpdateToChild() {
        val familyId = _uiState.value.familyId
        val release = _uiState.value.latestRelease ?: return
        if (familyId.isBlank()) return

        viewModelScope.launch {
            repository.sendUpdateCommand(familyId, release.apkDownloadUrl, release.versionCode)
                .onSuccess {
                    _uiState.update {
                        it.copy(statusMessage = "Команда тихого обновления (${release.tagName}) отправлена ребёнку")
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(statusMessage = "Ошибка: ${err.localizedMessage}") }
                }
        }
    }

    fun updateThisParentPhone() {
        val release = _uiState.value.latestRelease ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(statusMessage = "Скачивание обновления (${release.tagName})...") }
            updateManager.downloadAndInstallSilently(release.apkDownloadUrl)
                .onFailure { err ->
                    _uiState.update { it.copy(statusMessage = "Ошибка обновления: ${err.localizedMessage}") }
                }
        }
    }

    fun confirmReleaseControl(pin: String, onCompleted: () -> Unit) {
        val familyId = _uiState.value.familyId
        if (familyId.isBlank()) return
        if (!localStorage.verifyPinLocally(pin)) {
            _uiState.update { it.copy(pinDialogError = "Неверный PIN-код") }
            return
        }

        viewModelScope.launch {
            repository.sendReleaseControlCommand(familyId)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            showReleaseControlDialog = false,
                            statusMessage = "Команда снятия контроля отправлена ребёнку"
                        )
                    }
                    onCompleted()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(pinDialogError = err.localizedMessage) }
                }
        }
    }

    fun resetLocalParentSession(onReset: () -> Unit) {
        localStorage.clearAll()
        onReset()
    }

    fun setDialogVisibility(
        savePin: Boolean? = null,
        changePin: Boolean? = null,
        releaseControl: Boolean? = null,
        unsavedExit: Boolean? = null
    ) {
        _uiState.update {
            it.copy(
                showSavePinDialog = savePin ?: it.showSavePinDialog,
                showChangePinDialog = changePin ?: it.showChangePinDialog,
                showReleaseControlDialog = releaseControl ?: it.showReleaseControlDialog,
                showUnsavedExitDialog = unsavedExit ?: it.showUnsavedExitDialog,
                pinDialogError = null
            )
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun showRequestNotification(req: UnlockRequest) {
        val ctx = getApplication<Application>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val channelId = "parent_requests_channel"
        val channel = NotificationChannel(
            channelId,
            "Запросы от ребёнка",
            NotificationManager.IMPORTANCE_HIGH
        )
        manager.createNotificationChannel(channel)

        val title = when (req.requestTypeEnum()) {
            RequestType.SETTINGS_ACCESS -> "Запрос доступа к Настройкам"
            RequestType.EXTRA_TIME -> "Запрос дополнительного времени"
            RequestType.INSTALL_ACCESS -> "Запрос на установку приложения"
            RequestType.APP_ACCESS -> "Запрос доступа к приложению"
        }
        val body = req.targetLabel.ifBlank { "Ребёнок просит разрешение" }

        val notification = NotificationCompat.Builder(ctx, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        manager.notify(req.id.hashCode(), notification)
    }
}