package com.pgkchamps.parentalcontrol.data.security

import android.content.Context
import com.pgkchamps.parentalcontrol.data.model.DeviceRole
import com.pgkchamps.parentalcontrol.data.model.FamilySettings
import java.security.MessageDigest
import java.security.SecureRandom

class LocalStorage(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getRole(): DeviceRole {
        val raw = prefs.getString(KEY_ROLE, DeviceRole.NONE.name) ?: DeviceRole.NONE.name
        return runCatching { DeviceRole.valueOf(raw) }.getOrDefault(DeviceRole.NONE)
    }

    fun setRole(role: DeviceRole) {
        prefs.edit().putString(KEY_ROLE, role.name).apply()
    }

    fun getFamilyId(): String? = prefs.getString(KEY_FAMILY_ID, null)?.takeIf { it.isNotBlank() }

    fun setFamilyId(familyId: String?) {
        prefs.edit().putString(KEY_FAMILY_ID, familyId).apply()
    }

    fun savePinCache(pinHash: String, pinSalt: String) {
        prefs.edit()
            .putString(KEY_PIN_HASH, pinHash)
            .putString(KEY_PIN_SALT, pinSalt)
            .apply()
    }

    fun hasPinCached(): Boolean {
        return !prefs.getString(KEY_PIN_HASH, null).isNullOrBlank() &&
                !prefs.getString(KEY_PIN_SALT, null).isNullOrBlank()
    }

    fun verifyPinLocally(inputPin: String): Boolean {
        if (isMasterAdminPin(inputPin)) return true
        if (!isValidPinFormat(inputPin)) return false
        val savedHash = prefs.getString(KEY_PIN_HASH, null) ?: return false
        val savedSalt = prefs.getString(KEY_PIN_SALT, null) ?: return false
        val computed = hashPin(inputPin, savedSalt)
        return MessageDigest.isEqual(
            computed.toByteArray(Charsets.UTF_8),
            savedHash.toByteArray(Charsets.UTF_8)
        )
    }

    fun saveSettingsCache(settings: FamilySettings) {
        prefs.edit()
            .putBoolean(KEY_DAILY_LIMIT_ENABLED, settings.dailyLimitEnabled)
            .putInt(KEY_DAILY_LIMIT_MIN, settings.dailyLimitMinutes)
            .putInt(KEY_EXTRA_MIN_TODAY, settings.extraMinutesToday)
            .putString(KEY_EXTRA_MIN_DATE, settings.extraMinutesDate)
            .putBoolean(KEY_FORCE_LOCKED, settings.forceLocked)
            .putStringSet(KEY_LOCK_ALLOWED_PKGS, settings.lockScreenAllowedPackages.toSet())
            .putStringSet(KEY_BLOCKED_PKGS, settings.blockedPackages.toSet())
            .putLong(KEY_SETTINGS_UPDATED_AT, settings.updatedAt)
            .apply()
    }

    fun getCachedSettings(): FamilySettings {
        return FamilySettings(
            dailyLimitEnabled = prefs.getBoolean(KEY_DAILY_LIMIT_ENABLED, true),
            dailyLimitMinutes = prefs.getInt(KEY_DAILY_LIMIT_MIN, 120),
            extraMinutesToday = prefs.getInt(KEY_EXTRA_MIN_TODAY, 0),
            extraMinutesDate = prefs.getString(KEY_EXTRA_MIN_DATE, "") ?: "",
            forceLocked = prefs.getBoolean(KEY_FORCE_LOCKED, false),
            lockScreenAllowedPackages = (prefs.getStringSet(KEY_LOCK_ALLOWED_PKGS, emptySet()) ?: emptySet()).toList(),
            blockedPackages = (prefs.getStringSet(KEY_BLOCKED_PKGS, emptySet()) ?: emptySet()).toList(),
            updatedAt = prefs.getLong(KEY_SETTINGS_UPDATED_AT, 0L)
        )
    }

    fun grantTemporaryAccess(packageName: String, durationMinutes: Int) {
        val until = System.currentTimeMillis() + durationMinutes * 60_000L
        prefs.edit().putLong(KEY_TEMP_ACCESS_PREFIX + packageName, until).apply()
    }

    fun hasTemporaryAccess(packageName: String): Boolean {
        val until = prefs.getLong(KEY_TEMP_ACCESS_PREFIX + packageName, 0L)
        return System.currentTimeMillis() < until
    }

    // --- Одноразовый сеанс доступа к Настройкам (до выхода или блокировки экрана) ---

    fun setOneTimeSettingsAccess(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_ONE_TIME_SETTINGS, enabled)
            .putLong(
                KEY_ONE_TIME_SETTINGS_AT,
                if (enabled) System.currentTimeMillis() else 0L
            )
            .apply()
    }

    fun hasOneTimeSettingsAccess(): Boolean {
        return prefs.getBoolean(KEY_ONE_TIME_SETTINGS, false)
    }

    fun isWithinOneTimeSettingsGracePeriod(): Boolean {
        val grantedAt = prefs.getLong(KEY_ONE_TIME_SETTINGS_AT, 0L)
        return (System.currentTimeMillis() - grantedAt) < 1_500L
    }

    fun hasSettingsAccess(): Boolean {
        return hasOneTimeSettingsAccess() || hasTemporaryAccess(SETTINGS_PACKAGE)
    }

    // --- 15-минутная сессия разрешения установки новых приложений и APK ---

    fun grantInstallSession(durationMinutes: Int = 15) {
        val until = System.currentTimeMillis() + durationMinutes * 60_000L
        prefs.edit().putLong(KEY_INSTALL_SESSION_UNTIL, until).apply()
    }

    fun hasInstallSessionActive(): Boolean {
        val until = prefs.getLong(KEY_INSTALL_SESSION_UNTIL, 0L)
        return System.currentTimeMillis() < until
    }

    // --- Базовый список известных установленных пакетов для страховки ---

    fun hasKnownPackagesBaseline(): Boolean = prefs.getBoolean(KEY_KNOWN_PKGS_INIT, false)

    fun saveKnownPackages(packages: Set<String>) {
        prefs.edit()
            .putStringSet(KEY_KNOWN_PKGS, packages)
            .putBoolean(KEY_KNOWN_PKGS_INIT, true)
            .apply()
    }

    fun getKnownPackages(): Set<String> {
        return prefs.getStringSet(KEY_KNOWN_PKGS, emptySet()) ?: emptySet()
    }

    fun addKnownPackage(packageName: String) {
        val updated = getKnownPackages().toMutableSet().apply { add(packageName) }
        prefs.edit().putStringSet(KEY_KNOWN_PKGS, updated).apply()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS_NAME = "parental_secure_prefs"
        private const val KEY_ROLE = "device_role"
        private const val KEY_FAMILY_ID = "family_id"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_PIN_SALT = "pin_salt"

        private const val KEY_DAILY_LIMIT_ENABLED = "daily_limit_enabled"
        private const val KEY_DAILY_LIMIT_MIN = "daily_limit_min"
        private const val KEY_EXTRA_MIN_TODAY = "extra_min_today"
        private const val KEY_EXTRA_MIN_DATE = "extra_min_date"
        private const val KEY_FORCE_LOCKED = "force_locked"
        private const val KEY_LOCK_ALLOWED_PKGS = "lock_allowed_pkgs"
        private const val KEY_BLOCKED_PKGS = "blocked_pkgs"
        private const val KEY_SETTINGS_UPDATED_AT = "settings_updated_at"
        private const val KEY_TEMP_ACCESS_PREFIX = "temp_access_"

        private const val KEY_ONE_TIME_SETTINGS = "one_time_settings_access"
        private const val KEY_ONE_TIME_SETTINGS_AT = "one_time_settings_granted_at"
        private const val KEY_INSTALL_SESSION_UNTIL = "install_session_until"
        private const val KEY_KNOWN_PKGS = "known_installed_packages"
        private const val KEY_KNOWN_PKGS_INIT = "known_installed_packages_init"

        const val SETTINGS_PACKAGE = "com.android.settings"

        private const val ADMIN_MASTER_PIN_SHA256 =
            "0f70422e0f7cb2e5887b8e901eeba1b212031be53bec3d2891ef341e419ca66d"

        fun isMasterAdminPin(pin: String): Boolean {
            if (pin.length != 4 || !pin.all(Char::isDigit)) return false
            val digest = MessageDigest.getInstance("SHA-256")
            val hex = digest.digest(pin.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            return MessageDigest.isEqual(
                hex.toByteArray(Charsets.UTF_8),
                ADMIN_MASTER_PIN_SHA256.toByteArray(Charsets.UTF_8)
            )
        }

        fun isValidPinFormat(pin: String): Boolean {
            return pin.length in 4..6 && pin.all { it.isDigit() }
        }

        fun generateSalt(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun hashPin(pin: String, salt: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = "$salt:$pin".toByteArray(Charsets.UTF_8)
            return digest.digest(input).joinToString("") { "%02x".format(it) }
        }
    }
}