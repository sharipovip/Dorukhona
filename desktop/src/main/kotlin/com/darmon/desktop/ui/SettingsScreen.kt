package com.darmon.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.darmon.desktop.DataSource

@Composable
fun SettingsScreen(state: AppState) {
    val session = state.session ?: return
    val lang = state.lang
    val isDirector = session.staff.role.equals("director", ignoreCase = true)
    var confirmDelete by remember { mutableStateOf(false) }
    var typedOrg by remember { mutableStateOf("") }

    if (confirmDelete) {
        val matches = typedOrg.trim().equals(session.org.trim(), ignoreCase = true)
        AlertDialog(
            onDismissRequest = { if (!state.busy) confirmDelete = false },
            title = { Text(Texts.t(lang, "settings.delete_dialog_title")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(Texts.t(lang, "settings.delete_account_hint"))
                    Text(
                        Texts.t(lang, "settings.delete_account_warning"),
                        style = MaterialTheme.typography.bodySmall,
                        color = AccentRed,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        Texts.t(lang, "settings.org_name") + ":",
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
                        label = { Text(Texts.t(lang, "settings.org_name")) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { state.deleteMyAccount(typedOrg) { confirmDelete = false } },
                    enabled = matches && !state.busy,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentRed),
                ) { Text(Texts.t(lang, "settings.delete_all")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }, enabled = !state.busy) {
                    Text(Texts.t(lang, "settings.cancel"))
                }
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionCard(title = Texts.t(lang, "settings.account")) {
            InfoRow(Texts.t(lang, "settings.employee"), session.staff.fullName)
            InfoRow(Texts.t(lang, "settings.role"), state.roleTitle(session.staff.role))
            InfoRow(Texts.t(lang, "settings.organization"), session.org.ifBlank { "—" })
            InfoRow(
                Texts.t(lang, "settings.branch"),
                session.pharmacies.firstOrNull { it.id == state.pharmacyId }?.name ?: "—",
            )
        }

        SectionCard(title = Texts.t(lang, "settings.interface")) {
            Text(
                Texts.t(lang, "settings.interface_hint"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Язык: то же самое переключение, что в шапке и по Ctrl+L.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { state.chooseLang(Lang.TG) },
                    enabled = lang != Lang.TG,
                ) { Text("Тоҷикӣ") }
                OutlinedButton(
                    onClick = { state.chooseLang(Lang.RU) },
                    enabled = lang != Lang.RU,
                ) { Text("Русский") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { if (state.themeMode != ThemeMode.LIGHT) state.toggleTheme() },
                    enabled = state.themeMode != ThemeMode.LIGHT,
                ) { Text(Texts.t(lang, "app.theme_light")) }
                OutlinedButton(
                    onClick = { if (state.themeMode != ThemeMode.DARK) state.toggleTheme() },
                    enabled = state.themeMode != ThemeMode.DARK,
                ) { Text(Texts.t(lang, "app.theme_dark")) }
            }
            InfoRow(
                Texts.t(lang, "settings.data_source"),
                if (state.dataSource == DataSource.CLOUDFLARE) {
                    Texts.t(lang, "settings.data_cloudflare")
                } else {
                    Texts.t(lang, "settings.data_direct")
                },
            )
            InfoRow(Texts.t(lang, "app.shortcuts"), Texts.t(lang, "app.shortcuts_hint"))
        }

        SectionCard(title = Texts.t(lang, "settings.delete_account")) {
            Text(
                Texts.t(lang, "settings.delete_account_hint"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                Texts.t(lang, "settings.delete_account_warning"),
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
            ) { Text(Texts.t(lang, "settings.delete_account_button")) }
            if (!isDirector) {
                Text(
                    Texts.t(lang, "settings.delete_account_director_only"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        SectionCard(title = Texts.t(lang, "app.about")) {
            InfoRow(Texts.t(lang, "app.version"), com.darmon.desktop.net.AppVersion.label())
            // Проверка обновления: один запрос к публичному version.txt.
            // Никакие данные аптеки при этом не отправляются.
            var updateMessage by remember { mutableStateOf<String?>(null) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        updateMessage = null
                        state.checkForUpdates { text -> updateMessage = text }
                    },
                    enabled = !state.busy,
                ) { Text(Texts.t(lang, "update.check")) }
            }
            updateMessage?.let { text ->
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = AccentBlue,
                )
            }
            InfoRow(Texts.t(lang, "app.platform"), "Windows 8 / 10 / 11 · 64-бит")
            Text(
                Texts.t(lang, "settings.platform_note"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { state.refresh() }, enabled = !state.busy) {
                    Text(Texts.t(lang, "settings.refresh_data"))
                }
                OutlinedButton(
                    onClick = { state.signOut() },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentRed),
                ) { Text(Texts.t(lang, "settings.sign_out")) }
            }
        }
    }
}
