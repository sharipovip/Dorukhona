package com.dorukhona.app.ui.screens.warehouse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.AssignmentReturn
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.dorukhona.app.ui.components.StockBadge
import com.dorukhona.app.ui.components.tr
import com.dorukhona.app.ui.navigation.Routes
import com.dorukhona.app.ui.viewmodel.AppViewModel

private enum class QtyMode { RECEIVING, WRITE_OFF, REVISION }

@Composable
fun WarehouseScreen(vm: AppViewModel, onOpen: (String) -> Unit) {
    val lang = vm.language
    val items = listOf(
        Triple(Routes.STOCK, Icons.Default.Inventory2, tr(lang, "warehouse") + " — " + tr(lang, "in_stock")),
        Triple(Routes.RECEIVING, Icons.Default.LocalShipping, tr(lang, "receiving")),
        Triple(Routes.WRITE_OFF, Icons.Default.AssignmentReturn, tr(lang, "write_off")),
        Triple(Routes.REVISION, Icons.Default.FactCheck, tr(lang, "revision")),
        Triple(Routes.LOW_STOCK, Icons.Default.Warning, tr(lang, "low_stock")),
        Triple(Routes.EXPIRY, Icons.Default.Alarm, tr(lang, "expiring")),
        Triple(Routes.PURCHASE, Icons.Default.ShoppingCart, tr(lang, "purchase_list"))
    )
    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "warehouse"))
        LazyColumn(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items) { (route, icon, label) ->
                Card(
                    Modifier.fillMaxWidth().clickable { onOpen(route) },
                    elevation = CardDefaults.cardElevation(2.dp)
                ) {
                    Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                        Spacer(Modifier.width(16.dp))
                        Text(label, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun StockScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    var query by remember { mutableStateOf("") }
    val list = remember(query, vm.medicines, vm.inventory) { vm.search(query) }
    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "warehouse"), onBack = onBack)
        Column(Modifier.padding(16.dp)) {
            SearchField(query, { query = it }, tr(lang, "search_medicine"))
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(Modifier.padding(horizontal = 16.dp)) {
            items(list) { item ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(vm.medName(item.medicine), fontWeight = FontWeight.Bold)
                            Text("${tr(lang, "expiry")}: ${item.inventory?.expiryDate ?: "-"}", fontSize = 12.sp, color = Color.Gray)
                            StockBadge(item.quantity, lang)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("%.2f c.".format(item.retailPrice), fontWeight = FontWeight.Bold)
                            Text("${tr(lang, "quantity")}: ${item.quantity}", fontSize = 12.sp, color = Color.Gray)
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun QtyActionScreen(vm: AppViewModel, onBack: () -> Unit, title: String, mode: QtyMode) {
    val lang = vm.language
    var query by remember { mutableStateOf("") }
    var targetId by remember { mutableStateOf<Int?>(null) }
    var qty by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    val list = remember(query, vm.medicines, vm.inventory) { vm.search(query) }
    val target = targetId?.let { id -> vm.withStock().firstOrNull { it.medicine.id == id } }

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(title, onBack = onBack)
        Column(Modifier.padding(16.dp)) {
            SearchField(query, { query = it }, tr(lang, "search_medicine"))
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(Modifier.padding(horizontal = 16.dp)) {
            items(list) { item ->
                Card(Modifier.fillMaxWidth().clickable { targetId = item.medicine.id; qty = ""; price = ""; reason = "" }.padding(vertical = 4.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(vm.medName(item.medicine), fontWeight = FontWeight.Bold)
                            StockBadge(item.quantity, lang)
                        }
                        Text("→", fontSize = 20.sp, color = Color.Gray)
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    target?.let { item ->
        AlertDialog(
            onDismissRequest = { targetId = null },
            title = { Text(vm.medName(item.medicine), fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    when (mode) {
                        QtyMode.RECEIVING -> {
                            OutlinedTextField(qty, { qty = it }, label = { Text(tr(lang, "quantity")) }, singleLine = true)
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(price, { price = it }, label = { Text("${tr(lang, "price")} (${if (lang.name == "TG") "харид" else "закупки"})") }, singleLine = true)
                        }
                        QtyMode.WRITE_OFF -> {
                            OutlinedTextField(qty, { qty = it }, label = { Text(tr(lang, "quantity")) }, singleLine = true)
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(reason, { reason = it }, label = { Text(tr(lang, "reason")) }, singleLine = true)
                        }
                        QtyMode.REVISION -> {
                            Text("${tr(lang, "in_stock")}: ${item.quantity}", color = Color.Gray)
                            OutlinedTextField(qty, { qty = it }, label = { Text(tr(lang, "actual_qty")) }, singleLine = true)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val q = qty.toIntOrNull() ?: 0
                    when (mode) {
                        QtyMode.RECEIVING -> if (q > 0) vm.addStock(item.medicine.id, q, price.toDoubleOrNull() ?: item.purchasePrice)
                        QtyMode.WRITE_OFF -> if (q > 0) vm.writeOff(item.medicine.id, q)
                        QtyMode.REVISION -> vm.revise(item.medicine.id, q)
                    }
                    targetId = null
                }) { Text(tr(lang, "save")) }
            },
            dismissButton = { TextButton(onClick = { targetId = null }) { Text(tr(lang, "back")) } }
        )
    }
}

@Composable
fun ReceivingScreen(vm: AppViewModel, onBack: () -> Unit) =
    QtyActionScreen(vm, onBack, tr(vm.language, "receiving"), QtyMode.RECEIVING)

@Composable
fun WriteOffScreen(vm: AppViewModel, onBack: () -> Unit) =
    QtyActionScreen(vm, onBack, tr(vm.language, "write_off"), QtyMode.WRITE_OFF)

@Composable
fun RevisionScreen(vm: AppViewModel, onBack: () -> Unit) =
    QtyActionScreen(vm, onBack, tr(vm.language, "revision"), QtyMode.REVISION)

@Composable
fun LowStockScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    val list = remember(vm.inventory, vm.medicines) { vm.lowStock() }
    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "low_stock"), onBack = onBack)
        LazyColumn(Modifier.padding(16.dp)) {
            if (list.isEmpty()) item { EmptyState(tr(lang, "empty_list")) }
            items(list) { item ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(vm.medName(item.medicine), fontWeight = FontWeight.Bold)
                            Text("${tr(lang, "quantity")}: ${item.quantity} / min ${item.inventory?.minThreshold ?: 0}", fontSize = 13.sp, color = Color(0xFFC62828))
                        }
                        StockBadge(item.quantity, lang)
                    }
                }
            }
        }
    }
}

@Composable
fun ExpiryScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    val list = remember(vm.inventory, vm.medicines) { vm.expiringSoon(120).sortedBy { it.inventory?.expiryDate ?: "9999" } }
    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "expiring"), onBack = onBack)
        LazyColumn(Modifier.padding(16.dp)) {
            if (list.isEmpty()) item { EmptyState(tr(lang, "empty_list")) }
            items(list) { item ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(vm.medName(item.medicine), fontWeight = FontWeight.Bold)
                            Text("${tr(lang, "quantity")}: ${item.quantity}", fontSize = 12.sp, color = Color.Gray)
                        }
                        Text(item.inventory?.expiryDate ?: "-", fontWeight = FontWeight.Bold, color = Color(0xFFB26A00))
                    }
                }
            }
        }
    }
}

