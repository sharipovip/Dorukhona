package com.darmon.app.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocalPharmacy
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darmon.app.data.Medicine
import com.darmon.app.data.OfflinePharmacyStore
import com.darmon.app.data.SaleReceipt
import com.darmon.app.data.cartTotal
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BrandGreen = Color(0xFF176B4D)
private val SoftGreen = Color(0xFFEAF4EF)
private val PageBackground = Color(0xFFF6F8F6)
private val WarningRed = Color(0xFFB3261E)

private enum class Page {
    SALE,
    INVENTORY,
    RECEIPTS,
    MORE,
    RETURNS,
    DIRECTOR,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PharmacyApp() {
    val context = LocalContext.current
    val store = remember(context) { OfflinePharmacyStore(context) }
    var medicines by remember { mutableStateOf(emptyList<Medicine>()) }
    var receipts by remember { mutableStateOf(emptyList<SaleReceipt>()) }
    var page by remember { mutableStateOf(Page.SALE) }
    var language by remember { mutableStateOf("ru") }
    var cart by remember { mutableStateOf(emptyMap<String, Int>()) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var showAddMedicine by remember { mutableStateOf(false) }
    var selectedReceipt by remember { mutableStateOf<SaleReceipt?>(null) }
    var confirmReturn by remember { mutableStateOf<SaleReceipt?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun loadData() {
        try {
            val data = store.load()
            medicines = data.medicines
            receipts = data.receipts
            loadError = null
        } catch (exception: Exception) {
            loadError = exception.message ?: "Не удалось прочитать локальные данные"
        }
    }

    LaunchedEffect(store) {
        loadData()
    }

    fun saveMedicines(updated: List<Medicine>) {
        medicines = updated
        store.saveMedicines(updated)
    }

    fun saveReceipts(updated: List<SaleReceipt>) {
        receipts = updated
        store.saveReceipts(updated)
    }

    val isTajik = language == "tg"
    fun text(ru: String, tg: String): String = if (isTajik) tg else ru

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = BrandGreen,
            onPrimary = Color.White,
            secondary = Color(0xFF437A62),
            background = PageBackground,
            surface = Color.White,
            error = WarningRed,
        ),
    ) {
        if (loadError != null) {
            LoadErrorScreen(
                details = loadError.orEmpty(),
                onReset = {
                    if (store.reset()) {
                        loadData()
                    } else {
                        loadError = "Не удалось очистить локальные данные"
                    }
                },
            )
            return@MaterialTheme
        }

        val title = when (page) {
            Page.SALE -> text("Касса", "Хазина")
            Page.INVENTORY -> text("Склад", "Анбор")
            Page.RECEIPTS -> text("Чеки", "Расидҳо")
            Page.MORE -> text("Разделы", "Қисмҳо")
            Page.RETURNS -> text("Возвраты", "Баргардонидан")
            Page.DIRECTOR -> text("Обзор аптеки", "Шарҳи дорухона")
        }

        Scaffold(
            containerColor = PageBackground,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(title, fontWeight = FontWeight.SemiBold)
                            Text(
                                text("Автономный режим · данные на телефоне", "Реҷаи офлайн · маълумот дар телефон"),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    navigationIcon = {
                        if (page == Page.RETURNS || page == Page.DIRECTOR) {
                            IconButton(onClick = { page = Page.MORE }) {
                                Icon(Icons.Default.ArrowBack, contentDescription = text("Назад", "Бозгашт"))
                            }
                        }
                    },
                    actions = {
                        if (page == Page.INVENTORY) {
                            IconButton(onClick = { showAddMedicine = true }) {
                                Icon(Icons.Default.Add, contentDescription = text("Добавить товар", "Илова кардани мол"))
                            }
                        }
                        TextButton(onClick = { language = if (isTajik) "ru" else "tg" }) {
                            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isTajik) "ТҶ" else "РУ")
                        }
                    },
                )
            },
            bottomBar = {
                NavigationBar(containerColor = Color.White) {
                    val selectedPage = when (page) {
                        Page.RETURNS, Page.DIRECTOR -> Page.MORE
                        else -> page
                    }
                    listOf(
                        Triple(Page.SALE, text("Касса", "Хазина"), Icons.Default.PointOfSale),
                        Triple(Page.INVENTORY, text("Склад", "Анбор"), Icons.Default.Inventory2),
                        Triple(Page.RECEIPTS, text("Чеки", "Расидҳо"), Icons.Default.ReceiptLong),
                        Triple(Page.MORE, text("Ещё", "Бештар"), Icons.Default.MoreHoriz),
                    ).forEach { (destination, label, icon) ->
                        NavigationBarItem(
                            selected = selectedPage == destination,
                            onClick = { page = destination },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) },
                        )
                    }
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                message?.let { status ->
                    Surface(
                        color = SoftGreen,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            status,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            color = BrandGreen,
                        )
                    }
                }
                when (page) {
                    Page.SALE -> SaleScreen(
                        medicines = medicines,
                        cart = cart,
                        language = language,
                        onAdd = { medicine ->
                            val inCart = cart[medicine.id] ?: 0
                            if (inCart >= medicine.stock) {
                                message = text("Недостаточно товара на складе", "Мол дар анбор кофӣ нест")
                            } else {
                                cart = cart + (medicine.id to inCart + 1)
                                message = null
                            }
                        },
                        onRemove = { id ->
                            val count = cart[id] ?: 0
                            cart = if (count <= 1) cart - id else cart + (id to count - 1)
                        },
                        onPay = { method ->
                            val lines = medicines.filter { (cart[it.id] ?: 0) > 0 }
                            val unavailable = lines.firstOrNull { (cart[it.id] ?: 0) > it.stock }
                            if (lines.isEmpty()) {
                                message = text("Добавьте товар в чек", "Ба чек мол илова кунед")
                            } else if (unavailable != null) {
                                message = text(
                                    "Остаток «${unavailable.name}» изменился. Проверьте чек.",
                                    "Захираи «${unavailable.name}» тағйир ёфт. Расидро санҷед.",
                                )
                            } else {
                                val receipt = SaleReceipt(
                                    id = System.currentTimeMillis().toString(),
                                    itemSummary = lines.joinToString { "${it.name} × ${cart[it.id]}" },
                                    quantities = lines.associate { it.id to (cart[it.id] ?: 0) },
                                    total = cartTotal(cart, medicines),
                                    paymentMethod = method,
                                    createdAt = System.currentTimeMillis(),
                                )
                                val updatedStock = medicines.map { medicine ->
                                    medicine.copy(stock = medicine.stock - (cart[medicine.id] ?: 0))
                                }
                                saveMedicines(updatedStock)
                                saveReceipts(listOf(receipt) + receipts)
                                cart = emptyMap()
                                message = text("Продажа сохранена на этом устройстве", "Фурӯш дар ин телефон сабт шуд")
                            }
                        },
                    )

                    Page.INVENTORY -> InventoryScreen(
                        medicines = medicines,
                        language = language,
                        onChangeStock = { medicine, delta ->
                            saveMedicines(
                                medicines.map {
                                    if (it.id == medicine.id) it.copy(stock = (it.stock + delta).coerceAtLeast(0))
                                    else it
                                },
                            )
                        },
                    )

                    Page.RECEIPTS -> ReceiptsScreen(
                        receipts = receipts,
                        language = language,
                        onSelect = { selectedReceipt = it },
                    )

                    Page.MORE -> MoreScreen(
                        language = language,
                        onReturns = { page = Page.RETURNS },
                        onDirector = { page = Page.DIRECTOR },
                        onReset = { confirmReset = true },
                    )

                    Page.RETURNS -> ReturnsScreen(
                        receipts = receipts,
                        language = language,
                        onRequestReturn = { confirmReturn = it },
                    )

                    Page.DIRECTOR -> DirectorScreen(
                        medicines = medicines,
                        receipts = receipts,
                        language = language,
                    )
                }
            }
        }

        if (showAddMedicine) {
            AddMedicineDialog(
                language = language,
                onDismiss = { showAddMedicine = false },
                onAdd = { name, price, stock ->
                    val newMedicine = Medicine(
                        id = "local-${System.currentTimeMillis()}",
                        name = name,
                        category = text("Новый товар", "Моли нав"),
                        price = price,
                        stock = stock,
                    )
                    saveMedicines(medicines + newMedicine)
                    showAddMedicine = false
                },
            )
        }

        selectedReceipt?.let { receipt ->
            ReceiptDialog(
                receipt = receipt,
                language = language,
                onDismiss = { selectedReceipt = null },
            )
        }

        confirmReturn?.let { receipt ->
            ConfirmDialog(
                title = text("Оформить возврат?", "Баргардониданро сабт мекунед?"),
                details = "${money(receipt.total)} · ${receipt.itemSummary}",
                confirmLabel = text("Вернуть", "Баргардондан"),
                cancelLabel = text("Отмена", "Бекор"),
                onDismiss = { confirmReturn = null },
                onConfirm = {
                    saveReceipts(receipts.map {
                        if (it.id == receipt.id) it.copy(refunded = true) else it
                    })
                    saveMedicines(
                        medicines.map { medicine ->
                            medicine.copy(stock = medicine.stock + (receipt.quantities[medicine.id] ?: 0))
                        },
                    )
                    confirmReturn = null
                    message = text("Возврат сохранён", "Баргардонидан сабт шуд")
                },
            )
        }

        if (confirmReset) {
            ConfirmDialog(
                title = text("Очистить локальные данные?", "Маълумоти маҳаллиро пок мекунед?"),
                details = text(
                    "Товары и чеки будут заменены демонстрационными данными.",
                    "Молҳо ва расидҳо бо маълумоти намунавӣ иваз мешаванд.",
                ),
                confirmLabel = text("Очистить", "Пок кардан"),
                cancelLabel = text("Отмена", "Бекор"),
                onDismiss = { confirmReset = false },
                onConfirm = {
                    if (store.reset()) {
                        cart = emptyMap()
                        message = null
                        loadData()
                    } else {
                        message = text("Не удалось очистить данные", "Маълумот пок карда нашуд")
                    }
                    confirmReset = false
                },
            )
        }
    }
}

