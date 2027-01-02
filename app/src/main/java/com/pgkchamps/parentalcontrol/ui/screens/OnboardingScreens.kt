package com.pgkchamps.parentalcontrol.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChildCare
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pgkchamps.parentalcontrol.admin.DevicePolicyHelper
import com.pgkchamps.parentalcontrol.data.firebase.FirebaseRepository
import com.pgkchamps.parentalcontrol.data.security.LocalStorage
import com.pgkchamps.parentalcontrol.monitor.ChildAccessibilityService
import com.pgkchamps.parentalcontrol.monitor.ChildMonitorService
import com.pgkchamps.parentalcontrol.monitor.MonitorStateHolder
import com.pgkchamps.parentalcontrol.monitor.UsageStatsHelper
import com.pgkchamps.parentalcontrol.ui.theme.DangerRed
import com.pgkchamps.parentalcontrol.ui.theme.SuccessGreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoleSelectionScreen(
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onSelectParent: () -> Unit,
    onSelectChild: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("ParentalControl") },
                actions = {
                    IconButton(onClick = onToggleTheme) {
                        Icon(
                            imageVector = if (isDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                            contentDescription = "Переключить тему"
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(72.dp)
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "Выберите роль устройства",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Настройка выполняется один раз при первом запуске.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(32.dp))

            RoleCard(
                title = "Родитель",
                description = "Управление лимитами, статистикой, приложениями и просмотр геолокации",
                icon = { Icon(Icons.Rounded.AdminPanelSettings, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp)) },
                onClick = onSelectParent
            )
            Spacer(Modifier.height(16.dp))
            RoleCard(
                title = "Ребёнок",
                description = "Устройство под защитой (Device Owner, фильтрация 18+, контроль времени)",
                icon = { Icon(Icons.Rounded.ChildCare, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp)) },
                onClick = onSelectChild
            )
        }
    }
}

@Composable
private fun RoleCard(
    title: String,
    description: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            icon()
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParentSetupScreen(
    repository: FirebaseRepository,
    onBack: () -> Unit,
    onSetupCompleted: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var generatedCode by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Настройка телефона Родителя") },
                navigationIcon = {
                    if (generatedCode == null) {
                        TextButton(onClick = onBack) { Text("Назад") }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (generatedCode == null) {
                Text(
                    text = "Создайте единый PIN-код",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Этот 4–6-значный PIN защитит настройки на телефоне ребёнка и подтвердит сохранение изменений у вас.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(24.dp))

                OutlinedTextField(
                    value = pin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { pin = it; error = null } },
                    label = { Text("Придумайте PIN-код (4–6 цифр)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { confirmPin = it; error = null } },
                    label = { Text("Повторите PIN-код") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )

                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                }

                Spacer(Modifier.height(24.dp))
                Button(
                    enabled = !isLoading,
                    onClick = {
                        when {
                            !LocalStorage.isValidPinFormat(pin) -> error = "PIN должен содержать от 4 до 6 цифр"
                            pin != confirmPin -> error = "PIN-коды не совпадают"
                            else -> {
                                isLoading = true
                                scope.launch {
                                    repository.createFamilyWithPin(pin)
                                        .onSuccess { (_, code) ->
                                            isLoading = false
                                            generatedCode = code
                                        }
                                        .onFailure { err ->
                                            isLoading = false
                                            error = err.localizedMessage ?: "Ошибка подключения к Firebase"
                                        }
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Создать семью и получить код")
                    }
                }
            } else {
                Text(
                    text = "Код привязки семьи",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Text(
                        text = generatedCode!!,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 8.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 20.dp)
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "Введите этот 6-значный код на телефоне ребёнка. Код действует 15 минут (новый всегда можно сгенерировать в Настройках).",
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(32.dp))
                Button(
                    onClick = onSetupCompleted,
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    Text("Перейти в панель управления")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChildSetupScreen(
    repository: FirebaseRepository,
    onBack: () -> Unit,
    onPaired: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Привязка телефона Ребёнка") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Назад") } }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Введите 6-значный код семьи",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Код отображается на телефоне родителя при настройке.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(24.dp))

            OutlinedTextField(
                value = code,
                onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { code = it; error = null } },
                label = { Text("Код семьи (6 цифр)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = DangerRed, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(24.dp))

            Button(
                enabled = !isLoading,
                onClick = {
                    if (code.length != 6) {
                        error = "Введите ровно 6 цифр"
                        return@Button
                    }
                    isLoading = true
                    scope.launch {
                        repository.joinFamilyByCode(code)
                            .onSuccess {
                                isLoading = false
                                ChildMonitorService.start(context)
                                onPaired()
                            }
                            .onFailure { err ->
                                isLoading = false
                                error = err.localizedMessage ?: "Ошибка привязки"
                            }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                } else {
                    Text("Привязать устройство")
                }
            }
        }
    }
}

/**
 * Экран состояния защиты на телефоне Ребёнка (без каких-либо кнопок отключения контроля).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChildStatusScreen() {
    val context = LocalContext.current
    val runtimeState by MonitorStateHolder.state.collectAsStateWithLifecycle()
    val policyHelper = remember { DevicePolicyHelper(context) }
    val usageHelper = remember { UsageStatsHelper(context) }

    var refreshTick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        ChildMonitorService.start(context)
        while (true) {
            delay(2_000L)
            refreshTick++
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshTick++ }

    val isDeviceOwner = remember(refreshTick) { policyHelper.isDeviceOwner() }
    val hasUsage = remember(refreshTick) { usageHelper.hasUsageStatsPermission() }
    val hasOverlay = remember(refreshTick) { Settings.canDrawOverlays(context) }
    val hasAccessibility = remember(refreshTick) { isAccessibilityEnabled(context) }
    val hasBatteryIgnored = remember(refreshTick) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }
    val hasLocation = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("ParentalControl — Защита активна") })
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Устройство под родительским контролем",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    val limitText = if (runtimeState.dailyLimitEnabled) {
                        "${runtimeState.usedMinutesToday} из ${runtimeState.totalAllowedMinutesToday} мин"
                    } else {
                        "${runtimeState.usedMinutesToday} мин (без дневного лимита)"
                    }
                    Text(
                        text = "Экранное время сегодня: $limitText",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Сервис мониторинга: ${if (runtimeState.isServiceRunning) "Работает" else "Запуск..."}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            Text(
                text = "Системные разрешения (настраиваются родителем)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            PermissionStatusRow("Права Device Owner (ADB)", isDeviceOwner)
            PermissionStatusRow("Доступ к статистике (UsageStats)", hasUsage) {
                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            PermissionStatusRow("Спец. возможности (Accessibility)", hasAccessibility) {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            PermissionStatusRow("Поверх других окон (Overlay)", hasOverlay) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            }
            PermissionStatusRow("Игнорировать оптимизацию батареи", hasBatteryIgnored) {
                context.startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            }
            PermissionStatusRow("Геолокация и Уведомления", hasLocation) {
                val perms = mutableListOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    perms.add(Manifest.permission.POST_NOTIFICATIONS)
                }
                permLauncher.launch(perms.toTypedArray())
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    title: String,
    granted: Boolean,
    onGrantClick: (() -> Unit)? = null
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                contentDescription = null,
                tint = if (granted) SuccessGreen else DangerRed
            )
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (!granted && onGrantClick != null) {
                OutlinedButton(onClick = onGrantClick) {
                    Text("Выдать")
                }
            }
        }
    }
}

private fun isAccessibilityEnabled(context: Context): Boolean {
    val expected = "${context.packageName}/${ChildAccessibilityService::class.java.name}"
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    return enabled.contains(expected)
}