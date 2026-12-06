package com.darmon.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
            title = { Text("Аккаунт ва ҳамаи маълумот нест карда шавад?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Аккаунти шумо, кормандон, анбор, чекҳо, баргардониҳо ва тамоми таърих " +
                            "аз сервер тамоман нест карда мешаванд.",
                    )
                    Text(
                        "Барқарор кардани ҳисотҳои давраҳои гузашта имконнопазир мешавад. Нусхаи эҳтиётӣ " +
                            "дар сервер боқӣ намемонад.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AccentRed,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "Барои тасдиқ номи ташкилотро ворид кунед:",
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
                        label = { Text("Номи ташкилот") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { state.deleteMyAccount(typedOrg) { confirmDelete = false } },
                    enabled = matches && !state.busy,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentRed),
                ) { Text("Тамоман нест кардан") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }, enabled = !state.busy) { Text("Бекор кардан") }
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionCard(title = "Аккаунт") {
            InfoRow("Корманд", session.staff.fullName)
            InfoRow("Вазифа", roleTitle(session.staff.role))
            InfoRow("Ташкилот", session.org.ifBlank { "—" })
            InfoRow("Филиал", session.pharmacies.firstOrNull { it.id == state.pharmacyId }?.name ?: "—")
        }

        SectionCard(title = "Намоиш ва пайвастшавӣ") {
            Text(
                "Интерфейсро барои кори рӯзона ё шабона интихоб кунед. Интихоб дар ин компьютер нигоҳ дошта мешавад.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { if (state.themeMode != ThemeMode.LIGHT) state.toggleTheme() },
                    enabled = state.themeMode != ThemeMode.LIGHT,
                ) { Text("Режими рӯз") }
                OutlinedButton(
                    onClick = { if (state.themeMode != ThemeMode.DARK) state.toggleTheme() },
                    enabled = state.themeMode != ThemeMode.DARK,
                ) { Text("Режими шаб") }
            }
            InfoRow(
                "Источник данных",
                if (state.dataSource == com.darmon.desktop.DataSource.CLOUDFLARE) {
                    "Cloudflare gateway · кэш 15 сек"
                } else {
                    "Supabase direct · резервный канал"
                },
            )
        }

        SectionCard(title = "Нест кардани аккаунт") {
            Text(
                "Нест кардани аккаунт ташкилотро пурра нест мекунад: анбор, чекҳо, баргардониҳо, кормандон " +
                    "ва ҳамаи ҳисобҳои корбарӣ. Ин амал бозгашт надорад.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Ҳисотҳои давраҳои гузашта дастнорас мешаванд: чекҳо дигар нахоҳанд буд.",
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
            ) { Text("Нест кардани аккаунт") }
            if (!isDirector) {
                Text(
                    "Ташкилотро танҳо директор (соҳиб) нест карда метавонад.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionCard(title = "Дар бораи барнома") {
            InfoRow("Нусха", "1.0.x (нусхаи компютерӣ барои директор)")
            InfoRow("Платформа", "Windows 10 / 11, 64-бит")
            Text(
                "Windows 7 ва 8.1 бо ин нусха дастгирӣ намешаванд: нусхаҳои муосири " +
                    "Java ва Compose Desktop Windows 10 ё навтарро талаб мекунанд.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { state.refresh() }, enabled = !state.busy) {
                    Text("Навсозии маълумот")
                }
                OutlinedButton(
                    onClick = { state.signOut() },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentRed),
                ) { Text("Аз аккаунт баромадан") }
            }
        }
    }
}