@Composable
private fun SaleScreen(
    medicines: List<Medicine>,
    cart: Map<String, Int>,
    language: String,
    onAdd: (Medicine) -> Unit,
    onRemove: (String) -> Unit,
    onPay: (String) -> Unit,
) {
    val isTajik = language == "tg"
    var query by remember { mutableStateOf("") }
    val filtered = medicines.filter { it.name.contains(query.trim(), ignoreCase = true) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            placeholder = { Text(if (isTajik) "Ҷустуҷӯи дору" else "Поиск лекарства") },
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(filtered, key = { it.id }) { medicine ->
                MedicineCard(
                    medicine = medicine,
                    language = language,
                    action = {
                        Button(onClick = { onAdd(medicine) }, enabled = medicine.stock > (cart[medicine.id] ?: 0)) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("  ${cart[medicine.id] ?: 0}")
                        }
                    },
                )
            }
            if (filtered.isEmpty()) {
                item { EmptyState(if (isTajik) "Мол ёфт нашуд" else "Товар не найден") }
            }
        }

        val itemCount = cart.values.sum()
        if (itemCount > 0) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                colors = CardDefaults.cardColors(containerColor = SoftGreen),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        "${if (isTajik) "Дар сабад" else "В чеке"}: $itemCount · ${money(cartTotal(cart, medicines))}",
                        fontWeight = FontWeight.Bold,
                    )
                    medicines.filter { (cart[it.id] ?: 0) > 0 }.forEach { medicine ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${medicine.name} × ${cart[medicine.id]}", Modifier.weight(1f), fontSize = 13.sp)
                            IconButton(onClick = { onRemove(medicine.id) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Remove, contentDescription = if (isTajik) "Кам кардан" else "Убрать")
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onPay("Наличные") }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(if (isTajik) "Нақд" else "Наличные")
                        }
                        OutlinedButton(onClick = { onPay("Карта") }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.CreditCard, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(if (isTajik) "Корт" else "Карта")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InventoryScreen(
    medicines: List<Medicine>,
    language: String,
    onChangeStock: (Medicine, Int) -> Unit,
) {
    val isTajik = language == "tg"
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            "${medicines.size} ${if (isTajik) "номгӯй" else "наименований"} · " +
                "${medicines.sumOf { it.stock }} ${if (isTajik) "дона" else "шт."}",
            modifier = Modifier.padding(vertical = 12.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(medicines, key = { it.id }) { medicine ->
                MedicineCard(
                    medicine = medicine,
                    language = language,
                    action = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { onChangeStock(medicine, -1) },
                                enabled = medicine.stock > 0,
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = if (isTajik) "Кам кардан" else "Убавить")
                            }
                            Text(
                                medicine.stock.toString(),
                                fontWeight = FontWeight.Bold,
                                color = if (medicine.stock == 0) WarningRed else BrandGreen,
                            )
                            IconButton(
                                onClick = { onChangeStock(medicine, 1) },
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(Icons.Default.Add, contentDescription = if (isTajik) "Илова кардан" else "Добавить")
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun MedicineCard(medicine: Medicine, language: String, action: @Composable () -> Unit) {
    val isTajik = language == "tg"
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(42.dp),
                shape = CircleShape,
                color = SoftGreen,
            ) {
                Icon(
                    Icons.Default.LocalPharmacy,
                    contentDescription = null,
                    tint = BrandGreen,
                    modifier = Modifier.padding(10.dp),
                )
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(medicine.name, fontWeight = FontWeight.SemiBold)
                Text(medicine.category, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "${money(medicine.price)} · ${if (isTajik) "захира" else "остаток"}: ${medicine.stock}",
                    fontSize = 12.sp,
                    color = if (medicine.stock == 0) WarningRed else BrandGreen,
                )
            }
            action()
        }
    }
}

@Composable
private fun ReceiptsScreen(
    receipts: List<SaleReceipt>,
    language: String,
    onSelect: (SaleReceipt) -> Unit,
) {
    val isTajik = language == "tg"
    if (receipts.isEmpty()) {
        EmptyState(if (isTajik) "Расидҳо баъд аз фурӯш пайдо мешаванд" else "Чеки появятся после первой продажи")
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(receipts, key = { it.id }) { receipt ->
            Card(onClick = { onSelect(receipt) }, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.ReceiptLong, contentDescription = null, tint = BrandGreen)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text("${if (isTajik) "Расид" else "Чек"} №${receipt.id.takeLast(5)}", fontWeight = FontWeight.SemiBold)
                        Text(
                            "${formatDate(receipt.createdAt)} · ${receipt.paymentMethod}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (receipt.refunded) {
                            Text(if (isTajik) "Баргардонида шуд" else "Возвращён", color = WarningRed, fontSize = 12.sp)
                        }
                    }
                    Text(money(receipt.total), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ReturnsScreen(
    receipts: List<SaleReceipt>,
    language: String,
    onRequestReturn: (SaleReceipt) -> Unit,
) {
    val isTajik = language == "tg"
    val available = receipts.filterNot { it.refunded }
    if (available.isEmpty()) {
        EmptyState(if (isTajik) "Барои баргардонидан фурӯши нав нест" else "Нет продаж для возврата")
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(available, key = { it.id }) { receipt ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        "${if (isTajik) "Расид" else "Чек"} №${receipt.id.takeLast(5)} · ${money(receipt.total)}",
                        fontWeight = FontWeight.Bold,
                    )
                    Text(receipt.itemSummary, modifier = Modifier.padding(vertical = 8.dp), fontSize = 13.sp)
                    OutlinedButton(onClick = { onRequestReturn(receipt) }) {
                        Text(if (isTajik) "Сабти баргардонидан" else "Оформить возврат")
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectorScreen(medicines: List<Medicine>, receipts: List<SaleReceipt>, language: String) {
    val isTajik = language == "tg"
    val sales = receipts.filterNot { it.refunded }
    val lowStock = medicines.count { it.stock <= 5 }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            MetricCard(
                if (isTajik) "Фурӯши умумӣ" else "Продажи всего",
                money(sales.sumOf { it.total }),
                Icons.Default.Assessment,
            )
        }
        item {
            MetricCard(
                if (isTajik) "Расидҳои имрӯз" else "Чеков сегодня",
                sales.count { isToday(it.createdAt) }.toString(),
                Icons.Default.ReceiptLong,
            )
        }
        item {
            MetricCard(
                if (isTajik) "Номгӯй дар анбор" else "Товаров на складе",
                medicines.sumOf { it.stock }.toString(),
                Icons.Default.Inventory2,
            )
        }
        item {
            MetricCard(
                if (isTajik) "Кам боқӣ мондааст" else "Мало в наличии",
                lowStock.toString(),
                Icons.Default.Warning,
                if (lowStock > 0) WarningRed else BrandGreen,
            )
        }
    }
}

@Composable
private fun MetricCard(title: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color = BrandGreen) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(30.dp))
            Column(Modifier.padding(start = 14.dp)) {
                Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, fontSize = 23.sp, fontWeight = FontWeight.Bold, color = tint)
            }
        }
    }
}

