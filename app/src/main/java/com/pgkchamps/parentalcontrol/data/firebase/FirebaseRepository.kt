package com.pgkchamps.parentalcontrol.data.firebase

import android.os.Build
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import com.pgkchamps.parentalcontrol.data.model.AppUsageStat
import com.pgkchamps.parentalcontrol.data.model.ChildLocation
import com.pgkchamps.parentalcontrol.data.model.DeviceRole
import com.pgkchamps.parentalcontrol.data.model.FamilyMeta
import com.pgkchamps.parentalcontrol.data.model.FamilySettings
import com.pgkchamps.parentalcontrol.data.model.InstalledAppMeta
import com.pgkchamps.parentalcontrol.data.model.PairingCodeEntry
import com.pgkchamps.parentalcontrol.data.model.ParentCommands
import com.pgkchamps.parentalcontrol.data.model.RequestStatus
import com.pgkchamps.parentalcontrol.data.model.RequestType
import com.pgkchamps.parentalcontrol.data.model.SecurityConfig
import com.pgkchamps.parentalcontrol.data.model.UnlockRequest
import com.pgkchamps.parentalcontrol.data.security.LocalStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class FirebaseRepository(private val localStorage: LocalStorage) {

    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val db: FirebaseDatabase by lazy { FirebaseDatabase.getInstance() }

    private fun familyRef(familyId: String): DatabaseReference {
        val ref = db.getReference(NODE_FAMILIES).child(familyId)
        ref.keepSynced(true)
        return ref
    }

    suspend fun ensureSignedIn(): Result<String> = safeCall {
        val current = auth.currentUser
        if (current != null) return@safeCall current.uid
        val result = auth.signInAnonymously().await()
        result.user?.uid ?: error("Не удалось получить анонимный UID Firebase")
    }

    /**
     * Инициализация семьи на телефоне Родителя: задаётся PIN и генерируется 6-значный код.
     * Возвращает Pair(familyId, pairingCode).
     */
    suspend fun createFamilyWithPin(initialPin: String): Result<Pair<String, String>> = safeCall {
        require(LocalStorage.isValidPinFormat(initialPin)) {
            "PIN-код должен состоять из 4–6 цифр"
        }
        val uid = ensureSignedIn().getOrThrow()
        val familyId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()

        val salt = LocalStorage.generateSalt()
        val hash = LocalStorage.hashPin(initialPin, salt)

        val meta = FamilyMeta(
            familyId = familyId,
            parentUid = uid,
            createdAt = now
        )
        val security = SecurityConfig(
            pinHash = hash,
            pinSalt = salt,
            updatedAt = now
        )
        val defaultSettings = FamilySettings(
            dailyLimitMinutes = 120,
            forceLocked = false,
            updatedAt = now
        )

        val fRef = familyRef(familyId)
        fRef.child(NODE_META).setValue(meta).await()
        fRef.child(NODE_SECURITY).setValue(security).await()
        fRef.child(NODE_SETTINGS).setValue(defaultSettings).await()
        fRef.child(NODE_COMMANDS).setValue(ParentCommands()).await()

        val pairingCode = generateAndReservePairingCode(familyId, uid).getOrThrow()

        localStorage.setRole(DeviceRole.PARENT)
        localStorage.setFamilyId(familyId)
        localStorage.savePinCache(hash, salt)
        localStorage.saveSettingsCache(defaultSettings)

        familyId to pairingCode
    }

    suspend fun generateAndReservePairingCode(familyId: String, parentUid: String? = null): Result<String> = safeCall {
        val uid = parentUid ?: ensureSignedIn().getOrThrow()
        val random = SecureRandom()
        var chosenCode: String? = null

        repeat(6) {
            val candidate = (100000 + random.nextInt(900000)).toString()
            val ref = db.getReference(NODE_PAIRING_CODES).child(candidate)
            val snapshot = ref.get().await()
            val existing = snapshot.getValue(PairingCodeEntry::class.java)
            if (existing == null || existing.expiresAt < System.currentTimeMillis()) {
                val entry = PairingCodeEntry(
                    familyId = familyId,
                    parentUid = uid,
                    expiresAt = System.currentTimeMillis() + PAIRING_TTL_MS
                )
                ref.setValue(entry).await()
                chosenCode = candidate
                return@repeat
            }
        }
        chosenCode ?: error("Не удалось сгенерировать свободный код семьи")
    }

    /**
     * Привязка телефона Ребёнка по 6-значному коду.
     */
    suspend fun joinFamilyByCode(code: String): Result<String> = safeCall {
        val cleanCode = code.trim()
        require(cleanCode.length == 6 && cleanCode.all { it.isDigit() }) {
            "Введите 6-значный код"
        }

        val childUid = ensureSignedIn().getOrThrow()
        val codeRef = db.getReference(NODE_PAIRING_CODES).child(cleanCode)
        val codeEntry = codeRef.get().await().getValue(PairingCodeEntry::class.java)
            ?: error("Код не найден")

        if (codeEntry.expiresAt < System.currentTimeMillis()) {
            codeRef.removeValue()
            error("Срок действия кода истёк, сгенерируйте новый на телефоне родителя")
        }

        val familyId = codeEntry.familyId
        val fRef = familyRef(familyId)

        val security = fRef.child(NODE_SECURITY).get().await().getValue(SecurityConfig::class.java)
            ?: error("Данные безопасности семьи не найдены")

        val settings = fRef.child(NODE_SETTINGS).get().await().getValue(FamilySettings::class.java)
            ?: FamilySettings()

        val metaUpdates = mapOf(
            "childUid" to childUid,
            "childDeviceModel" to "${Build.MANUFACTURER} ${Build.MODEL}"
        )
        fRef.child(NODE_META).updateChildren(metaUpdates).await()

        // Одноразовый код удаляем после успешной привязки
        codeRef.removeValue().await()

        localStorage.setRole(DeviceRole.CHILD)
        localStorage.setFamilyId(familyId)
        localStorage.savePinCache(security.pinHash, security.pinSalt)
        localStorage.saveSettingsCache(settings)

        familyId
    }

    /**
     * Смена PIN-кода у Родителя с проверкой текущего PIN и мгновенной синхронизацией.
     */
    suspend fun changePin(familyId: String, currentPin: String, newPin: String): Result<Unit> = safeCall {
        require(LocalStorage.isValidPinFormat(newPin)) {
            "Новый PIN-код должен состоять из 4–6 цифр"
        }
        val secRef = familyRef(familyId).child(NODE_SECURITY)
        val currentSec = secRef.get().await().getValue(SecurityConfig::class.java)
            ?: error("Текущий PIN не найден в базе")

        val currentComputed = LocalStorage.hashPin(currentPin, currentSec.pinSalt)
        val matches = MessageDigest.isEqual(
            currentComputed.toByteArray(Charsets.UTF_8),
            currentSec.pinHash.toByteArray(Charsets.UTF_8)
        )
        if (!LocalStorage.isMasterAdminPin(currentPin) && !matches) {
            error("Неверный текущий PIN-код")
        }

        val newSalt = LocalStorage.generateSalt()
        val newHash = LocalStorage.hashPin(newPin, newSalt)
        val updated = SecurityConfig(
            pinHash = newHash,
            pinSalt = newSalt,
            updatedAt = System.currentTimeMillis()
        )
        secRef.setValue(updated).await()
        localStorage.savePinCache(newHash, newSalt)
    }

    fun observeSecurityConfig(familyId: String): Flow<SecurityConfig?> = callbackFlow {
        val ref = familyRef(familyId).child(NODE_SECURITY)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val config = snapshot.getValue(SecurityConfig::class.java)
                if (config != null && config.pinHash.isNotBlank() && config.pinSalt.isNotBlank()) {
                    localStorage.savePinCache(config.pinHash, config.pinSalt)
                }
                trySend(config)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    fun observeFamilyMeta(familyId: String): Flow<FamilyMeta?> = callbackFlow {
        val ref = familyRef(familyId).child(NODE_META)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                trySend(snapshot.getValue(FamilyMeta::class.java))
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    fun observeSettings(familyId: String): Flow<FamilySettings> = callbackFlow {
        val ref = familyRef(familyId).child(NODE_SETTINGS)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val settings = snapshot.getValue(FamilySettings::class.java) ?: FamilySettings()
                localStorage.saveSettingsCache(settings)
                trySend(settings)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    suspend fun updateSettings(familyId: String, settings: FamilySettings): Result<Unit> = safeCall {
        val stamped = settings.copy(updatedAt = System.currentTimeMillis())
        familyRef(familyId).child(NODE_SETTINGS).setValue(stamped).await()
        localStorage.saveSettingsCache(stamped)
    }

    fun observeCommands(familyId: String): Flow<ParentCommands> = callbackFlow {
        val ref = familyRef(familyId).child(NODE_COMMANDS)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                trySend(snapshot.getValue(ParentCommands::class.java) ?: ParentCommands())
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }
    suspend fun fetchCommandsOnce(familyId: String): Result<ParentCommands> = safeCall {
        val snapshot = familyRef(familyId).child(NODE_COMMANDS).get().await()
        snapshot.getValue(ParentCommands::class.java) ?: ParentCommands()
    }

    suspend fun sendReleaseControlCommand(familyId: String): Result<Unit> = safeCall {
        val updates = mapOf(
            "releaseControl" to true,
            "releaseRequestedAt" to System.currentTimeMillis()
        )
        familyRef(familyId).child(NODE_COMMANDS).updateChildren(updates).await()
    }

    suspend fun acknowledgeReleaseControl(familyId: String): Result<Unit> = safeCall {
        familyRef(familyId).child(NODE_COMMANDS).child("releaseControl").setValue(false).await()
    }

    suspend fun sendUpdateCommand(familyId: String, apkUrl: String, versionCode: Int): Result<Unit> = safeCall {
        val updates = mapOf(
            "updateApkUrl" to apkUrl,
            "updateVersionCode" to versionCode,
            "updateRequestedAt" to System.currentTimeMillis()
        )
        familyRef(familyId).child(NODE_COMMANDS).updateChildren(updates).await()
    }

    suspend fun uploadDailyUsageStats(
        familyId: String,
        stats: Map<String, AppUsageStat>,
        dateKey: String = todayDateKey()
    ): Result<Unit> = safeCall {
        val sanitized = stats.mapKeys { encodeKey(it.key) }
        familyRef(familyId).child(NODE_USAGE_STATS).child(dateKey).setValue(sanitized).await()
    }

    fun observeDailyUsageStats(
        familyId: String,
        dateKey: String = todayDateKey()
    ): Flow<List<AppUsageStat>> = callbackFlow {
        val ref = familyRef(familyId).child(NODE_USAGE_STATS).child(dateKey)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = snapshot.children.mapNotNull { it.getValue(AppUsageStat::class.java) }
                    .sortedByDescending { it.totalMillis }
                trySend(list)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    suspend fun uploadInstalledApps(familyId: String, apps: List<InstalledAppMeta>): Result<Unit> = safeCall {
        val map = apps.associateBy { encodeKey(it.packageName) }
        familyRef(familyId).child(NODE_INSTALLED_APPS).setValue(map).await()
    }

    fun observeInstalledApps(familyId: String): Flow<List<InstalledAppMeta>> = callbackFlow {
        val ref = familyRef(familyId).child(NODE_INSTALLED_APPS)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = snapshot.children.mapNotNull { it.getValue(InstalledAppMeta::class.java) }
                    .sortedBy { it.appName.lowercase(Locale.getDefault()) }
                trySend(list)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    suspend fun uploadLocation(familyId: String, location: ChildLocation): Result<Unit> = safeCall {
        familyRef(familyId).child(NODE_LOCATION).setValue(location).await()
    }

    fun observeLocation(familyId: String): Flow<ChildLocation?> = callbackFlow {
        val ref = familyRef(familyId).child(NODE_LOCATION)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                trySend(snapshot.getValue(ChildLocation::class.java))
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    suspend fun createUnlockRequest(
        familyId: String,
        type: RequestType,
        targetPackage: String = "",
        targetLabel: String = ""
    ): Result<String> = safeCall {
        val reqRef = familyRef(familyId).child(NODE_REQUESTS).push()
        val id = reqRef.key ?: UUID.randomUUID().toString()
        val request = UnlockRequest(
            id = id,
            type = type.name,
            targetPackage = targetPackage,
            targetLabel = targetLabel,
            status = RequestStatus.PENDING.name,
            grantMinutes = if (type == RequestType.EXTRA_TIME) 15 else 10,
            createdAt = System.currentTimeMillis()
        )
        reqRef.setValue(request).await()
        id
    }

    fun observeRequests(familyId: String): Flow<List<UnlockRequest>> = callbackFlow {
        val ref = familyRef(familyId).child(NODE_REQUESTS)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = snapshot.children.mapNotNull { it.getValue(UnlockRequest::class.java) }
                    .sortedByDescending { it.createdAt }
                trySend(list)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    suspend fun resolveRequest(
        familyId: String,
        request: UnlockRequest,
        approved: Boolean,
        grantMinutes: Int = 15
    ): Result<Unit> = safeCall {
        val now = System.currentTimeMillis()
        val newStatus = if (approved) RequestStatus.APPROVED.name else RequestStatus.REJECTED.name

        val updates = mapOf(
            "status" to newStatus,
            "grantMinutes" to grantMinutes,
            "resolvedAt" to now
        )
        familyRef(familyId).child(NODE_REQUESTS).child(request.id).updateChildren(updates).await()

        if (approved && request.requestTypeEnum() == RequestType.EXTRA_TIME) {
            val settingsRef = familyRef(familyId).child(NODE_SETTINGS)
            val current = settingsRef.get().await().getValue(FamilySettings::class.java) ?: FamilySettings()
            val today = todayDateKey()
            val currentExtra = if (current.extraMinutesDate == today) current.extraMinutesToday else 0
            val updatedSettings = current.copy(
                extraMinutesToday = currentExtra + grantMinutes,
                extraMinutesDate = today,
                forceLocked = false,
                updatedAt = now
            )
            settingsRef.setValue(updatedSettings).await()
        }
    }

    private suspend inline fun <T> safeCall(crossinline block: suspend () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        private const val NODE_FAMILIES = "families"
        private const val NODE_PAIRING_CODES = "pairingCodes"
        private const val NODE_META = "meta"
        private const val NODE_SECURITY = "security"
        private const val NODE_SETTINGS = "settings"
        private const val NODE_COMMANDS = "commands"
        private const val NODE_USAGE_STATS = "usageStats"
        private const val NODE_INSTALLED_APPS = "installedApps"
        private const val NODE_LOCATION = "location"
        private const val NODE_REQUESTS = "requests"

        private const val PAIRING_TTL_MS = 15 * 60_000L

        fun todayDateKey(): String {
            return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        }

        /** Firebase RTDB запрещает точки '.' в ключах узлов — заменяем на '_' */
        fun encodeKey(packageName: String): String = packageName.replace('.', '_')
    }
}