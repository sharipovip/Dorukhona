package com.darmon.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.desktop.AppState
import com.darmon.desktop.model.StaffRow

@Composable
fun StaffScreen(state: AppState) {
    val me = state.session?.staff
    val isDirector = me?.role.equals("director", ignoreCase = true)
    var pendingDelete by remember { mutableStateOf<StaffRow?>(null) }

    pendingDelete?.let { member ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить сотрудника?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${member.fullName} и все его данные — чеки, возвраты, смены — " +
                            "будут удалены с сервера полностью.",
                    )
                    Text(
                        "Отчёты за прошлые периоды станут меньше: этих чеков в них больше не будет. " +
                            "Восстановить нельзя.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AccentRed,
                        fontWeight = FontWeight.Medium,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val target = member
                        pendingDelete = null
                        state.deleteStaff(target)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentRed),
                ) { Text("Удалить навсегда") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Отмена") }
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            KpiCard(
                title = "Сотрудников",
                value = "${state.staff.size}",
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Активных",
                value = "${state.staff.count { it.isActive }}",
                modifier = Modifier.weight(1f),
            )
            KpiCard(
                title = "Руководителей",
                value = "${state.staff.count { it.role == "director" || it.role == "manager" }}",
                modifier = Modifier.weight(1f),
            )
        }

        SectionCard(title = "Сотрудники организации") {
            if (state.staff.isEmpty()) {
                EmptyHint("Список пуст")
            } else {
                LazyColumn(Modifier.height(440.dp)) {
                    items(state.staff) { member ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    member.fullName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Badge(roleTitle(member.role), BrandGreenLight, BrandGreenDark)
                                    if (!member.isActive) {
                                        Badge("отключён", androidx.compose.ui.graphics.Color(0xFFFEE2E2), AccentRed)
                                    }
                                }
                            }
                            // Удалять может только директор и не себя.
                            val canDelete = isDirector && member.id != me?.id &&
                                !member.role.equals("director", ignoreCase = true)
                            TextButton(
                                onClick = { pendingDelete = member },
                                enabled = canDelete,
                            ) {
                                Text(
                                    "Удалить",
                                    color = if (canDelete) AccentRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                    }
                }
                if (!isDirector) {
                    Text(
                        "Удаление сотрудников доступно директору. Владелец организации может удалить " +
                            "только свой аккаунт целиком — в разделе «Настройки».",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
