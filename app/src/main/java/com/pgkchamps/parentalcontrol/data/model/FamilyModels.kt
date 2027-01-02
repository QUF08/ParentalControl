package com.pgkchamps.parentalcontrol.data.model

import androidx.annotation.Keep
import com.google.firebase.database.IgnoreExtraProperties

enum class DeviceRole {
    NONE,
    PARENT,
    CHILD
}

enum class RequestType {
    SETTINGS_ACCESS,
    APP_ACCESS,
    EXTRA_TIME,
    INSTALL_ACCESS
}

enum class RequestStatus {
    PENDING,
    APPROVED,
    REJECTED
}

@Keep
@IgnoreExtraProperties
data class FamilyMeta(
    val familyId: String = "",
    val parentUid: String = "",
    val childUid: String = "",
    val childDeviceModel: String = "",
    val createdAt: Long = 0L
)

@Keep
@IgnoreExtraProperties
data class PairingCodeEntry(
    val familyId: String = "",
    val parentUid: String = "",
    val expiresAt: Long = 0L
)

@Keep
@IgnoreExtraProperties
data class SecurityConfig(
    val pinHash: String = "",
    val pinSalt: String = "",
    val updatedAt: Long = 0L
)

@Keep
@IgnoreExtraProperties
data class FamilySettings(
    val dailyLimitEnabled: Boolean = true,
    val dailyLimitMinutes: Int = 120,
    val extraMinutesToday: Int = 0,
    val extraMinutesDate: String = "",
    val forceLocked: Boolean = false,
    val lockScreenAllowedPackages: List<String> = emptyList(),
    val blockedPackages: List<String> = emptyList(),
    val updatedAt: Long = 0L
)

@Keep
@IgnoreExtraProperties
data class ParentCommands(
    val releaseControl: Boolean = false,
    val releaseRequestedAt: Long = 0L,
    val updateApkUrl: String = "",
    val updateVersionCode: Int = 0,
    val updateRequestedAt: Long = 0L
)

@Keep
@IgnoreExtraProperties
data class AppUsageStat(
    val packageName: String = "",
    val appName: String = "",
    val totalMinutes: Int = 0,
    val totalMillis: Long = 0L,
    val lastUsedAt: Long = 0L
)

@Keep
@IgnoreExtraProperties
data class InstalledAppMeta(
    val packageName: String = "",
    val appName: String = "",
    val systemApp: Boolean = false
)

@Keep
@IgnoreExtraProperties
data class ChildLocation(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracyMeters: Float = 0f,
    val updatedAt: Long = 0L
)

@Keep
@IgnoreExtraProperties
data class UnlockRequest(
    val id: String = "",
    val type: String = RequestType.APP_ACCESS.name,
    val targetPackage: String = "",
    val targetLabel: String = "",
    val status: String = RequestStatus.PENDING.name,
    val grantMinutes: Int = 10,
    val createdAt: Long = 0L,
    val resolvedAt: Long = 0L
) {
    fun requestTypeEnum(): RequestType =
        runCatching { RequestType.valueOf(type) }.getOrDefault(RequestType.APP_ACCESS)

    fun statusEnum(): RequestStatus =
        runCatching { RequestStatus.valueOf(status) }.getOrDefault(RequestStatus.PENDING)
}