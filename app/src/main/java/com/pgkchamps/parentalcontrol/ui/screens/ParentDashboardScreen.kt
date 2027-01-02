package com.pgkchamps.parentalcontrol.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pgkchamps.parentalcontrol.BuildConfig
import com.pgkchamps.parentalcontrol.data.model.RequestStatus
import com.pgkchamps.parentalcontrol.data.model.RequestType
import com.pgkchamps.parentalcontrol.data.model.UnlockRequest
import com.pgkchamps.parentalcontrol.ui.components.ChangePinDialog
import com.pgkchamps.parentalcontrol.ui.components.PinConfirmDialog
import com.pgkchamps.parentalcontrol.ui.components.UnsavedChangesDialog
import com.pgkchamps.parentalcontrol.ui.theme.DangerRed
import com.pgkchamps.parentalcontrol.ui.theme.SuccessGreen
import com.pgkchamps.parentalcontrol.ui.viewmodel.ParentUiState
import com.pgkchamps.parentalcontrol.ui.viewmodel.ParentViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParentDashboardScreen(
    viewModel: ParentViewModel,
    isDarkTheme: Boolean,
    onToggleTheme: (Boolean) -> Unit,
    onExitSession: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by remember { mutableIntStateOf(0) }

    // Защита от выхода по кнопке "Назад" при наличии несохранённых изменений
    BackHandler(enabled = state.hasUnsavedChanges) {
        viewModel.setDialogVisibility(unsavedExit = true)
    }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Панель Родителя", fontWeight = FontWeight.Bold)
                        val childName = state.familyMeta?.childDeviceModel?.ifBlank { "Ребёнок не привязан" }
                            ?: "Загрузка..."
                        Text(
                            text = childName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { onToggleTheme(!isDarkTheme) }) {
                        Icon(
                            imageVector = if (isDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                            contentDescription = "Сменить тему"
                        )
                    }
                }
            )
        },
        bottomBar = {
            Column {
                AnimatedVisibility(visible = state.hasUnsavedChanges) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        tonalElevation = 4.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Есть несохранённые изменения",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Button(
                                enabled = !state.isSaving,
                                onClick = { viewModel.requestSaveChanges() }
                            ) {
                                Icon(Icons.Rounded.Save, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Сохранить изменения")
                            }
                        }
                    }
                }

                NavigationBar {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Rounded.Home, null) },
                        label = { Text("Обзор") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.Rounded.BarChart, null) },
                        label = { Text("Время") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Rounded.Apps, null) },
                        label = { Text("Приложения") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        icon = { Icon(Icons.Rounded.Settings, null) },
                        label = { Text("Настройки") }
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (selectedTab) {
                0 -> OverviewTab(state = state, viewModel = viewModel)
                1 -> UsageStatsTab(state = state)
                2 -> AppsControlTab(state = state, viewModel = viewModel)
                3 -> ParentSettingsTab(
                    state = state,
                    isDarkTheme = isDarkTheme,
                    onToggleTheme = onToggleTheme,
                    viewModel = viewModel
                )
            }
        }
    }

    // Диалог ввода PIN для подтверждения сохранения настроек
    if (state.showSavePinDialog) {
        PinConfirmDialog(
            title = "Подтвердите сохранение",
            subtitle = "Введите PIN-код родителя для применения новых настроек на устройстве ребёнка.",
            confirmText = if (state.isSaving) "Сохранение..." else "Сохранить",
            errorText = state.pinDialogError,
            onDismiss = { viewModel.setDialogVisibility(savePin = false) },
            onConfirm = { viewModel.confirmSaveWithPin(it) }
        )
    }

    // Диалог смены PIN
    if (state.showChangePinDialog) {
        ChangePinDialog(
            isLoading = state.isPinChanging,
            errorText = state.pinDialogError,
            onDismiss = { viewModel.setDialogVisibility(changePin = false) },
            onSubmit = { oldPin, newPin -> viewModel.changePin(oldPin, newPin) }
        )
    }

    // Диалог полного отключения родительского контроля
    if (state.showReleaseControlDialog) {
        PinConfirmDialog(
            title = "Отключить родительский контроль?",
            subtitle = "Это снимет права Device Owner и все ограничения на телефоне ребёнка. Действие необратимо.",
            confirmText = "Отключить контроль",
            isDestructive = true,
            errorText = state.pinDialogError,
            onDismiss = { viewModel.setDialogVisibility(releaseControl = false) },
            onConfirm = { pin ->
                viewModel.confirmReleaseControl(pin) {
                    viewModel.resetLocalParentSession(onExitSession)
                }
            }
        )
    }

    // Диалог предупреждения о несохранённых изменениях
    if (state.showUnsavedExitDialog) {
        UnsavedChangesDialog(
            onStay = { viewModel.setDialogVisibility(unsavedExit = false) },
            onDiscardAndExit = {
                viewModel.discardDraftChanges()
                onExitSession()
            }
        )
    }
}

