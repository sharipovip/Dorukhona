package com.dorukhona.app.ui.screens.director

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
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.LocalPharmacy
import androidx.compose.material.icons.filled.PriceChange
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.dorukhona.app.ui.components.SearchField
import com.dorukhona.app.ui.components.SectionTitle
import com.dorukhona.app.ui.components.StatCard
import com.dorukhona.app.ui.components.tr
import com.dorukhona.app.ui.viewmodel.AppViewModel

private fun money(v: Double) = String.format("%.2f", v)

@Composable
fun DashboardScreen(
    vm: AppViewModel,
    onReports: () -> Unit,
    onStaff: () -> Unit,
    onPrices: () -> Unit,
    onPharmacies: () -> Unit
) {
    val lang = vm.language
    val today = vm.revenueToday()
    val week = vm.revenueDays(7)
    val month = vm.revenueDays(30)
    val profit = vm.profitEstimate()
    val count = vm.sales.size

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "dashboard"))
        LazyColumn(Modifier.padding(16.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard(tr(lang, "revenue_today"), "${money(today)} c.", Modifier.weight(1f))
                    StatCard(tr(lang, "revenue_week"), "${money(week)} c.", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatCard(tr(lang, "revenue_month"), "${money(month)} c.", Modifier.weight(1f))
                    StatCard(tr(lang, "profit"), "${money(profit)} c.", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                StatCard(tr(lang, "sales_count"), "$count", Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                SectionTitle(tr(lang, "top_products"))
                vm.topProducts().take(5).forEachIndexed { i, (item, qty) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}.", fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 8.dp))
                        Text(vm.medName(item.medicine), Modifier.weight(1f))
                        Text("$qty", color = Color.Gray)
                    }
                }
                Spacer(Modifier.height(16.dp))
                SectionTitle(tr(lang, "reports"))
                DirectorAction(Icons.Default.Assessment, tr(lang, "reports"), onReports)
                DirectorAction(Icons.Default.Group, tr(lang, "staff"), onStaff)
                DirectorAction(Icons.Default.PriceChange, tr(lang, "prices"), onPrices)
                DirectorAction(Icons.Default.LocalPharmacy, tr(lang, "pharmacies"), onPharmacies)
            }
        }
    }
}

