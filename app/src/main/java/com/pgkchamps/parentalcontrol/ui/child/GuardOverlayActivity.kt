package com.pgkchamps.parentalcontrol.ui.child

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pgkchamps.parentalcontrol.admin.DevicePolicyHelper
import com.pgkchamps.parentalcontrol.data.firebase.FirebaseRepository
import com.pgkchamps.parentalcontrol.data.model.RequestStatus
import com.pgkchamps.parentalcontrol.data.model.RequestType
import com.pgkchamps.parentalcontrol.data.security.LocalStorage
import com.pgkchamps.parentalcontrol.monitor.MonitorContract
import com.pgkchamps.parentalcontrol.ui.theme.DangerRed
import com.pgkchamps.parentalcontrol.ui.theme.ParentalControlTheme
import com.pgkchamps.parentalcontrol.ui.theme.SuccessGreen
import com.pgkchamps.parentalcontrol.ui.theme.ThemePreferences
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

class GuardOverlayActivity : ComponentActivity() {

    private lateinit var localStorage: LocalStorage
    private lateinit var repository: FirebaseRepository
    private lateinit var policyHelper: DevicePolicyHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        localStorage = LocalStorage(this)
        repository = FirebaseRepository(localStorage)
        policyHelper = DevicePolicyHelper(this)

        val targetPackage = intent.getStringExtra(MonitorContract.EXTRA_TARGET_PACKAGE) ?: ""
        val targetLabel = intent.getStringExtra(MonitorContract.EXTRA_TARGET_LABEL) ?: "Приложение"
        val isSettingsGuard = intent.getBooleanExtra(MonitorContract.EXTRA_IS_SETTINGS_GUARD, false)
        val isInstallGuard = intent.getBooleanExtra(MonitorContract.EXTRA_IS_INSTALL_GUARD, false)

        setContent {
            val isDark = remember { ThemePreferences.isDarkTheme(this) }

            BackHandler(enabled = true) {
                goHomeAndFinish()
            }

            ParentalControlTheme(darkTheme = isDark) {
                GuardOverlayContent(
                    targetPackage = targetPackage,
                    targetLabel = targetLabel,
                    isSettingsGuard = isSettingsGuard,
                    isInstallGuard = isInstallGuard,
                    localStorage = localStorage,
                    repository = repository,
                    onSettingsOneTimeGranted = {
                        localStorage.setOneTimeSettingsAccess(true)
                        launchTargetPackage(targetPackage)
                        finish()
                    },
                    onTimedAccessGranted = { grantMinutes ->
                        if (targetPackage.isNotBlank()) {
                            localStorage.grantTemporaryAccess(targetPackage, grantMinutes)
                            launchTargetPackage(targetPackage)
                        }
                        finish()
                    },
                    onInstallSessionGranted = { minutes ->
                        localStorage.grantInstallSession(minutes)
                        policyHelper.setInstallSessionRestrictionsEnabled(true)
                        if (targetPackage == MonitorContract.PLAY_STORE_PACKAGE) {
                            launchTargetPackage(targetPackage)
                        }
                        finish()
                    },
                    onDismissToHome = { goHomeAndFinish() }
                )
            }
        }
    }

    private fun launchTargetPackage(pkg: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
            ?: Intent(Settings.ACTION_SETTINGS).takeIf { pkg == LocalStorage.SETTINGS_PACKAGE }
        launchIntent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let {
            try {
                startActivity(it)
            } catch (_: Exception) {
            }
        }
    }

    private fun goHomeAndFinish() {
        val home = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(home)
        finish()
    }
}

