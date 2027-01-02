package com.pgkchamps.parentalcontrol.ui.child

import android.Manifest
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SignalCellularOff
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pgkchamps.parentalcontrol.admin.DevicePolicyHelper
import com.pgkchamps.parentalcontrol.data.firebase.FirebaseRepository
import com.pgkchamps.parentalcontrol.data.model.RequestType
import com.pgkchamps.parentalcontrol.data.security.LocalStorage
import com.pgkchamps.parentalcontrol.monitor.MonitorStateHolder
import com.pgkchamps.parentalcontrol.ui.theme.ParentalControlTheme
import com.pgkchamps.parentalcontrol.ui.theme.ThemePreferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LockScreenActivity : ComponentActivity() {

    private lateinit var dpm: DevicePolicyManager
    private lateinit var policyHelper: DevicePolicyHelper
    private lateinit var localStorage: LocalStorage
    private lateinit var repository: FirebaseRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        policyHelper = DevicePolicyHelper(this)
        localStorage = LocalStorage(this)
        repository = FirebaseRepository(localStorage)

        setContent {
            val isDark = remember { ThemePreferences.isDarkTheme(this) }
            val runtimeState by MonitorStateHolder.state.collectAsStateWithLifecycle()

            LaunchedEffect(runtimeState.isKioskLocked) {
                if (!runtimeState.isKioskLocked) {
                    stopLockTaskSafely()
                    policyHelper.setStatusBarDisabled(false)
                    finish()
                } else {
                    enterLockTaskIfPermitted()
                }
            }

            BackHandler(enabled = true) {}

            ParentalControlTheme(darkTheme = isDark) {
                LockScreenContent(
                    lockReason = runtimeState.lockReason.ifBlank { "Экран заблокирован" },
                    allowedPackages = runtimeState.allowedLockPackages,
                    repository = repository,
                    localStorage = localStorage
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        MonitorStateHolder.update { it.copy(isLockScreenVisible = true) }
        if (!MonitorStateHolder.state.value.isKioskLocked) {
            stopLockTaskSafely()
            finish()
        } else {
            enterLockTaskIfPermitted()
        }
    }

    override fun onPause() {
        super.onPause()
        MonitorStateHolder.update { it.copy(isLockScreenVisible = false) }
    }

    private fun enterLockTaskIfPermitted() {
        if (dpm.isLockTaskPermitted(packageName)) {
            try {
                startLockTask()
            } catch (_: Exception) {
            }
        }
    }

    private fun stopLockTaskSafely() {
        try {
            stopLockTask()
        } catch (_: Exception) {
        }
    }
}

private data class AllowedAppItem(
    val packageName: String,
    val label: String,
    val iconBitmap: Bitmap
)

@Composable
private fun LockScreenContent(
    lockReason: String,
    allowedPackages: List<String>,
    repository: FirebaseRepository,
    localStorage: LocalStorage
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Живые часы
    var currentTime by remember { mutableStateOf("") }
    var currentDate by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val dateFmt = SimpleDateFormat("EEEE, d MMMM", Locale("ru"))
        while (true) {
            val now = Date()
            currentTime = timeFmt.format(now)
            currentDate = dateFmt.format(now).replaceFirstChar { it.uppercase() }
            delay(1_000L)
        }
    }

    // Фонарик
    val cameraManager = remember { context.getSystemService(Context.CAMERA_SERVICE) as CameraManager }
    val torchCameraId = remember { findBackFlashCameraId(cameraManager) }
    var isTorchOn by remember { mutableStateOf(false) }

    DisposableEffect(torchCameraId) {
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                if (cameraId == torchCameraId) isTorchOn = enabled
            }
        }
        cameraManager.registerTorchCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { cameraManager.unregisterTorchCallback(callback) }
    }

    // Режим звука
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val notificationManager = remember {
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }
    var ringerMode by remember { mutableIntStateOf(audioManager.ringerMode) }

    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                ringerMode = audioManager.ringerMode
            }
        }
        context.registerReceiver(receiver, IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION))
        onDispose { context.unregisterReceiver(receiver) }
    }

    // Мобильный интернет
    var isMobileDataOn by remember { mutableStateOf(isMobileDataEnabled(context)) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    // Разрешённые приложения с иконками
    val launchableAllowed = remember(allowedPackages) {
        val pm = context.packageManager
        allowedPackages.distinct().mapNotNull { pkg ->
            val launchIntent = pm.getLaunchIntentForPackage(pkg) ?: return@mapNotNull null
            if (launchIntent.component == null) return@mapNotNull null
            try {
                val appInfo = pm.getApplicationInfo(pkg, 0)
                val label = pm.getApplicationLabel(appInfo).toString()
                val bitmap = pm.getApplicationIcon(appInfo).toBitmap(width = 128, height = 128)
                AllowedAppItem(pkg, label, bitmap)
            } catch (_: Exception) {
                null
            }
        }
    }

    var isSendingRequest by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(50)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = lockReason,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            Text(
                text = currentTime,
                fontSize = 72.sp,
                fontWeight = FontWeight.Light,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = currentDate,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(24.dp))

            // 3 быстрые плитки: Фонарик, Звук, Мобильный интернет
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickControlTile(
                    icon = if (isTorchOn) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                    label = if (isTorchOn) "Фонарь вкл" else "Фонарик",
                    active = isTorchOn,
                    enabled = torchCameraId != null,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        torchCameraId?.let { id ->
                            try {
                                cameraManager.setTorchMode(id, !isTorchOn)
                            } catch (_: Exception) {
                            }
                        }
                    }
                )

                val (soundIcon, soundLabel) = when (ringerMode) {
                    AudioManager.RINGER_MODE_VIBRATE -> Icons.Rounded.Vibration to "Вибро"
                    AudioManager.RINGER_MODE_SILENT -> Icons.Rounded.VolumeOff to "Без звука"
                    else -> Icons.Rounded.VolumeUp to "Звонок"
                }
                QuickControlTile(
                    icon = soundIcon,
                    label = soundLabel,
                    active = ringerMode == AudioManager.RINGER_MODE_NORMAL,
                    enabled = true,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val nextMode = when (ringerMode) {
                            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
                            AudioManager.RINGER_MODE_VIBRATE -> {
                                if (notificationManager.isNotificationPolicyAccessGranted) {
                                    AudioManager.RINGER_MODE_SILENT
                                } else {
                                    AudioManager.RINGER_MODE_NORMAL
                                }
                            }
                            else -> AudioManager.RINGER_MODE_NORMAL
                        }
                        try {
                            audioManager.ringerMode = nextMode
                            ringerMode = audioManager.ringerMode
                        } catch (_: SecurityException) {
                            audioManager.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                            ringerMode = audioManager.ringerMode
                        }
                    }
                )

                QuickControlTile(
                    icon = if (isMobileDataOn) Icons.Rounded.SignalCellularAlt else Icons.Rounded.SignalCellularOff,
                    label = if (isMobileDataOn) "Моб. сеть" else "Сеть выкл",
                    active = isMobileDataOn,
                    enabled = true,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val (expected, errorMsg) = toggleMobileData(context)
                        isMobileDataOn = expected
                        statusNotice = errorMsg
                        if (errorMsg == null) {
                            scope.launch {
                                delay(400L)
                                val actual = isMobileDataEnabled(context)
                                isMobileDataOn = actual
                                if (actual != expected) {
                                    statusNotice = "Прошивка заблокировала смену моб. сети"
                                }
                            }
                        }
                    }
                )
            }

            Spacer(Modifier.height(14.dp))

            Button(
                enabled = !isSendingRequest,
                onClick = {
                    val familyId = localStorage.getFamilyId() ?: return@Button
                    isSendingRequest = true
                    scope.launch {
                        repository.createUnlockRequest(
                            familyId = familyId,
                            type = RequestType.EXTRA_TIME,
                            targetLabel = "Дополнительное время (+15 мин)"
                        ).onSuccess {
                            statusNotice = "Запрос отправлен родителю. Ожидайте ответа."
                        }.onFailure {
                            statusNotice = "Нет сети. Попробуйте позже."
                        }
                        isSendingRequest = false
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) {
                Icon(Icons.Rounded.HelpOutline, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Спросить у родителя (+15 мин)")
            }

            statusNotice?.let { msg ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(22.dp))

            Text(
                text = "Разрешённые приложения",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))

            if (launchableAllowed.isEmpty()) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        "Нет разрешённых приложений",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    items(launchableAllowed, key = { it.packageName }) { app ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    context.packageManager
                                        .getLaunchIntentForPackage(app.packageName)
                                        ?.let { launchIntent ->
                                            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            MonitorStateHolder.update {
                                                it.copy(
                                                    currentForegroundPackage = app.packageName,
                                                    lastAllowedAppLaunchAt = System.currentTimeMillis()
                                                )
                                            }
                                            context.startActivity(launchIntent)
                                        }
                                }
                                .padding(8.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 2.dp,
                                modifier = Modifier.size(60.dp)
                            ) {
                                Image(
                                    bitmap = app.iconBitmap.asImageBitmap(),
                                    contentDescription = app.label,
                                    modifier = Modifier.fillMaxSize().padding(10.dp)
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickControlTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val containerColor = if (active) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val contentColor = if (active) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        onClick = onClick,
        enabled = enabled,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = label, tint = contentColor, modifier = Modifier.size(24.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun findBackFlashCameraId(cameraManager: CameraManager): String? {
    return try {
        cameraManager.cameraIdList.firstOrNull { id ->
            val chars = cameraManager.getCameraCharacteristics(id)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
            hasFlash && lensFacing == CameraCharacteristics.LENS_FACING_BACK
        } ?: cameraManager.cameraIdList.firstOrNull { id ->
            cameraManager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    } catch (_: Exception) {
        null
    }
}

private fun isMobileDataEnabled(context: Context): Boolean {
    return try {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_NETWORK_STATE) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            tm.isDataEnabled
        } else {
            Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1
        }
    } catch (_: Exception) {
        Settings.Global.getInt(context.contentResolver, "mobile_data", 0) == 1
    }
}

private fun toggleMobileData(context: Context): Pair<Boolean, String?> {
    val hasWriteSecure = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.WRITE_SECURE_SETTINGS
    ) == PackageManager.PERMISSION_GRANTED

    if (!hasWriteSecure) {
        return isMobileDataEnabled(context) to "Нужно право WRITE_SECURE_SETTINGS (ADB)"
    }

    val current = isMobileDataEnabled(context)
    val nextValue = if (current) 0 else 1

    return try {
        Settings.Global.putInt(context.contentResolver, "mobile_data", nextValue)
        val subId = SubscriptionManager.getDefaultDataSubscriptionId()
        if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            Settings.Global.putInt(context.contentResolver, "mobile_data$subId", nextValue)
        }
        (nextValue == 1) to null
    } catch (_: SecurityException) {
        current to "Система запретила смену моб. сети"
    }
}