@Composable
private fun DirectorAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(onClick = onClick),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.padding(6.dp))
            Text(label, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun ReportsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    var period by remember { mutableStateOf("today") } // today | week | month
    val revenue = when (period) {
        "today" -> vm.revenueToday()
        "week" -> vm.revenueDays(7)
        else -> vm.revenueDays(30)
    }
    val days = when (period) { "today" -> 1; "week" -> 7; else -> 30 }
    val count = vm.sales.size // demo: overall count
    val avg = if (count > 0) revenue / count else 0.0

    // Demo bar chart: distribution across period buckets
    val buckets = 7
    val perBucket = DoubleArray(buckets) { i ->
        val from = System.currentTimeMillis() - (buckets - i) * 86400_000L
        val to = System.currentTimeMillis() - (buckets - i - 1L) * 86400_000L
        vm.sales.filter { it.createdAt in from until to }.sumOf { it.totalAmount }
    }
    val maxBucket = (perBucket.maxOrNull() ?: 1.0).coerceAtLeast(1.0)

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "reports"), onBack = onBack)
        Column(Modifier.padding(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("today" to tr(lang, "today"), "week" to tr(lang, "week"), "month" to tr(lang, "month")).forEach { (key, label) ->
                    Surface(
                        color = if (period == key) MaterialTheme.colorScheme.primary else Color.LightGray,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.clickable { period = key }
                    ) {
                        Text(" $label ", Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            StatCard(tr(lang, "revenue_today").let { if (period == "today") it else if (period == "week") tr(lang, "revenue_week") else tr(lang, "revenue_month") }, "${money(revenue)} c.", Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard(tr(lang, "sales_count"), "$count", Modifier.weight(1f))
                StatCard(if (lang.name == "TG") "Миёнаи чек" else "Средний чек", "${money(avg)} c.", Modifier.weight(1f))
            }
            Spacer(Modifier.height(20.dp))
            SectionTitle(if (lang.name == "TG") "Фурӯш барои 7 рӯзи охир" else "Продажи за 7 дней")
            Row(Modifier.fillMaxWidth().height(160.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                perBucket.forEach { v ->
                    val frac = (v / maxBucket).toFloat().coerceIn(0.03f, 1f)
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp),
                        modifier = Modifier.weight(1f).height((160 * frac).dp)
                    ) { }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("${money(revenue)} c. / $days ${if (lang.name == "TG") "рӯз" else "дн."}", color = Color.Gray, fontSize = 12.sp)
        }
    }
}

@Composable
fun StaffScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    var name by remember { mutableStateOf("") }
    var login by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("CASHIER") }
    val staff = vm.staff

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "staff"), onBack = onBack)
        LazyColumn(Modifier.padding(16.dp)) {
            item {
                SectionTitle(tr(lang, "add_staff"))
                OutlinedTextField(name, { name = it }, label = { Text(tr(lang, "full_name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(login, { login = it }, label = { Text(tr(lang, "login")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(pass, { pass = it }, label = { Text(tr(lang, "password")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("CASHIER" to tr(lang, "cashier"), "HEAD" to (if (lang.name == "TG") "Мудир" else "Заведующий"), "DIRECTOR" to tr(lang, "director")).forEach { (key, label) ->
                        Surface(
                            color = if (role == key) MaterialTheme.colorScheme.primary else Color.LightGray,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.clickable { role = key }
                        ) {
                            Text(" $label ", Modifier.padding(horizontal = 10.dp, vertical = 8.dp), color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    if (name.isNotBlank() && login.isNotBlank() && pass.isNotBlank()) {
                        vm.addStaff(name, login, pass, role)
                        name = ""; login = ""; pass = ""
                    }
                }) { Text(tr(lang, "create")) }
                Spacer(Modifier.height(16.dp))
                SectionTitle(tr(lang, "staff"))
            }
            items(staff) { s ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.fullName, fontWeight = FontWeight.Bold)
                            Text("${s.login} • ${roleLabel(s.role, lang)}", fontSize = 12.sp, color = Color.Gray)
                            if (!s.isActive) Text(if (lang.name == "TG") "Банда шудааст" else "Заблокирован", fontSize = 11.sp, color = Color(0xFFC62828))
                        }
                        TextButton(onClick = { vm.toggleStaff(s) }) {
                            Text(if (s.isActive) tr(lang, "block") else tr(lang, "unblock"))
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

private fun roleLabel(role: String, lang: com.dorukhona.app.domain.Language): String = when (role) {
    "DIRECTOR" -> if (lang.name == "TG") "Директор" else "Директор"
    "HEAD" -> if (lang.name == "TG") "Мудир" else "Заведующий"
    else -> if (lang.name == "TG") "Кассир" else "Кассир"
}

@Composable
fun PricesScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    var query by remember { mutableStateOf("") }
    var editId by remember { mutableStateOf<Int?>(null) }
    var newPrice by remember { mutableStateOf("") }
    val list = remember(query, vm.medicines, vm.inventory) { vm.search(query) }

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "prices"), onBack = onBack)
        Column(Modifier.padding(16.dp)) {
            SearchField(query, { query = it }, tr(lang, "search_medicine"))
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(Modifier.padding(horizontal = 16.dp)) {
            items(list) { item ->
                Card(Modifier.fillMaxWidth().clickable { editId = item.medicine.id; newPrice = "%.2f".format(item.retailPrice) }.padding(vertical = 4.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(vm.medName(item.medicine), fontWeight = FontWeight.Bold)
                            Text("${tr(lang, "purchase_list").let { if (lang.name == "TG") "Харид" else "Закуп" }}: %.2f".format(item.purchasePrice), fontSize = 12.sp, color = Color.Gray)
                        }
                        Text("%.2f c.".format(item.retailPrice), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }

    editId?.let { id ->
        AlertDialog(
            onDismissRequest = { editId = null },
            title = { Text(tr(lang, "price")) },
            text = {
                OutlinedTextField(newPrice, { newPrice = it }, label = { Text("${tr(lang, "price")} (c.)") }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    newPrice.toDoubleOrNull()?.let { vm.updatePrice(id, it) }
                    editId = null
                }) { Text(tr(lang, "save")) }
            },
            dismissButton = { TextButton(onClick = { editId = null }) { Text(tr(lang, "back")) } }
        )
    }
}

@Composable
fun PharmaciesScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "pharmacies"), onBack = onBack)
        LazyColumn(Modifier.padding(16.dp)) {
            item {
                SectionTitle(tr(lang, "pharmacies"))
                vm.pharmacies.forEach { p ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(p.name, fontWeight = FontWeight.Bold)
                            Text(p.address, fontSize = 13.sp, color = Color.Gray)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                SectionTitle(if (lang.name == "TG") "Иловаи дорухона" else "Добавить аптеку")
                OutlinedTextField(name, { name = it }, label = { Text(tr(lang, "pharmacy_name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(address, { address = it }, label = { Text(tr(lang, "address")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                Button(onClick = {
                    if (name.isNotBlank()) {
                        vm.addPharmacy(name, address)
                        name = ""; address = ""
                    }
                }) { Text(tr(lang, "create")) }
            }
        }
    }
}