@Composable
private fun GuardOverlayContent(
    targetPackage: String,
    targetLabel: String,
    isSettingsGuard: Boolean,
    isInstallGuard: Boolean,
    localStorage: LocalStorage,
    repository: FirebaseRepository,
    onSettingsOneTimeGranted: () -> Unit,
    onTimedAccessGranted: (Int) -> Unit,
    onInstallSessionGranted: (Int) -> Unit,
    onDismissToHome: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var pinInput by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var activeRequestId by remember { mutableStateOf<String?>(null) }
    var requestStatusText by remember { mutableStateOf<String?>(null) }
    var requestApproved by remember { mutableStateOf(false) }

    val supportsPinEntry = isSettingsGuard || isInstallGuard

    LaunchedEffect(activeRequestId) {
        val reqId = activeRequestId ?: return@LaunchedEffect
        val familyId = localStorage.getFamilyId() ?: return@LaunchedEffect
        repository.observeRequests(familyId)
            .catch { }
            .collect { requests ->
                val match = requests.firstOrNull { it.id == reqId } ?: return@collect
                when (match.statusEnum()) {
                    RequestStatus.APPROVED -> {
                        requestApproved = true
                        requestStatusText = "Родитель разрешил доступ на ${match.grantMinutes} мин"
                        when {
                            isInstallGuard -> onInstallSessionGranted(match.grantMinutes.coerceAtLeast(15))
                            isSettingsGuard -> onTimedAccessGranted(match.grantMinutes)
                            else -> onTimedAccessGranted(match.grantMinutes)
                        }
                    }
                    RequestStatus.REJECTED -> {
                        requestStatusText = "Родитель отклонил запрос"
                    }
                    RequestStatus.PENDING -> {
                        requestStatusText = "Ожидаем ответа от родителя..."
                    }
                }
            }
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(24.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = when {
                            requestApproved -> Icons.Rounded.CheckCircle
                            isInstallGuard -> Icons.Rounded.Download
                            isSettingsGuard -> Icons.Rounded.Lock
                            else -> Icons.Rounded.Block
                        },
                        contentDescription = null,
                        tint = when {
                            requestApproved -> SuccessGreen
                            supportsPinEntry -> MaterialTheme.colorScheme.primary
                            else -> DangerRed
                        },
                        modifier = Modifier.size(56.dp)
                    )

                    Text(
                        text = when {
                            isInstallGuard -> "Установка приложения"
                            isSettingsGuard -> "Доступ защищён"
                            else -> "Заблокировано родителем"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )

                    Text(
                        text = targetLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )

                    if (supportsPinEntry) {
                        Text(
                            text = if (isInstallGuard) {
                                "Установка новых программ и APK требует разрешения. Введите PIN-код родителя или отправьте запрос (даёт 15 минут)."
                            } else {
                                "Для открытия системных настроек введите PIN-код родителя или отправьте запрос."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )

                        OutlinedTextField(
                            value = pinInput,
                            onValueChange = {
                                if (it.length <= 6 && it.all(Char::isDigit)) {
                                    pinInput = it
                                    pinError = null
                                }
                            },
                            label = { Text("PIN-код родителя (4–6 цифр)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            isError = pinError != null,
                            supportingText = pinError?.let { { Text(it, color = DangerRed) } },
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (isSettingsGuard) {
                            // Главная кнопка: одноразовый доступ до выхода из Настроек
                            Button(
                                onClick = {
                                    if (localStorage.verifyPinLocally(pinInput)) {
                                        onSettingsOneTimeGranted()
                                    } else {
                                        pinError = "Неверный PIN-код"
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text("Разрешить")
                            }

                            // Второстепенная кнопка: доступ на 5 минут
                            OutlinedButton(
                                onClick = {
                                    if (localStorage.verifyPinLocally(pinInput)) {
                                        onTimedAccessGranted(5)
                                    } else {
                                        pinError = "Неверный PIN-код"
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text("Разрешить на 5 минут")
                            }
                        } else {
                            // Режим установки нового приложения (15 мин)
                            Button(
                                onClick = {
                                    if (localStorage.verifyPinLocally(pinInput)) {
                                        onInstallSessionGranted(15)
                                    } else {
                                        pinError = "Неверный PIN-код"
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text("Разрешить установку (15 мин)")
                            }
                        }

                        HorizontalDivider()
                    }

                    OutlinedButton(
                        enabled = activeRequestId == null,
                        onClick = {
                            val familyId = localStorage.getFamilyId() ?: return@OutlinedButton
                            scope.launch {
                                val type = when {
                                    isInstallGuard -> RequestType.INSTALL_ACCESS
                                    isSettingsGuard -> RequestType.SETTINGS_ACCESS
                                    else -> RequestType.APP_ACCESS
                                }
                                repository.createUnlockRequest(
                                    familyId = familyId,
                                    type = type,
                                    targetPackage = targetPackage,
                                    targetLabel = targetLabel
                                ).onSuccess { reqId ->
                                    activeRequestId = reqId
                                    requestStatusText = "Запрос отправлен родителю..."
                                }.onFailure {
                                    requestStatusText = "Ошибка отправки запроса (нет сети)"
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Icon(Icons.Rounded.HelpOutline, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Спросить у родителя")
                    }

                    requestStatusText?.let { status ->
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (requestApproved) SuccessGreen else MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center
                        )
                    }

                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = onDismissToHome) {
                        Text("Вернуться на главный экран")
                    }
                }
            }
        }
    }
}