@Composable
fun PurchaseListScreen(vm: AppViewModel, onBack: () -> Unit) {
    val lang = vm.language
    val list = remember(vm.inventory, vm.medicines) { vm.lowStock() }
    var showCost by remember { mutableStateOf(false) }
    val estimatedCost = list.sumOf { (maxOf(0, (it.inventory?.minThreshold ?: 0) * 2 - it.quantity)) * it.purchasePrice }

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "purchase_list"), onBack = onBack)
        LazyColumn(Modifier.padding(16.dp)) {
            if (list.isEmpty()) item { EmptyState(tr(lang, "empty_list")) }
            items(list) { item ->
                val need = maxOf(0, (item.inventory?.minThreshold ?: 0) * 2 - item.quantity)
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(vm.medName(item.medicine), fontWeight = FontWeight.Bold)
                            Text("${tr(lang, "need_buy")}: $need", color = Color(0xFFC62828), fontSize = 13.sp)
                        }
                        Text("%.2f c.".format(item.purchasePrice), color = Color.Gray)
                    }
                }
            }
            if (list.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFEFFAF9))) {
                        Column(Modifier.padding(16.dp)) {
                            Text(tr(lang, "estimated_cost"), fontWeight = FontWeight.Bold)
                            Text("%.2f c.".format(estimatedCost), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0E7C7B))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = { showCost = true }) { Text(tr(lang, "print")) }
                }
            }
        }
    }
    if (showCost) {
        AlertDialog(
            onDismissRequest = { showCost = false },
            title = { Text(tr(lang, "purchase_list")) },
            text = { Text("${tr(lang, "estimated_cost")}: %.2f c.".format(estimatedCost)) },
            confirmButton = { TextButton(onClick = { showCost = false }) { Text("OK") } }
        )
    }
}
