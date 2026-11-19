package com.darmon.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.desktop.AppState

@Composable
fun SettingsScreen(state: AppState) {
    val session = state.session ?: return
    val isDirector = session.staff.role.equals("director", ignoreCase = true)
    var confirmDelete by remember { mutableStateOf(false) }
    var typedOrg by remember { mutableStateOf("") }

    if (confirmDelete) {
        val matches = typedOrg.trim().equals(session.org.trim(), ignoreCase = true)
        AlertDialog(
            onDismissRequest = { if (!state.busy) confirmDelete = false },
            title = { Text("Удалить аккаунт и все данные?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Ваш аккаунт, сотрудники, склад, чеки, возвраты и вся история будут " +
                            "удалены с сервера полностью.",
                    )
                    Text(
                        "Отчёты за прошлые периоды восстановить будет невозможно. Резервной копии " +
                            "на сервере не остаётся.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AccentRed,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "Для подтверждения введите название организации:",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        session.org.ifBlank { "—" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    OutlinedTextField(
                        value = typedOrg,
                        onValueChange = { typedOrg = it },
                        singleLine = true,
                        enabled = !state.busy,
                        label = { Text("Название организации") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { state.deleteMyAccount(typedOrg) { confirmDelete = false } },
                    enabled = matches && !state.busy,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentRed),
                ) { Text("Удалить навсегда") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }, enabled = !state.busy) { Text("Отмена") }
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionCard(title = "Аккаунт") {
            InfoRow("Сотрудник", session.staff.fullName)
            InfoRow("Роль", roleTitle(session.staff.role))
            InfoRow("Организация", session.org.ifBlank { "—" })
            InfoRow("Филиал", session.pharmacies.firstOrNull { it.id == state.pharmacyId }?.name ?: "—")
        }

        SectionCard(title = "Сервер") {
            InfoRow("Адрес", state.config.baseUrl)
            InfoRow("Хранилище настроек", "%APPDATA%\\Dorukhona\\config.properties")
            Spacer(Modifier.width(2.dp))
            OutlinedButton(
                onClick = { state.openServerSettings() },
                shape = RoundedCornerShape(12.dp),
            ) { Text("Изменить адрес сервера") }
        }

        SectionCard(title = "Удаление аккаунта") {
            Text(
                "Удаление аккаунта стирает организацию целиком: склад, чеки, возвраты, сотрудников " +
                    "и все учётные записи. Действие необратимо.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Отчёты за прошлые периоды станут недоступны: чеков больше не будет.",
                style = MaterialTheme.typography.bodySmall,
                color = AccentRed,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.width(2.dp))
            OutlinedButton(
                onClick = {
                    typedOrg = ""
                    confirmDelete = true
                },
                enabled = isDirector && !state.busy,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentRed),
            ) { Text("Удалить аккаунт") }
            if (!isDirector) {
                Text(
                    "Удалить организацию может только директор (владелец).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionCard(title = "О программе") {
            InfoRow("Версия", "1.0.x (ПК-версия для директора)")
            InfoRow("Платформа", "Windows 10 / 11, 64-бит")
            Text(
                "Windows 7 и 8.1 этой сборкой не поддерживаются: современные версии " +
                    "Java и Compose Desktop требуют Windows 10 или новее.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { state.refresh() }, enabled = !state.busy) {
                    Text("Обновить данные")
                }
                OutlinedButton(
                    onClick = { state.signOut() },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentRed),
                ) { Text("Выйти из аккаунта") }
            }
        }
    }
}