@Composable
private fun MoreScreen(
    language: String,
    onReturns: () -> Unit,
    onDirector: () -> Unit,
    onReset: () -> Unit,
) {
    val isTajik = language == "tg"
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (isTajik) "Қисмҳои барнома" else "Разделы программы",
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        MenuCard(
            title = if (isTajik) "Ҳисоботи роҳбар" else "Обзор руководителя",
            subtitle = if (isTajik) "Фурӯш, захира ва огоҳӣ" else "Продажи, остатки и предупреждения",
            icon = Icons.Default.Assessment,
            onClick = onDirector,
        )
        MenuCard(
            title = if (isTajik) "Баргардонидани мол" else "Возвраты товаров",
            subtitle = if (isTajik) "Сабти баргардонидани фурӯш" else "Оформление возврата продажи",
            icon = Icons.Default.ReceiptLong,
            onClick = onReturns,
        )
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(if (isTajik) "Версияи аввал: офлайн" else "Первая версия: офлайн", fontWeight = FontWeight.Bold)
                Text(
                    if (isTajik) {
                        "Барнома бе сервер кор мекунад. Молҳо ва расидҳо танҳо дар ҳамин телефон нигоҳ дошта мешаванд."
                    } else {
                        "Приложение работает без сервера. Товары и чеки хранятся только на этом телефоне."
                    },
                    modifier = Modifier.padding(top = 6.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OutlinedButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
            Text(if (isTajik) "Бозсозии маълумоти намоишӣ" else "Сбросить демонстрационные данные")
        }
    }
}

