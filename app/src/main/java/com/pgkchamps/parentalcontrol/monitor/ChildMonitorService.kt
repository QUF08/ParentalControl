package com.pgkchamps.parentalcontrol.monitor

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.pgkchamps.parentalcontrol.BuildConfig
import com.pgkchamps.parentalcontrol.R
import com.pgkchamps.parentalcontrol.admin.DevicePolicyHelper
import com.pgkchamps.parentalcontrol.data.firebase.FirebaseRepository
import com.pgkchamps.parentalcontrol.data.model.ChildLocation
import com.pgkchamps.parentalcontrol.data.model.DeviceRole
import com.pgkchamps.parentalcontrol.data.model.FamilySettings
import com.pgkchamps.parentalcontrol.data.model.ParentCommands
import com.pgkchamps.parentalcontrol.data.model.RequestStatus
import com.pgkchamps.parentalcontrol.data.model.RequestType
import com.pgkchamps.parentalcontrol.data.security.LocalStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class ChildMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var localStorage: LocalStorage
    private lateinit var repository: FirebaseRepository
    private lateinit var policyHelper: DevicePolicyHelper
    private lateinit var usageStatsHelper: UsageStatsHelper
    private lateinit var updateManager: UpdateManager
    private lateinit var powerManager: PowerManager
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private var locationCallback: LocationCallback? = null
    private var screenOffReceiver: BroadcastReceiver? = null
    private var packageAddedReceiver: BroadcastReceiver? = null

    private var lastAppliedUpdateRequestAt = 0L
    private var lastStatsUploadMs = 0L
    private var lastAppsUploadMs = 0L
    private var lastDnsCheckMs = 0L
    private var lastCommandsPollMs = 0L
    private var lastKnownSessionState: Boolean? = null
    private var lastLockTaskPackages: List<String>? = null
    private var lastStatusBarDisabled: Boolean? = null
    private var wasKioskLocked = false
    private val handledApprovedRequestIds = mutableSetOf<String>()

    override fun onCreate() {
        super.onCreate()
        localStorage = LocalStorage(this)
        repository = FirebaseRepository(localStorage)
        policyHelper = DevicePolicyHelper(this)
        usageStatsHelper = UsageStatsHelper(this)
        updateManager = UpdateManager(this)
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        createNotificationChannel()
        startForegroundSafely()

        if (localStorage.getRole() != DeviceRole.CHILD) {
            stopSelf()
            return
        }

        ensureKnownPackagesBaseline()
        val sessionActive = localStorage.hasInstallSessionActive()
        lastKnownSessionState = sessionActive
        policyHelper.applyBaseChildRestrictions(
            disableUsbDebugging = false,
            installSessionActive = sessionActive
        )

        MonitorStateHolder.update {
            it.copy(
                isServiceRunning = true,
                isDeviceOwner = policyHelper.isDeviceOwner()
            )
        }

        registerSecurityReceivers()
        startFirebaseObservers()
        startMonitoringLoop()
        startLocationUpdates()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        locationCallback?.let { fusedLocationClient.removeLocationUpdates(it) }
        screenOffReceiver?.let { runCatching { unregisterReceiver(it) } }
        packageAddedReceiver?.let { runCatching { unregisterReceiver(it) } }
        MonitorStateHolder.update { it.copy(isServiceRunning = false) }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun registerSecurityReceivers() {
        val screenReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    localStorage.setOneTimeSettingsAccess(false)
                }
            }
        }
        screenOffReceiver = screenReceiver
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_EXPORTED
        )

        val pkgReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_PACKAGE_ADDED) return
                val addedPkg = intent.data?.schemeSpecificPart ?: return
                val isReplacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)

                if (isReplacing) {
                    localStorage.addKnownPackage(addedPkg)
                    return
                }

                if (localStorage.hasInstallSessionActive()) {
                    localStorage.addKnownPackage(addedPkg)
                } else if (addedPkg != packageName) {
                    policyHelper.blockOrUninstallUnauthorizedPackage(addedPkg)
                }
            }
        }
        packageAddedReceiver = pkgReceiver
        val pkgFilter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(
            this,
            pkgReceiver,
            pkgFilter,
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    private fun ensureKnownPackagesBaseline() {
        if (!localStorage.hasKnownPackagesBaseline()) {
            val current = getInstalledPackageNames()
            if (current.isNotEmpty()) {
                localStorage.saveKnownPackages(current)
            }
        }
    }

    private fun getInstalledPackageNames(): Set<String> {
        return try {
            packageManager.getInstalledPackages(0).map { it.packageName }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    private fun startForegroundSafely() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (hasLocationPermission()) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (hasLocationPermission()) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startFirebaseObservers() {
        val familyId = localStorage.getFamilyId() ?: return

        serviceScope.launch {
            val authResult = repository.ensureSignedIn()
            if (authResult.isFailure) {
                Log.e(TAG, "ensureSignedIn failed", authResult.exceptionOrNull())
            }

            launch {
                repository.observeSecurityConfig(familyId)
                    .retryWhen { _, _ -> delay(5_000L); true }
                    .catch { Log.e(TAG, "observeSecurityConfig error", it) }
                    .collect { }
            }

            launch {
                repository.observeSettings(familyId)
                    .retryWhen { _, _ -> delay(5_000L); true }
                    .catch { Log.e(TAG, "observeSettings error", it) }
                    .collect { settings -> applySettings(settings) }
            }

            launch {
                repository.observeCommands(familyId)
                    .retryWhen { _, _ -> delay(5_000L); true }
                    .catch { Log.e(TAG, "observeCommands error", it) }
                    .collect { commands -> handleParentCommands(familyId, commands) }
            }

            launch {
                repository.observeRequests(familyId)
                    .retryWhen { _, _ -> delay(5_000L); true }
                    .catch { Log.e(TAG, "observeRequests error", it) }
                    .collect { requests ->
                        requests
                            .filter { it.statusEnum() == RequestStatus.APPROVED && it.id !in handledApprovedRequestIds }
                            .forEach { req ->
                                handledApprovedRequestIds.add(req.id)
                                val isFresh = (System.currentTimeMillis() - req.resolvedAt) < 15 * 60_000L
                                if (!isFresh) return@forEach

                                when (req.requestTypeEnum()) {
                                    RequestType.INSTALL_ACCESS -> {
                                        localStorage.grantInstallSession(req.grantMinutes.coerceAtLeast(15))
                                        policyHelper.setInstallSessionRestrictionsEnabled(true)
                                        lastKnownSessionState = true
                                    }
                                    RequestType.EXTRA_TIME -> Unit
                                    else -> {
                                        if (req.targetPackage.isNotBlank()) {
                                            localStorage.grantTemporaryAccess(req.targetPackage, req.grantMinutes)
                                        }
                                    }
                                }
                            }
                    }
            }
        }
    }

    private fun startMonitoringLoop(): Job = serviceScope.launch {
        val familyId = localStorage.getFamilyId()
        while (isActive) {
            val now = System.currentTimeMillis()

            // 1. Синхронизация 15-минутной сессии установки/удаления и страховка от тихой установки
            val sessionActive = localStorage.hasInstallSessionActive()
            if (lastKnownSessionState != sessionActive) {
                lastKnownSessionState = sessionActive
                policyHelper.setInstallSessionRestrictionsEnabled(sessionActive)
            }
            checkNewInstalledPackagesSafetyNet(sessionActive)

            // 2. Всегда держим Wi-Fi включённым и Family DNS активным
            policyHelper.ensureWifiEnabled()
            if (now - lastDnsCheckMs > 120_000L) {
                lastDnsCheckMs = now
                policyHelper.enforceFamilyDns()
            }

            // 3. Самовосстановление AccessibilityService
            ensureAccessibilityServiceEnabled()

            // 4. Резервный опрос команд раз в 60 секунд (если сокет Firebase заснул на Realme UI)
            if (familyId != null && (now - lastCommandsPollMs > 60_000L)) {
                lastCommandsPollMs = now
                repository.fetchCommandsOnce(familyId).onSuccess { commands ->
                    handleParentCommands(familyId, commands)
                }
            }

            // 5. Оценка экранного времени
            val settings = localStorage.getCachedSettings()
            val stats = usageStatsHelper.getTodayUsageStats()
            val usedMinutes = usageStatsHelper.getTotalMinutesUsed(stats)
            val today = FirebaseRepository.todayDateKey()
            val extraToday = if (settings.extraMinutesDate == today) settings.extraMinutesToday else 0
            val allowedMinutes = settings.dailyLimitMinutes + extraToday

            val shouldLock = settings.forceLocked ||
                    (settings.dailyLimitEnabled && usedMinutes >= allowedMinutes)
            val lockReason = when {
                settings.forceLocked -> "Заблокировано родителем"
                settings.dailyLimitEnabled && usedMinutes >= allowedMinutes ->
                    "Дневной лимит ($allowedMinutes мин) исчерпан"
                else -> ""
            }

            val allowedLockPackages = (settings.lockScreenAllowedPackages + MonitorContract.DEFAULT_LOCK_WHITELIST).distinct()
            if (allowedLockPackages != lastLockTaskPackages) {
                lastLockTaskPackages = allowedLockPackages
                policyHelper.configureLockTask(allowedLockPackages)
            }
            if (shouldLock != lastStatusBarDisabled) {
                lastStatusBarDisabled = shouldLock
                policyHelper.setStatusBarDisabled(shouldLock)
            }

            val prevRuntime = MonitorStateHolder.state.value
            MonitorStateHolder.update {
                it.copy(
                    isKioskLocked = shouldLock,
                    lockReason = lockReason,
                    dailyLimitEnabled = settings.dailyLimitEnabled,
                    usedMinutesToday = usedMinutes,
                    totalAllowedMinutesToday = allowedMinutes,
                    allowedLockPackages = allowedLockPackages,
                    lastSyncTimestamp = now
                )
            }

            // Не перебиваем открытые разрешённые приложения (Камера, Телефон, Галерея)!
            if (shouldLock && powerManager.isInteractive) {
                val allowedSet = (allowedLockPackages + MonitorContract.SAFE_SYSTEM_PACKAGES + packageName).toSet()
                val fgPkg = prevRuntime.currentForegroundPackage
                val inGraceAfterLaunch = (now - prevRuntime.lastAllowedAppLaunchAt) < 4_000L
                val isInsideAllowedApp = prevRuntime.isLockScreenVisible ||
                        inGraceAfterLaunch ||
                        (fgPkg.isNotBlank() && fgPkg in allowedSet)

                if (!wasKioskLocked || !isInsideAllowedApp) {
                    bringLockScreenToFront()
                }
            }
            wasKioskLocked = shouldLock

            // 6. Выгрузка статистики в Firebase каждые 30 секунд
            if (familyId != null && (now - lastStatsUploadMs > 30_000L)) {
                lastStatsUploadMs = now
                repository.uploadDailyUsageStats(familyId, stats, today)
            }

            // 7. Выгрузка списка установленных приложений каждые 10 минут
            if (familyId != null && (now - lastAppsUploadMs > 600_000L)) {
                lastAppsUploadMs = now
                val apps = usageStatsHelper.getLaunchableApps()
                repository.uploadInstalledApps(familyId, apps)
            }

            delay(if (powerManager.isInteractive) 3_000L else 15_000L)
        }
    }

    private fun checkNewInstalledPackagesSafetyNet(sessionActive: Boolean) {
        if (!localStorage.hasKnownPackagesBaseline()) return
        val known = localStorage.getKnownPackages()
        val current = getInstalledPackageNames()
        val newlyAppeared = current - known

        if (newlyAppeared.isEmpty()) return

        if (sessionActive) {
            localStorage.saveKnownPackages(known + newlyAppeared)
        } else {
            newlyAppeared.forEach { pkg ->
                if (pkg != packageName) {
                    policyHelper.blockOrUninstallUnauthorizedPackage(pkg)
                }
            }
        }
    }

    private fun applySettings(settings: FamilySettings) {
        val allowed = (settings.lockScreenAllowedPackages + MonitorContract.DEFAULT_LOCK_WHITELIST).distinct()
        if (allowed != lastLockTaskPackages) {
            lastLockTaskPackages = allowed
            policyHelper.configureLockTask(allowed)
        }
        if (settings.forceLocked) {
            if (lastStatusBarDisabled != true) {
                lastStatusBarDisabled = true
                policyHelper.setStatusBarDisabled(true)
            }
            if (!MonitorStateHolder.state.value.isLockScreenVisible) {
                bringLockScreenToFront()
            }
        }
    }

    private suspend fun handleParentCommands(familyId: String, commands: ParentCommands) {
        if (commands.releaseControl) {
            repository.acknowledgeReleaseControl(familyId)
            policyHelper.releaseDeviceControlAndClearOwner()
            localStorage.clearAll()
            MonitorStateHolder.update { it.copy(isKioskLocked = false, isServiceRunning = false) }
            stopSelf()
            return
        }

        if (commands.updateApkUrl.isNotBlank() &&
            commands.updateVersionCode > BuildConfig.VERSION_CODE &&
            commands.updateRequestedAt != lastAppliedUpdateRequestAt
        ) {
            lastAppliedUpdateRequestAt = commands.updateRequestedAt
            updateManager.downloadAndInstallSilently(commands.updateApkUrl)
                .onFailure { err ->
                    Log.e(TAG, "Silent update failed", err)
                    lastAppliedUpdateRequestAt = 0L
                }
        }
    }

    private fun startLocationUpdates() {
        if (!hasLocationPermission()) return
        val familyId = localStorage.getFamilyId() ?: return

        val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 180_000L)
            .setMinUpdateIntervalMillis(60_000L)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                serviceScope.launch {
                    repository.uploadLocation(
                        familyId,
                        ChildLocation(
                            latitude = loc.latitude,
                            longitude = loc.longitude,
                            accuracyMeters = loc.accuracy,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            }
        }
        locationCallback = callback
        try {
            fusedLocationClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            Log.e(TAG, "Location permission missing", e)
        }
    }

    private fun ensureAccessibilityServiceEnabled() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_SECURE_SETTINGS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val expected = ComponentName(this, ChildAccessibilityService::class.java).flattenToString()
        val current = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: ""

        if (!current.contains(expected)) {
            try {
                val updated = if (current.isBlank()) expected else "$current:$expected"
                Settings.Secure.putString(
                    contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    updated
                )
                Settings.Secure.putInt(contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            } catch (e: SecurityException) {
                Log.w(TAG, "Could not auto-enable accessibility service", e)
            }
        }
    }

    private fun bringLockScreenToFront() {
        val intent = Intent(MonitorContract.ACTION_SHOW_LOCK_SCREEN).apply {
            setPackage(packageName)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        if (intent.resolveActivity(packageManager) != null) {
            startActivity(intent)
        }
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Мониторинг безопасности",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("ParentalControl активен")
            .setContentText("Защита и контроль экранного времени работают")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val TAG = "ChildMonitorService"
        private const val CHANNEL_ID = "child_monitor_channel"
        private const val NOTIFICATION_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context.applicationContext, ChildMonitorService::class.java)
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }
    }
}