package com.pgkchamps.parentalcontrol.monitor

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import com.pgkchamps.parentalcontrol.data.model.AppUsageStat
import com.pgkchamps.parentalcontrol.data.model.InstalledAppMeta
import java.util.Calendar
import java.util.Locale

class UsageStatsHelper(context: Context) {

    private val appContext = context.applicationContext
    private val usageStatsManager =
        appContext.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val packageManager = appContext.packageManager

    fun hasUsageStatsPermission(): Boolean {
        val appOps = appContext.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            appContext.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Точный расчёт экранного времени за текущие сутки (с 00:00) через UsageEvents.
     */
    fun getTodayUsageStats(): Map<String, AppUsageStat> {
        if (!hasUsageStatsPermission()) return emptyMap()

        val now = System.currentTimeMillis()
        val startOfDay = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val excluded = getExcludedPackagesForTimeLimit()
        val activeStart = mutableMapOf<String, Long>()
        val accumulatedMillis = mutableMapOf<String, Long>()
        val lastUsedMap = mutableMapOf<String, Long>()

        val events = usageStatsManager.queryEvents(startOfDay, now)
        val event = UsageEvents.Event()

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            if (pkg in excluded) continue

            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    activeStart[pkg] = event.timeStamp
                    lastUsedMap[pkg] = event.timeStamp
                }
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val start = activeStart.remove(pkg)
                    if (start != null && event.timeStamp > start) {
                        accumulatedMillis[pkg] = (accumulatedMillis[pkg] ?: 0L) + (event.timeStamp - start)
                        lastUsedMap[pkg] = event.timeStamp
                    }
                }
            }
        }

        // Если приложение открыто прямо сейчас — добавляем время до текущего момента
        activeStart.forEach { (pkg, start) ->
            if (now > start) {
                accumulatedMillis[pkg] = (accumulatedMillis[pkg] ?: 0L) + (now - start)
                lastUsedMap[pkg] = now
            }
        }

        return accumulatedMillis
            .filterValues { it >= 10_000L } // отсекаем шум меньше 10 секунд
            .mapValues { (pkg, millis) ->
                AppUsageStat(
                    packageName = pkg,
                    appName = getAppLabel(pkg),
                    totalMinutes = (millis / 60_000L).toInt(),
                    totalMillis = millis,
                    lastUsedAt = lastUsedMap[pkg] ?: now
                )
            }
    }

    fun getTotalMinutesUsed(stats: Map<String, AppUsageStat>): Int {
        val totalMillis = stats.values.sumOf { it.totalMillis }
        return (totalMillis / 60_000L).toInt()
    }

    /**
     * Список всех приложений с иконкой запуска в меню для панели Родителя.
     */
    fun getLaunchableApps(): List<InstalledAppMeta> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        val selfPkg = appContext.packageName

        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == selfPkg) return@mapNotNull null
                val isSystem = (info.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val label = info.loadLabel(packageManager)?.toString()?.ifBlank { pkg } ?: pkg
                InstalledAppMeta(
                    packageName = pkg,
                    appName = label,
                    systemApp = isSystem
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.appName.lowercase(Locale.getDefault()) }
    }

    fun getAppLabel(packageName: String): String {
        return try {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            packageName
        }
    }

    fun getDefaultLauncherPackage(): String? {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
    }

    private fun getExcludedPackagesForTimeLimit(): Set<String> {
        val set = mutableSetOf(
            appContext.packageName,
            "com.android.systemui"
        )
        getDefaultLauncherPackage()?.let { set.add(it) }
        return set
    }
}