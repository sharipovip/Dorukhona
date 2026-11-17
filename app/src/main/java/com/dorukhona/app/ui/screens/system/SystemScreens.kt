package com.dorukhona.app.ui.screens.system

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dorukhona.app.ui.components.DorukhonaTopBar
import com.dorukhona.app.ui.components.EmptyState
import com.dorukhona.app.ui.components.LanguageToggle
import com.dorukhona.app.ui.components.SectionTitle
import com.dorukhona.app.ui.components.StatCard
import com.dorukhona.app.ui.components.tr
import com.dorukhona.app.ui.viewmodel.AppViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun money(v: Double) = String.format("%.2f", v)
private fun dateTime(ms: Long) = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(ms))

@Composable
fun SalesHistoryScreen(vm: AppViewModel) {
    val lang = vm.language
    var detailId by remember { mutableStateOf<Int?>(null) }
    val sales = vm.sales

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "history"))
        LazyColumn(Modifier.padding(16.dp)) {
            if (sales.isEmpty()) item { EmptyState(tr(lang, "empty_list")) }
            items(sales) { sale ->
                val cashierName = vm.staff.firstOrNull { it.id == sale.cashierId }?.fullName ?: "${sale.cashierId}"
                Card(Modifier.fillMaxWidth().clickable { detailId = sale.id }.padding(vertical = 4.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("№ ${sale.id} • ${dateTime(sale.createdAt)}", fontWeight = FontWeight.Bold)
                            Text("${tr(lang, "by_cashier")}: $cashierName", fontSize = 12.sp, color = Color.Gray)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${money(sale.totalAmount)} c.", fontWeight = FontWeight.Bold)
                            Surface(
                                color = if (sale.syncStatus == "SYNCED") Color(0xFFE8F5E9) else Color(0xFFFFF3E0),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(if (sale.syncStatus == "SYNCED") "✓ sync" else "⏳ pending", fontSize = 11.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    detailId?.let { id ->
        val sale = sales.firstOrNull { it.id == id }
        var items by remember { mutableStateOf<List<com.dorukhona.app.domain.SaleItemEntity>>(emptyList()) }
        androidx.compose.runtime.LaunchedEffect(id) {
            items = vm.saleItems(id)
        }
        AlertDialog(
            onDismissRequest = { detailId = null },
            title = { Text("№ $id • ${money(sale?.totalAmount ?: 0.0)} c.") },
            text = {
                Column {
                    items.forEach { item ->
                        val med = vm.medicines.firstOrNull { it.id == item.medicineId }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${med?.let { vm.medName(it) } ?: item.medicineId} × ${item.quantity}")
                            Text(money(item.priceAtSale * item.quantity))
                        }
                    }
                    if (items.isEmpty()) Text("...", color = Color.Gray)
                }
            },
            confirmButton = { TextButton(onClick = { detailId = null }) { Text("OK") } }
        )
    }
}

@Composable
fun SyncScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    var justSynced by remember { mutableStateOf(false) }
    val pending = vm.pendingSync.size

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "sync"), onBack = onBack)
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEFFAF9))) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Sync, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.padding(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (vm.isOnline) tr(lang, "online") else tr(lang, "offline"), fontWeight = FontWeight.Bold)
                        Text(if (lang.name == "TG") "Фурӯшҳо дар SQLite нигоҳ дошта мешаванд ва ҳангоми пайваст синхрон мешаванд" else "Продажи сохраняются в SQLite и синхронизируются при появлении сети", fontSize = 12.sp, color = Color.Gray)
                    }
                    Switch(checked = vm.isOnline, onCheckedChange = { vm.isOnline = it })
                }
            }
            StatCard(tr(lang, "pending"), "$pending", Modifier.fillMaxWidth())
            if (justSynced) {
                Text(if (lang.name == "TG") "Ҳама маълумот синхрон шуд ✓" else "Все данные синхронизированы ✓", color = Color(0xFF2FA84F), fontWeight = FontWeight.Bold)
            }
            Button(onClick = { vm.syncNow(); justSynced = true }, modifier = Modifier.fillMaxWidth()) {
                Text(tr(lang, "sync_now"), fontWeight = FontWeight.Bold)
            }
            Text(if (lang.name == "TG") "Бэкенд: Supabase + Cloudflare — баъд аз насб кардани дорухонаҳо пайваст мешавад." else "Бэкенд: Supabase + Cloudflare — подключится при развёртывании.", fontSize = 11.sp, color = Color.Gray)
        }
    }
}

@Composable
fun NotificationsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    val low = vm.lowStock().size
    val expiring = vm.expiringSoon(120).size
    val pending = vm.pendingSync.size

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "notifications"), onBack = onBack)
        LazyColumn(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (low == 0 && expiring == 0 && pending == 0) item { EmptyState(tr(lang, "empty_list")) }
            if (low > 0) item {
                NotifCard(Icons.Default.Warning, Color(0xFFC62828), tr(lang, "low_stock"), "$low ${if (lang.name == "TG") "дору миқдораш кам шудааст" else "лекарств с низким остатком"}")
            }
            if (expiring > 0) item {
                NotifCard(Icons.Default.Alarm, Color(0xFFB26A00), tr(lang, "expiring"), "$expiring ${if (lang.name == "TG") "дору санааш наздик шудааст" else "лекарств со сроком до 120 дней"}")
            }
            if (pending > 0) item {
                NotifCard(Icons.Default.Sync, Color(0xFF0E7C7B), tr(lang, "sync"), "$pending ${if (lang.name == "TG") "амалиёт интизори синхрон аст" else "операций ожидают синхронизации"}")
            }
        }
    }
}