@Composable
private fun MenuCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = BrandGreen, modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun AddMedicineDialog(
    language: String,
    onDismiss: () -> Unit,
    onAdd: (String, Long, Int) -> Unit,
) {
    val isTajik = language == "tg"
    var name by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var stock by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isTajik) "Моли нав" else "Новый товар") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { Text(if (isTajik) "Ном" else "Название") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = price,
                    onValueChange = { price = it; error = null },
                    label = { Text(if (isTajik) "Нарх (сомонӣ)" else "Цена (сомони)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = stock,
                    onValueChange = { stock = it; error = null },
                    label = { Text(if (isTajik) "Миқдор" else "Количество") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val parsedPrice = price.toLongOrNull()
                    val parsedStock = stock.toIntOrNull()
                    if (name.isBlank() || parsedPrice == null || parsedPrice < 0 || parsedStock == null || parsedStock < 0) {
                        error = if (isTajik) "Ном, нарх ва миқдори дурустро ворид кунед" else "Введите название, цену и количество"
                    } else {
                        onAdd(name.trim(), parsedPrice, parsedStock)
                    }
                },
            ) { Text(if (isTajik) "Илова кардан" else "Добавить") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(if (isTajik) "Бекор" else "Отмена") }
        },
    )
}

@Composable
private fun ReceiptDialog(receipt: SaleReceipt, language: String, onDismiss: () -> Unit) {
    val isTajik = language == "tg"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${if (isTajik) "Расид" else "Чек"} №${receipt.id.takeLast(5)}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(receipt.itemSummary)
                Text("${if (isTajik) "Пардохт" else "Оплата"}: ${receipt.paymentMethod}")
                Text("${if (isTajik) "Сана" else "Дата"}: ${formatDate(receipt.createdAt)}")
                Text("${if (isTajik) "Ҳамагӣ" else "Итого"}: ${money(receipt.total)}", fontWeight = FontWeight.Bold)
                if (receipt.refunded) {
                    Text(if (isTajik) "Баргардонида шуд" else "Возвращён", color = WarningRed)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(if (isTajik) "Пӯшидан" else "Закрыть") }
        },
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    details: String,
    confirmLabel: String,
    cancelLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(details) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(cancelLabel) }
        },
    )
}

@Composable
private fun EmptyState(message: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Default.ShoppingCart, contentDescription = null, tint = BrandGreen, modifier = Modifier.size(40.dp))
        Text(message, modifier = Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LoadErrorScreen(details: String, onReset: () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(primary = BrandGreen, error = WarningRed)) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = WarningRed, modifier = Modifier.size(44.dp))
            Text("Не удалось открыть локальные данные", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
            Text(details, modifier = Modifier.padding(vertical = 12.dp))
            Button(onClick = onReset) { Text("Восстановить демо-данные") }
        }
    }
}

private fun money(amount: Long): String =
    "${NumberFormat.getIntegerInstance(Locale.US).format(amount).replace(',', ' ')} сом."

private fun formatDate(timestamp: Long): String =
    SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(timestamp))

private fun isToday(timestamp: Long): Boolean {
    val dateFormat = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    return dateFormat.format(Date(timestamp)) == dateFormat.format(Date())
}
