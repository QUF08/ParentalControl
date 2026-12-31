package com.pgkchamps.parentalcontrol.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.pgkchamps.parentalcontrol.data.security.LocalStorage
import com.pgkchamps.parentalcontrol.ui.theme.DangerRed

@Composable
fun PinConfirmDialog(
    title: String,
    subtitle: String,
    confirmText: String = "Подтвердить",
    isDestructive: Boolean = false,
    errorText: String? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val displayError = errorText ?: localError

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = pin,
                    onValueChange = { input ->
                        if (input.length <= 6 && input.all { it.isDigit() }) {
                            pin = input
                            localError = null
                        }
                    },
                    label = { Text("PIN-код (4–6 цифр)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    isError = displayError != null,
                    supportingText = displayError?.let { { Text(it, color = DangerRed) } },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!LocalStorage.isValidPinFormat(pin)) {
                        localError = "Введите от 4 до 6 цифр"
                    } else {
                        onConfirm(pin)
                    }
                },
                colors = if (isDestructive) {
                    ButtonDefaults.buttonColors(containerColor = DangerRed)
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}

@Composable
fun ChangePinDialog(
    isLoading: Boolean,
    errorText: String?,
    onDismiss: () -> Unit,
    onSubmit: (oldPin: String, newPin: String) -> Unit
) {
    var oldPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val shownError = errorText ?: localError

    AlertDialog(
        onDismissRequest = { if (!isLoading) onDismiss() },
        title = { Text("Смена PIN-кода") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Новый PIN-код мгновенно обновится на телефоне ребёнка, а старый перестанет работать.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = oldPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { oldPin = it; localError = null } },
                    label = { Text("Текущий PIN-код") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { newPin = it; localError = null } },
                    label = { Text("Новый PIN-код (4–6 цифр)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) { confirmPin = it; localError = null } },
                    label = { Text("Повторите новый PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                if (shownError != null) {
                    Text(shownError, color = DangerRed, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isLoading,
                onClick = {
                    when {
                        !LocalStorage.isValidPinFormat(oldPin) -> localError = "Введите корректный текущий PIN"
                        !LocalStorage.isValidPinFormat(newPin) -> localError = "Новый PIN должен быть от 4 до 6 цифр"
                        newPin != confirmPin -> localError = "Новые PIN-коды не совпадают"
                        oldPin == newPin -> localError = "Новый PIN должен отличаться от старого"
                        else -> onSubmit(oldPin, newPin)
                    }
                }
            ) {
                Text(if (isLoading) "Сохранение..." else "Изменить PIN")
            }
        },
        dismissButton = {
            TextButton(enabled = !isLoading, onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}

@Composable
fun UnsavedChangesDialog(
    onStay: () -> Unit,
    onDiscardAndExit: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text("Несохранённые изменения") },
        text = {
            Text("Вы изменили настройки контроля, но ещё не нажали «Сохранить изменения». Если выйти сейчас, изменения будут потеряны.")
        },
        confirmButton = {
            TextButton(onClick = onDiscardAndExit) {
                Text("Выйти без сохранения", color = DangerRed)
            }
        },
        dismissButton = {
            Button(onClick = onStay) {
                Text("Остаться")
            }
        }
    )
}