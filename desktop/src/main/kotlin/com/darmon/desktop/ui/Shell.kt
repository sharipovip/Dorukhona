package com.darmon.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.desktop.AppState
import com.darmon.desktop.Stage
import com.darmon.desktop.Tab

/** Корневой экран: переключает «Подключение» → «Вход» → рабочая часть. */
@Composable
fun RootScreen(state: AppState) {
    when (state.stage) {
        Stage.CONNECT -> ConnectScreen(state)
        Stage.LOGIN -> LoginScreen(state)
        Stage.READY -> MainShell(state)
    }
}

@Composable
private fun MainShell(state: AppState) {
    val session = state.session ?: return

    Column(Modifier.fillMaxSize()) {
        // ---------- верхняя полоса ----------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(6.dp).height(22.dp).background(BrandGreen, RoundedCornerShape(3.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.width(240.dp)) {
                Text("ДОРУХОНА", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    session.org.ifBlank { "Кабинет директора" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // выбор филиала
            if (session.pharmacies.size > 1) {
                Text(
                    "Филиал:",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    session.pharmacies.take(4).forEach { pharmacy ->
                        val selected = pharmacy.id == state.pharmacyId
                        TextButton(onClick = { state.selectPharmacy(pharmacy.id) }) {
                            Text(
                                pharmacy.name,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) BrandGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            if (state.busy) {
                CircularProgressIndicator(
                    modifier = Modifier.width(16.dp).height(16.dp),
                    strokeWidth = 2.dp,
                    color = BrandGreen,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                "Обновлено: ${state.sinceLabel}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(10.dp))
            OutlinedButton(onClick = { state.refresh() }, enabled = !state.busy) {
                Text("Обновить", style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    session.staff.fullName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    roleTitle(session.staff.role),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))

        Row(Modifier.fillMaxSize()) {
            // ---------- левое меню ----------
            Column(
                modifier = Modifier
                    .width(196.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(vertical = 12.dp, horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Tab.entries.forEach { tab ->
                    NavItem(
                        title = tab.title,
                        selected = state.tab == tab,
                        onClick = { state.tab = tab },
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { state.signOut() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Выйти", style = MaterialTheme.typography.labelMedium, color = AccentRed)
                }
            }

            VerticalDivider(
                modifier = Modifier.fillMaxHeight().width(1.dp),
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
            )

            // ---------- содержимое ----------
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                state.error?.let { ErrorBanner(it) }
                state.message?.let { SuccessBanner(it) }

                Box(Modifier.fillMaxSize()) {
                    when (state.tab) {
                        Tab.DASHBOARD -> DashboardScreen(state)
                        Tab.SALES -> SalesScreen(state)
                        Tab.STOCK -> StockScreen(state)
                        Tab.STAFF -> StaffScreen(state)
                        Tab.SETTINGS -> SettingsScreen(state)
                    }
                }
            }
        }
    }
}

@Composable
private fun NavItem(title: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) BrandGreenLight else androidx.compose.ui.graphics.Color.Transparent,
                RoundedCornerShape(10.dp),
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
            Text(
                title,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (selected) BrandGreenDark else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

fun roleTitle(role: String): String = when (role.lowercase()) {
    "director" -> "Директор"
    "manager" -> "Заведующий"
    "pharmacist" -> "Фармацевт"
    "cashier" -> "Кассир"
    "accountant" -> "Бухгалтер"
    else -> role
}