@Composable
private fun NotifCard(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, title: String, body: String) {
    Card(elevation = CardDefaults.cardElevation(2.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint)
            Spacer(Modifier.padding(8.dp))
            Column {
                Text(title, fontWeight = FontWeight.Bold)
                Text(body, fontSize = 13.sp, color = Color.Gray)
            }
        }
    }
}

@Composable
fun SettingsScreen(
    vm: AppViewModel,
    onLogout: () -> Unit,
    onSync: () -> Unit,
    onNotifications: () -> Unit,
    onUpdateDb: () -> Unit
) {
    val lang = vm.language
    val user = vm.currentUser
    var showChangePass by remember { mutableStateOf(false) }
    var passMsg by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "settings"))
        LazyColumn(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                SectionTitle(tr(lang, "profile"))
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(user?.fullName ?: "—", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text("${user?.login ?: ""} • ${user?.role ?: ""}", color = Color.Gray, fontSize = 13.sp)
                    }
                }
            }
            item {
                SectionTitle(tr(lang, "language"))
                LanguageToggle(current = lang, onChange = { vm.setLanguage(it) })
            }
            item {
                SectionTitle(if (lang.name == "TG") "Система" else "Система")
                SettingsRow("🔄", tr(lang, "sync"), onSync)
                SettingsRow("🔔", tr(lang, "notifications"), onNotifications)
                SettingsRow("🗄️", tr(lang, "update_db"), onUpdateDb)
                SettingsRow("🔑", tr(lang, "change_password")) { showChangePass = true }
            }
            passMsg?.let { item { Text(it, color = Color(0xFF2FA84F), fontSize = 12.sp) } }
            item {
                SectionTitle(tr(lang, "about"))
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Dorukhona — Дорухона", fontWeight = FontWeight.Bold)
                        Text("${tr(lang, "version")} 1.0.0", color = Color.Gray, fontSize = 12.sp)
                        Text(if (lang.name == "TG") "Идоракунии дорухона: касса, анбор, ҳисобот" else "Управление аптекой: касса, склад, отчёты", color = Color.Gray, fontSize = 12.sp)
                    }
                }
            }
            item {
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onLogout,
                    modifier = Modifier.fillMaxWidth(),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828))
                ) { Text(tr(lang, "logout"), fontWeight = FontWeight.Bold) }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showChangePass) {
        var oldP by remember { mutableStateOf("") }
        var newP by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showChangePass = false },
            title = { Text(tr(lang, "change_password")) },
            text = {
                Column {
                    OutlinedTextField(oldP, { oldP = it }, label = { Text(tr(lang, "password")) }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(newP, { newP = it }, label = { Text(if (lang.name == "TG") "Пароли нав" else "Новый пароль") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    passMsg = if (lang.name == "TG") "Парол иваз шуд (демо)" else "Пароль изменён (демо)"
                    showChangePass = false
                }) { Text(tr(lang, "save")) }
            },
            dismissButton = { TextButton(onClick = { showChangePass = false }) { Text(tr(lang, "back")) } }
        )
    }
}

@Composable
private fun SettingsRow(emoji: String, label: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(emoji, fontSize = 20.sp)
            Spacer(Modifier.padding(6.dp))
            Text(label, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text("›", color = Color.Gray, fontSize = 20.sp)
        }
    }
}

@Composable
fun UpdateDbScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    var updated by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "update_db"), onBack = onBack)
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.height(64.dp), tint = MaterialTheme.colorScheme.primary)
            Text("${tr(lang, "last_update")}: ${if (updated) java.time.LocalDate.now() else vm.lastDbUpdate}", fontSize = 16.sp)
            Text(if (lang.name == "TG") "Ҳар ҳафта рӯзи душанбе базаи доруҳо худкор навсозӣ мешавад (scripts/weekly_update.py)." else "Каждый понедельник база лекарств обновляется автоматически (scripts/weekly_update.py).", color = Color.Gray, fontSize = 13.sp)
            if (updated) Text(if (lang.name == "TG") "База навсозӣ шуд ✓ (26 дору)" else "База обновлена ✓ (26 лекарств)", color = Color(0xFF2FA84F), fontWeight = FontWeight.Bold)
            Button(onClick = { vm.updateDatabase(); updated = true }, modifier = Modifier.fillMaxWidth()) {
                Text(tr(lang, "update_now"), fontWeight = FontWeight.Bold)
            }
            Text(if (lang.name == "TG") "Манбаъҳо: GR LS (Россия), RxNorm/OpenFDA (ИМА), registry.tj — маълумот бо локализасияи тоҷикӣ/русӣ." else "Источники: ГРЛС (Россия), RxNorm/OpenFDA (США), registry.tj — данные с локализацией TG/RU.", fontSize = 11.sp, color = Color.Gray)
        }
    }
}
