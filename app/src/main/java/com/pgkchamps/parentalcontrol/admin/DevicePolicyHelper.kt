package com.pgkchamps.parentalcontrol.admin

import android.Manifest
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.UserManager
import android.util.Log
import com.pgkchamps.parentalcontrol.monitor.UpdateResultReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DevicePolicyHelper(context: Context) {

    private val appContext = context.applicationContext
    private val dpm = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val adminComponent: ComponentName = MyDeviceAdminReceiver.getComponentName(appContext)

    enum class DnsResult {
        SUCCESS,
        NOT_DEVICE_OWNER,
        HOST_UNREACHABLE,
        FAILED
    }

    fun isDeviceOwner(): Boolean = dpm.isDeviceOwnerApp(appContext.packageName)

    fun isAdminActive(): Boolean = dpm.isAdminActive(adminComponent)

    fun applyBaseChildRestrictions(
        disableUsbDebugging: Boolean = false,
        installSessionActive: Boolean = false
    ): Boolean {
        if (!isDeviceOwner()) return false

        // Разрешаем обновление уже установленных приложений в Google Play
        try {
            dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_INSTALL_APPS)
        } catch (e: SecurityException) {
            Log.e(TAG, "Failed to clear DISALLOW_INSTALL_APPS", e)
        }

        val restrictions = mutableListOf(
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_ADD_USER,
            UserManager.DISALLOW_CONFIG_DATE_TIME,
            UserManager.DISALLOW_AIRPLANE_MODE,
            UserManager.DISALLOW_CONFIG_WIFI,
            UserManager.DISALLOW_CONFIG_TETHERING,
            UserManager.DISALLOW_NETWORK_RESET,
            UserManager.DISALLOW_CONFIG_VPN,
            UserManager.DISALLOW_CONFIG_PRIVATE_DNS,
            UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA,
            UserManager.DISALLOW_USB_FILE_TRANSFER
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            restrictions.add(UserManager.DISALLOW_CHANGE_WIFI_STATE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            restrictions.add(UserManager.DISALLOW_ADD_PRIVATE_PROFILE)
        }
        if (disableUsbDebugging) {
            restrictions.add(UserManager.DISALLOW_DEBUGGING_FEATURES)
        }

        restrictions.forEach { restriction ->
            try {
                dpm.addUserRestriction(adminComponent, restriction)
            } catch (e: SecurityException) {
                Log.e(TAG, "Failed to apply restriction: $restriction", e)
            }
        }

        setInstallSessionRestrictionsEnabled(installSessionActive)
        protectSelfPackage()
        grantNonSensorPermissions()
        return true
    }

    /**
     * Управляет флагами установки из неизвестных источников и запрета удаления приложений.
     * @param sessionActive true — временно разрешить установку/удаление (15-мин сессия родителя).
     */
    fun setInstallSessionRestrictionsEnabled(sessionActive: Boolean) {
        if (!isDeviceOwner()) return
        val installAndUninstallRestrictions = listOf(
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY,
            UserManager.DISALLOW_UNINSTALL_APPS
        )
        installAndUninstallRestrictions.forEach { restriction ->
            try {
                if (sessionActive) {
                    dpm.clearUserRestriction(adminComponent, restriction)
                } else {
                    dpm.addUserRestriction(adminComponent, restriction)
                }
            } catch (e: SecurityException) {
                Log.e(TAG, "Failed to toggle restriction $restriction (sessionActive=$sessionActive)", e)
            }
        }
    }

    /**
     * Страховка: мгновенно скрывает и пытается тихо удалить новый пакет,
     * установленный без активной 15-минутной сессии разрешения.
     */
    fun blockOrUninstallUnauthorizedPackage(targetPackage: String) {
        if (!isDeviceOwner() || targetPackage == appContext.packageName) return
        try {
            // 1. Мгновенно скрываем, чтобы ребёнок не успел открыть
            dpm.setApplicationHidden(adminComponent, targetPackage, true)

            // 2. Временно снимаем DISALLOW_UNINSTALL_APPS, иначе система не даст удалить
            dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_UNINSTALL_APPS)

            val intent = Intent(appContext, UpdateResultReceiver::class.java).apply {
                putExtra(UpdateResultReceiver.EXTRA_REAPPLY_UNINSTALL_RESTRICTION, true)
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appContext,
                targetPackage.hashCode(),
                intent,
                flags
            )
            appContext.packageManager.packageInstaller.uninstall(targetPackage, pendingIntent.intentSender)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to uninstall unauthorized package $targetPackage", e)
            try {
                dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_UNINSTALL_APPS)
            } catch (_: Exception) {
            }
        }
    }

    fun protectSelfPackage() {
        if (!isDeviceOwner()) return
        val pkg = appContext.packageName
        dpm.setUninstallBlocked(adminComponent, pkg, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            dpm.setUserControlDisabledPackages(adminComponent, listOf(pkg))
        }
    }

    suspend fun enforceFamilyDns(host: String = FAMILY_DNS_HOST): DnsResult =
        withContext(Dispatchers.IO) {
            if (!isDeviceOwner()) return@withContext DnsResult.NOT_DEVICE_OWNER
            try {
                val result = dpm.setGlobalPrivateDnsModeSpecifiedHost(adminComponent, host)
                when (result) {
                    DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR -> {
                        dpm.addUserRestriction(adminComponent, UserManager.DISALLOW_CONFIG_PRIVATE_DNS)
                        DnsResult.SUCCESS
                    }
                    DevicePolicyManager.PRIVATE_DNS_SET_ERROR_HOST_NOT_SERVING -> DnsResult.HOST_UNREACHABLE
                    else -> DnsResult.FAILED
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error setting Private DNS", e)
                DnsResult.FAILED
            }
        }

    @Suppress("DEPRECATION")
    fun ensureWifiEnabled(): Boolean {
        return try {
            if (!wifiManager.isWifiEnabled) {
                wifiManager.setWifiEnabled(true)
            } else {
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enable Wi-Fi", e)
            false
        }
    }

    fun configureLockTask(allowedPackages: List<String>) {
        if (!isDeviceOwner()) return
        val packages = (allowedPackages + appContext.packageName).distinct().toTypedArray()
        dpm.setLockTaskPackages(adminComponent, packages)
        dpm.setLockTaskFeatures(adminComponent, DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
    }

    fun setStatusBarDisabled(disabled: Boolean) {
        if (!isDeviceOwner()) return
        try {
            dpm.setStatusBarDisabled(adminComponent, disabled)
        } catch (e: SecurityException) {
            Log.e(TAG, "setStatusBarDisabled failed", e)
        }
    }

    fun setPackageHidden(packageName: String, hidden: Boolean) {
        if (!isDeviceOwner() || packageName == appContext.packageName) return
        try {
            dpm.setApplicationHidden(adminComponent, packageName, hidden)
        } catch (e: Exception) {
            Log.e(TAG, "setApplicationHidden failed for $packageName", e)
        }
    }

    fun grantNonSensorPermissions() {
        if (!isDeviceOwner()) return
        val pkg = appContext.packageName

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setPermissionGranted(pkg, Manifest.permission.POST_NOTIFICATIONS)
        }

        val canGrantSensors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            dpm.canAdminGrantSensorsPermissions()
        } else {
            true
        }

        if (canGrantSensors) {
            setPermissionGranted(pkg, Manifest.permission.ACCESS_FINE_LOCATION)
            setPermissionGranted(pkg, Manifest.permission.ACCESS_COARSE_LOCATION)
            setPermissionGranted(pkg, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            setPermissionGranted(pkg, Manifest.permission.CAMERA)
        }
    }

    private fun setPermissionGranted(packageName: String, permission: String) {
        try {
            if (appContext.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                dpm.setPermissionGrantState(
                    adminComponent,
                    packageName,
                    permission,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not auto-grant $permission", e)
        }
    }

    @Suppress("DEPRECATION")
    fun releaseDeviceControlAndClearOwner(): Boolean {
        if (!isDeviceOwner()) return false
        val pkg = appContext.packageName

        try {
            dpm.setStatusBarDisabled(adminComponent, false)
            dpm.setLockTaskPackages(adminComponent, emptyArray())
            dpm.setUninstallBlocked(adminComponent, pkg, false)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                dpm.setUserControlDisabledPackages(adminComponent, emptyList())
            }

            dpm.setGlobalPrivateDnsModeOpportunistic(adminComponent)

            val allRestrictions = listOf(
                UserManager.DISALLOW_FACTORY_RESET,
                UserManager.DISALLOW_SAFE_BOOT,
                UserManager.DISALLOW_ADD_USER,
                UserManager.DISALLOW_CONFIG_DATE_TIME,
                UserManager.DISALLOW_AIRPLANE_MODE,
                UserManager.DISALLOW_CONFIG_WIFI,
                UserManager.DISALLOW_CONFIG_TETHERING,
                UserManager.DISALLOW_NETWORK_RESET,
                UserManager.DISALLOW_CONFIG_VPN,
                UserManager.DISALLOW_CONFIG_PRIVATE_DNS,
                UserManager.DISALLOW_INSTALL_APPS,
                UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
                UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY,
                UserManager.DISALLOW_UNINSTALL_APPS,
                UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA,
                UserManager.DISALLOW_USB_FILE_TRANSFER,
                UserManager.DISALLOW_DEBUGGING_FEATURES
            )
            allRestrictions.forEach { dpm.clearUserRestriction(adminComponent, it) }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_CHANGE_WIFI_STATE)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                dpm.clearUserRestriction(adminComponent, UserManager.DISALLOW_ADD_PRIVATE_PROFILE)
            }

            dpm.clearDeviceOwnerApp(pkg)
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear Device Owner", e)
            return false
        }
    }

    companion object {
        private const val TAG = "DevicePolicyHelper"
        const val FAMILY_DNS_HOST = "family.adguard-dns.com"
    }
}