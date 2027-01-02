package com.pgkchamps.parentalcontrol.monitor

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import com.pgkchamps.parentalcontrol.data.model.DeviceRole
import com.pgkchamps.parentalcontrol.data.security.LocalStorage
import java.util.Locale

class ChildAccessibilityService : AccessibilityService() {

    private lateinit var localStorage: LocalStorage
    private lateinit var usageStatsHelper: UsageStatsHelper
    private lateinit var inputMethodManager: InputMethodManager

    private var lastHandledPackage: String = ""
    private var lastHandledTimeMs: Long = 0L
    private var lastPlayClickHandledMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        localStorage = LocalStorage(this)
        usageStatsHelper = UsageStatsHelper(this)
        inputMethodManager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || localStorage.getRole() != DeviceRole.CHILD) return

        val pkg = event.packageName?.toString() ?: return

        // Перехват нажатия кнопки "Установить" в Google Play (кнопка "Обновить" разрешена)
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED &&
            pkg == MonitorContract.PLAY_STORE_PACKAGE
        ) {
            handlePlayStoreClick(event)
            return
        }

        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        MonitorStateHolder.update {
            it.copy(
                currentForegroundPackage = pkg,
                isLockScreenVisible = (pkg == packageName)
            )
        }

        if (pkg == packageName) return

        val isKeyboard = isKeyboardPackage(pkg)

        // Сброс одноразового доступа к Настройкам, если пользователь вышел из Настроек наружу
        if (localStorage.hasOneTimeSettingsAccess()) {
            if (!isKeyboard &&
                pkg !in MonitorContract.SETTINGS_INTERNAL_PACKAGES &&
                !localStorage.isWithinOneTimeSettingsGracePeriod()
            ) {
                localStorage.setOneTimeSettingsAccess(false)
            }
        }

        if (pkg in MonitorContract.SAFE_SYSTEM_PACKAGES || isKeyboard) return

        val now = System.currentTimeMillis()
        if (pkg == lastHandledPackage && (now - lastHandledTimeMs) < 550L) return
        lastHandledPackage = pkg
        lastHandledTimeMs = now

        val runtimeState = MonitorStateHolder.state.value
        val settings = localStorage.getCachedSettings()

        // 1. Защита системных Настроек (одноразовый сеанс или 5 минут по PIN / запросу)
        if (pkg in MonitorContract.SETTINGS_GUARD_PACKAGES) {
            if (!localStorage.hasSettingsAccess()) {
                launchGuardActivity(
                    action = MonitorContract.ACTION_SHOW_PIN_PROMPT,
                    targetPackage = pkg,
                    isSettingsGuard = true,
                    isInstallGuard = false
                )
            }
            return
        }

        // 2. Защита установщиков APK (15-минутная сессия по PIN / запросу)
        if (pkg in MonitorContract.INSTALLER_GUARD_PACKAGES) {
            if (!localStorage.hasInstallSessionActive()) {
                launchGuardActivity(
                    action = MonitorContract.ACTION_SHOW_PIN_PROMPT,
                    targetPackage = pkg,
                    isSettingsGuard = false,
                    isInstallGuard = true
                )
            }
            return
        }

        // 3. Режим жёсткой блокировки (Kiosk / LockTask): разрешён только белый список
        if (runtimeState.isKioskLocked) {
            val allowed = (settings.lockScreenAllowedPackages +
                    MonitorContract.DEFAULT_LOCK_WHITELIST +
                    MonitorContract.SAFE_SYSTEM_PACKAGES).toSet()
            if (pkg !in allowed && !localStorage.hasTemporaryAccess(pkg)) {
                launchLockScreen()
            }
            return
        }

        // 4. Обычный режим: чёрный список приложений от Родителя
        if (pkg in settings.blockedPackages && !localStorage.hasTemporaryAccess(pkg)) {
            launchGuardActivity(
                action = MonitorContract.ACTION_SHOW_BLOCKED_APP,
                targetPackage = pkg,
                isSettingsGuard = false,
                isInstallGuard = false
            )
        }
    }

    override fun onInterrupt() = Unit

    private fun handlePlayStoreClick(event: AccessibilityEvent) {
        if (localStorage.hasInstallSessionActive()) return
        val now = System.currentTimeMillis()
        if ((now - lastPlayClickHandledMs) < 1_000L) return

        val texts = mutableListOf<String>()
        event.text?.forEach { charSeq ->
            charSeq?.toString()?.let { texts.add(it) }
        }
        event.contentDescription?.toString()?.let { texts.add(it) }
        event.source?.let { collectNodeTexts(it, texts, depth = 0) }

        val normalized = texts.map { it.trim().lowercase(Locale.getDefault()) }.filter { it.isNotBlank() }

        // Если это обновление ("Обновить" / "Update") — не блокируем
        val isUpdateAction = normalized.any { text ->
            text == "обновить" || text == "update" || text == "обновить все" || text == "update all"
        }
        if (isUpdateAction) return

        val isInstallAction = normalized.any { text ->
            text == "установить" || text == "install" || text == "скачать" ||
                    text.startsWith("установить ") || text.startsWith("install ")
        }

        if (isInstallAction) {
            lastPlayClickHandledMs = now
            launchGuardActivity(
                action = MonitorContract.ACTION_SHOW_PIN_PROMPT,
                targetPackage = MonitorContract.PLAY_STORE_PACKAGE,
                isSettingsGuard = false,
                isInstallGuard = true,
                customLabel = "Установка из Google Play"
            )
        }
    }

    private fun collectNodeTexts(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        node.text?.toString()?.let { out.add(it) }
        node.contentDescription?.toString()?.let { out.add(it) }
        if (depth >= 2) return
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodeTexts(child, out, depth + 1)
        }
    }

    private fun isKeyboardPackage(pkg: String): Boolean {
        return try {
            inputMethodManager.enabledInputMethodList.any { it.packageName == pkg }
        } catch (_: Exception) {
            false
        }
    }

    private fun launchLockScreen() {
        val intent = Intent(MonitorContract.ACTION_SHOW_LOCK_SCREEN).apply {
            setPackage(packageName)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
        if (intent.resolveActivity(packageManager) != null) {
            startActivity(intent)
        }
    }

    private fun launchGuardActivity(
        action: String,
        targetPackage: String,
        isSettingsGuard: Boolean,
        isInstallGuard: Boolean,
        customLabel: String? = null
    ) {
        val label = customLabel ?: usageStatsHelper.getAppLabel(targetPackage)
        val intent = Intent(action).apply {
            setPackage(packageName)
            putExtra(MonitorContract.EXTRA_TARGET_PACKAGE, targetPackage)
            putExtra(MonitorContract.EXTRA_TARGET_LABEL, label)
            putExtra(MonitorContract.EXTRA_IS_SETTINGS_GUARD, isSettingsGuard)
            putExtra(MonitorContract.EXTRA_IS_INSTALL_GUARD, isInstallGuard)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (intent.resolveActivity(packageManager) != null) {
            startActivity(intent)
        }
    }
}