@Composable
private fun OverviewTab(state: ParentUiState, viewModel: ParentViewModel) {
    val context = LocalContext.current
    val pendingRequests = state.requests.filter { it.statusEnum() == RequestStatus.PENDING }
    val draft = state.draftSettings
    val totalMinutes = state.totalUsedMinutesToday
    val limitMinutes = draft.dailyLimitMinutes
    val progress = (totalMinutes.toFloat() / limitMinutes.coerceAtLeast(1)).coerceIn(0f, 1f)

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (pendingRequests.isNotEmpty()) {
            item {
                Text(
                    text = "Входящие запросы от ребёнка (${pendingRequests.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            items(pendingRequests, key = { it.id }) { req ->
                RequestCard(
                    request = req,
                    onApprove = { viewModel.resolveRequest(req, true) },
                    onReject = { viewModel.resolveRequest(req, false) }
                )
            }
        }

// Карточка времени и принудительной блокировки
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Экранное время сегодня", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (draft.dailyLimitEnabled) {
                                    "${formatMinutes(totalMinutes)} из ${formatMinutes(limitMinutes)}"
                                } else {
                                    "${formatMinutes(totalMinutes)} (без лимита)"
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (draft.dailyLimitEnabled) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(8.dp)
                        )
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Дневной лимит времени", fontWeight = FontWeight.Medium)
                            Text(
                                if (draft.dailyLimitEnabled) "Телефон заблокируется по истечении лимита"
                                else "Ограничение по времени отключено",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = draft.dailyLimitEnabled,
                            onCheckedChange = { viewModel.setDraftDailyLimitEnabled(it) }
                        )
                    }

                    if (draft.dailyLimitEnabled) {
                        Text(
                            text = "Лимит на день: ${formatMinutes(draft.dailyLimitMinutes)}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Slider(
                            value = draft.dailyLimitMinutes.toFloat(),
                            onValueChange = { viewModel.setDraftDailyLimit((it / 15f).roundToInt() * 15) },
                            valueRange = 15f..720f
                        )
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                imageVector = if (draft.forceLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                contentDescription = null,
                                tint = if (draft.forceLocked) DangerRed else MaterialTheme.colorScheme.primary
                            )
                            Column {
                                Text("Принудительная блокировка", fontWeight = FontWeight.Medium)
                                Text(
                                    if (draft.forceLocked) "Телефон будет заблокирован сразу" else "Обычный режим",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = draft.forceLocked,
                            onCheckedChange = { viewModel.setDraftForceLocked(it) }
                        )
                    }
                }
            }
        }

        // Карточка геолокации
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.LocationOn, null, tint = MaterialTheme.colorScheme.primary)
                        Text("Геолокация ребёнка", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    val loc = state.childLocation
                    if (loc == null) {
                        Text(
                            "Координаты ещё не получены от устройства ребёнка.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            "Координаты: ${"%.5f".format(loc.latitude)}, ${"%.5f".format(loc.longitude)} (±${loc.accuracyMeters.toInt()} м)",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "Обновлено: ${formatTimestamp(loc.updatedAt)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { openCoordinatesOnMap(context, loc.latitude, loc.longitude) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.LocationOn, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Открыть на карте")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RequestCard(
    request: UnlockRequest,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    val typeTitle = when (request.requestTypeEnum()) {
        RequestType.SETTINGS_ACCESS -> "Запрос доступа к Настройкам"
        RequestType.INSTALL_ACCESS -> "Запрос на установку (15 мин): ${request.targetLabel}"
        RequestType.EXTRA_TIME -> "Просьба добавить +15 мин времени"
        RequestType.APP_ACCESS -> "Запрос на запуск: ${request.targetLabel}"
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(typeTitle, fontWeight = FontWeight.Bold)
            Text(
                "Отправлено: ${formatTimestamp(request.createdAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onApprove, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Разрешить")
                }
                OutlinedButton(onClick = onReject, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Close, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Отклонить")
                }
            }
        }
    }
}

@Composable
private fun UsageStatsTab(state: ParentUiState) {
    val maxMillis = state.usageStats.maxOfOrNull { it.totalMillis }?.coerceAtLeast(1L) ?: 1L

    if (state.usageStats.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "Статистика за сегодня пока пуста",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text(
                text = "Всего за сегодня: ${formatMinutes(state.totalUsedMinutesToday)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        items(state.usageStats, key = { it.packageName }) { stat ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(stat.appName, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text(
                            formatMinutes(stat.totalMinutes),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (stat.totalMillis.toFloat() / maxMillis).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AppsControlTab(state: ParentUiState, viewModel: ParentViewModel) {
    var query by remember { mutableStateOf("") }
    val filteredApps = remember(state.installedApps, query) {
        if (query.isBlank()) state.installedApps
        else state.installedApps.filter {
            it.appName.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Поиск приложений ребёнка") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        )

        if (filteredApps.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Список приложений загрузится после синхронизации телефона ребёнка",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredApps, key = { it.packageName }) { app ->
                    val isBlocked = app.packageName in state.draftSettings.blockedPackages
                    val isLockAllowed = app.packageName in state.draftSettings.lockScreenAllowedPackages

                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(app.appName, fontWeight = FontWeight.SemiBold)
                            Text(
                                app.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = isBlocked,
                                    onClick = { viewModel.toggleDraftBlockedApp(app.packageName) },
                                    label = { Text("Заблокировать") }
                                )
                                FilterChip(
                                    selected = isLockAllowed,
                                    onClick = { viewModel.toggleDraftLockScreenAllowed(app.packageName) },
                                    label = { Text("На экране блокировки") }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ParentSettingsTab(
    state: ParentUiState,
    isDarkTheme: Boolean,
    onToggleTheme: (Boolean) -> Unit,
    viewModel: ParentViewModel
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Переключатель темы
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("Тёмная тема оформления", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (isDarkTheme) "Ночное небо (тёмная)" else "Ясное небо + белый (светлая)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = isDarkTheme, onCheckedChange = onToggleTheme)
                }
            }
        }

        // Код семьи и смена PIN
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Безопасность и привязка", fontWeight = FontWeight.SemiBold)
                    state.pairingCode?.let { code ->
                        Text(
                            text = "Код семьи: $code",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    OutlinedButton(
                        onClick = { viewModel.generateNewPairingCode() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Сгенерировать 6-значный код семьи")
                    }
                    Button(
                        onClick = { viewModel.setDialogVisibility(changePin = true) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Key, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Сменить PIN-код")
                    }
                }
            }
        }

        // Обновление через GitHub Releases
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Обновления (GitHub Releases)", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Текущая версия: ${BuildConfig.VERSION_NAME} (код ${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        enabled = !state.isCheckingUpdate,
                        onClick = { viewModel.checkGitHubUpdates() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (state.isCheckingUpdate) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.SystemUpdate, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Проверить обновления на GitHub")
                        }
                    }

                    val release = state.latestRelease
                    if (release != null) {
                        val isNewerForParent = release.versionCode > BuildConfig.VERSION_CODE
                        Text(
                            text = if (isNewerForParent) {
                                "Доступен новый релиз: ${release.tagName}"
                            } else {
                                "Последний релиз на GitHub: ${release.tagName}"
                            },
                            color = if (isNewerForParent) SuccessGreen else MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium
                        )
                        Button(
                            onClick = { viewModel.sendUpdateToChild() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Тихо обновить телефон ребёнка (${release.tagName})")
                        }
                        if (isNewerForParent) {
                            OutlinedButton(
                                onClick = { viewModel.updateThisParentPhone() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Обновить это приложение (Родитель)")
                            }
                        }
                    }
                }
            }
        }

        // Опасная зона: снятие Device Owner
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Отключение защиты", fontWeight = FontWeight.SemiBold, color = DangerRed)
                    Text(
                        "Полностью снимает права Device Owner и удаляет все ограничения на телефоне ребёнка.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = { viewModel.setDialogVisibility(releaseControl = true) },
                        colors = ButtonDefaults.buttonColors(containerColor = DangerRed),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.DeleteForever, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Полностью отключить родительский контроль")
                    }
                }
            }
        }
    }
}

private fun formatMinutes(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return if (h > 0) "$h ч $m мин" else "$m мин"
}

private fun formatTimestamp(ts: Long): String {
    if (ts <= 0L) return "—"
    return SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(ts))
}

private fun openCoordinatesOnMap(context: Context, lat: Double, lon: Double) {
    val geoUri = Uri.parse("geo:$lat,$lon?q=$lat,$lon(Ребёнок)")
    val mapIntent = Intent(Intent.ACTION_VIEW, geoUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(mapIntent)
    } catch (_: ActivityNotFoundException) {
        val webUri = Uri.parse("https://maps.google.com/?q=$lat,$lon")
        context.startActivity(Intent(Intent.ACTION_VIEW, webUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}