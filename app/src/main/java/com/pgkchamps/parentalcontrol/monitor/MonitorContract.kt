package com.pgkchamps.parentalcontrol.monitor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object MonitorContract {
    const val ACTION_SHOW_LOCK_SCREEN = "com.pgkchamps.parentalcontrol.ACTION_SHOW_LOCK_SCREEN"
    const val ACTION_SHOW_PIN_PROMPT = "com.pgkchamps.parentalcontrol.ACTION_SHOW_PIN_PROMPT"
    const val ACTION_SHOW_BLOCKED_APP = "com.pgkchamps.parentalcontrol.ACTION_SHOW_BLOCKED_APP"

    const val EXTRA_TARGET_PACKAGE = "extra_target_package"
    const val EXTRA_TARGET_LABEL = "extra_target_label"
    const val EXTRA_IS_SETTINGS_GUARD = "extra_is_settings_guard"
    const val EXTRA_IS_INSTALL_GUARD = "extra_is_install_guard"

    /**
     * Укажи сюда свой репозиторий в формате "никнейм/название-репозитория"
     * Например: "ivanov/ParentalControl"
     */
    const val GITHUB_REPO = "QUF08/ParentalControl"

    const val PLAY_STORE_PACKAGE = "com.android.vending"

    /** Системные Настройки и центры безопасности Realme, защищённые PIN-кодом */
    val SETTINGS_GUARD_PACKAGES = setOf(
        "com.android.settings",
        "com.oplus.securitypermission",
        "com.coloros.securitypermission",
        "com.oplus.safecenter",
        "com.coloros.safecenter"
    )

    /** Системные установщики APK и пакетов, требующие 15-минутной сессии разрешения */
    val INSTALLER_GUARD_PACKAGES = setOf(
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.oplus.appdetail",
        "com.coloros.appmanager"
    )

    /** Пакеты подэкранов Настроек, переход в которые НЕ сбрасывает одноразовый доступ */
    val SETTINGS_INTERNAL_PACKAGES = SETTINGS_GUARD_PACKAGES + setOf(
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.oplus.wirelesssettings",
        "com.coloros.wirelesssettings",
        "com.oplus.battery",
        "com.coloros.oppoguardelf",
        "com.oplus.notificationmanager",
        "com.coloros.notificationmanager",
        "com.android.providers.settings",
        "com.google.android.gms",
        "com.android.systemui"
    )

    /** Системные компоненты, которые нельзя блокировать (звонки, шторка статуса) */
    val SAFE_SYSTEM_PACKAGES = setOf(
        "com.android.systemui",
        "com.android.incallui",
        "com.android.server.telecom",
        "com.google.android.dialer",
        "com.android.dialer",
        "com.android.phone"
    )

    /** Пакеты, разрешённые на экране блокировки по умолчанию (Телефон, Камера, Галерея Realme/Android) */
    val DEFAULT_LOCK_WHITELIST = listOf(
        "com.google.android.dialer",
        "com.android.dialer",
        "com.android.contacts",
        "com.oplus.camera",
        "com.oppo.camera",
        "com.android.camera",
        "com.coloros.gallery3d",
        "com.oneplus.gallery",
        "com.google.android.apps.photos"
    )
}

data class ChildRuntimeState(
    val isServiceRunning: Boolean = false,
    val isDeviceOwner: Boolean = false,
    val isKioskLocked: Boolean = false,
    val lockReason: String = "",
    val dailyLimitEnabled: Boolean = true,
    val usedMinutesToday: Int = 0,
    val totalAllowedMinutesToday: Int = 120,
    val allowedLockPackages: List<String> = emptyList(),
    val lastSyncTimestamp: Long = 0L
)

object MonitorStateHolder {
    private val _state = MutableStateFlow(ChildRuntimeState())
    val state: StateFlow<ChildRuntimeState> = _state.asStateFlow()

    fun update(transform: (ChildRuntimeState) -> ChildRuntimeState) {
        _state.value = transform(_state.value)
    }
}