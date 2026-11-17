package com.dorukhona.app.ui.screens.pos

import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dorukhona.app.domain.MedicineEntity
import com.dorukhona.app.ui.components.DorukhonaTopBar
import com.dorukhona.app.ui.components.EmptyState
import com.dorukhona.app.ui.components.MedicineRow
import com.dorukhona.app.ui.components.PrimaryButton
import com.dorukhona.app.ui.components.SearchField
import com.dorukhona.app.ui.components.SectionTitle
import com.dorukhona.app.ui.components.StockBadge
import com.dorukhona.app.ui.components.tr
import com.dorukhona.app.ui.viewmodel.AppViewModel
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.atomic.AtomicBoolean

private fun money(v: Double): String = String.format("%.2f", v)

@Composable
fun PosScreen(
    vm: AppViewModel,
    onScan: () -> Unit,
    onMedicineClick: (Int) -> Unit,
    onCheckout: () -> Unit
) {
    val lang = vm.language
    var query by remember { mutableStateOf("") }
    var analogFor by remember { mutableStateOf<MedicineEntity?>(null) }
    val results = remember(query, vm.medicines, vm.inventory) { vm.search(query) }

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "cashier"))
        Column(Modifier.padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SearchField(query, { query = it }, tr(lang, "search_medicine")) }
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = onScan) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = tr(lang, "scan"), modifier = Modifier.size(36.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            if (results.isEmpty()) item { EmptyState(tr(lang, "empty_list")) }
            items(results) { item ->
                MedicineRow(
                    name = vm.medName(item.medicine),
                    active = vm.medActive(item.medicine),
                    price = item.retailPrice,
                    quantity = item.quantity,
                    lang = lang,
                    onClick = {
                        if (item.quantity <= 0) analogFor = item.medicine else onMedicineClick(item.medicine.id)
                    },
                    onAdd = if (item.quantity > 0) ({ vm.addToCart(item.medicine.id) }) else null
                )
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        Surface(shadowElevation = 8.dp) {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("${tr(lang, "cart")}: ${vm.cartCount()}", fontWeight = FontWeight.Bold)
                    Text("${tr(lang, "total")}: ${money(vm.cartTotal())} c.", color = androidx.compose.material3.MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
                Button(onClick = onCheckout, enabled = vm.cart.isNotEmpty()) {
                    Text(tr(lang, "checkout"), fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    analogFor?.let { med ->
        AnalogDialog(vm, med) { analogFor = null }
    }
}

@Composable
fun AnalogDialog(vm: AppViewModel, medicine: MedicineEntity, onDismiss: () -> Unit) {
    val lang = vm.language
    val analogs = remember(medicine.id, vm.inventory) { vm.analogsFor(medicine) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(lang, "analog_title"), fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            if (analogs.isEmpty()) {
                Text(tr(lang, "no_analog"), color = androidx.compose.ui.graphics.Color.Gray)
            } else {
                Column {
                    Text("${tr(lang, "active")}: ${vm.medActive(medicine)}", fontSize = 13.sp, color = androidx.compose.ui.graphics.Color.Gray)
                    Spacer(Modifier.height(8.dp))
                    analogs.forEach { item ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(vm.medName(item.medicine), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("${money(item.retailPrice)} c. • ${item.quantity} ${tr(lang, "in_stock")}", fontSize = 12.sp, color = androidx.compose.ui.graphics.Color.Gray)
                            }
                            Button(onClick = { vm.addToCart(item.medicine.id); onDismiss() }) {
                                Text(tr(lang, "add"))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr(lang, "back")) } }
    )
}

@Composable
fun MedicineDetailScreen(
    vm: AppViewModel,
    medicineId: Int,
    onBack: () -> Unit,
    onAddToCart: () -> Unit
) {
    val lang = vm.language
    val item = remember(medicineId, vm.medicines, vm.inventory) { vm.withStock().firstOrNull { it.medicine.id == medicineId } }
    val analogs = remember(medicineId, vm.inventory) {
        item?.let { vm.analogsFor(it.medicine) } ?: emptyList()
    }

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "details"), onBack = onBack)
        if (item == null) {
            EmptyState(tr(lang, "empty_list"))
            return@Column
        }
        LazyColumn(Modifier.padding(20.dp)) {
            item {
                Text(vm.medName(item.medicine), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("${tr(lang, "active")}: ${vm.medActive(item.medicine)}", color = androidx.compose.ui.graphics.Color.Gray)
                Text("${tr(lang, "description")}: ${vm.medDesc(item.medicine)}", color = androidx.compose.ui.graphics.Color.Gray)
                Text("Штрихкод: ${item.medicine.barcode}", color = androidx.compose.ui.graphics.Color.Gray)
                Spacer(Modifier.height(12.dp))
                StockBadge(item.quantity, lang)
                Spacer(Modifier.height(12.dp))
                Text("${tr(lang, "price")}: ${money(item.retailPrice)} c.", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = androidx.compose.material3.MaterialTheme.colorScheme.primary)
                item.inventory?.let { Text("${tr(lang, "expiry")}: ${it.expiryDate}", color = androidx.compose.ui.graphics.Color.Gray) }
                Spacer(Modifier.height(16.dp))
                if (item.quantity > 0) {
                    PrimaryButton(tr(lang, "add_to_cart"), onClick = { vm.addToCart(item.medicine.id); onAddToCart() })
                } else {
                    SectionTitle(tr(lang, "analog_title"))
                    if (analogs.isEmpty()) {
                        Text(tr(lang, "no_analog"), color = androidx.compose.ui.graphics.Color.Gray)
                    } else {
                        analogs.forEach { analog ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(vm.medName(analog.medicine), fontWeight = FontWeight.Bold)
                                    Text("${money(analog.retailPrice)} c. • ${analog.quantity} ${tr(lang, "in_stock")}", fontSize = 12.sp, color = androidx.compose.ui.graphics.Color.Gray)
                                }
                                Button(onClick = { vm.addToCart(analog.medicine.id) }) { Text(tr(lang, "add")) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CheckoutScreen(vm: AppViewModel, onBack: () -> Unit, onPaid: () -> Unit) {
    val lang = vm.language
    var paymentMethod by remember { mutableStateOf("cash") }

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "checkout"), onBack = onBack)
        if (vm.cart.isEmpty()) {
            EmptyState(tr(lang, "empty_cart"))
            return@Column
        }
        Column(Modifier.weight(1f).padding(16.dp)) {
            SectionTitle(tr(lang, "cart"))
            LazyColumn(Modifier.weight(1f)) {
                items(vm.cart, key = { it.medicineId }) { line ->
                    val med = vm.medicines.firstOrNull { it.id == line.medicineId } ?: return@items
                    val inv = vm.invFor(line.medicineId)
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), elevation = CardDefaults.cardElevation(2.dp)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(vm.medName(med), fontWeight = FontWeight.Bold)
                                Text("${money(inv?.retailPrice ?: 0.0)} c.", color = androidx.compose.ui.graphics.Color.Gray, fontSize = 12.sp)
                            }
                            IconButton(onClick = { vm.updateCartQty(line.medicineId, line.quantity - 1) }) {
                                Icon(Icons.Default.Remove, contentDescription = "-")
                            }
                            Text("${line.quantity}", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            IconButton(onClick = { vm.updateCartQty(line.medicineId, line.quantity + 1) }) {
                                Icon(Icons.Default.Add, contentDescription = "+")
                            }
                        }
                    }
                }
            }
            SectionTitle(tr(lang, "payment"))
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = paymentMethod == "cash", onClick = { paymentMethod = "cash" })
                Text(tr(lang, "cash"))
                Spacer(Modifier.width(24.dp))
                RadioButton(selected = paymentMethod == "card", onClick = { paymentMethod = "card" })
                Text(tr(lang, "card"))
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tr(lang, "total"), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("${money(vm.cartTotal())} c.", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = androidx.compose.material3.MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(8.dp))
            PrimaryButton(tr(lang, "confirm_sale"), onClick = { vm.checkout(onPaid) })
        }
    }
}

@Composable
fun ReceiptScreen(vm: AppViewModel, onNewSale: () -> Unit) {
    val lang = vm.language
    val sale = vm.lastSale
    var printed by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(16.dp))
        Text("Dorukhona", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = androidx.compose.material3.MaterialTheme.colorScheme.primary)
        Text(tr(lang, "receipt"), color = androidx.compose.ui.graphics.Color.Gray)
        Spacer(Modifier.height(16.dp))
        Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(3.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text("№ ${sale?.id ?: "-"}", fontWeight = FontWeight.Bold)
                sale?.let {
                    Text(java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it.createdAt)), color = androidx.compose.ui.graphics.Color.Gray, fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                vm.lastSaleItems.forEach { item ->
                    val med = vm.medicines.firstOrNull { it.id == item.medicineId }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${med?.let { vm.medName(it) } ?: item.medicineId} × ${item.quantity}")
                        Text(money(item.priceAtSale * item.quantity))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(tr(lang, "total"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("${money(sale?.totalAmount ?: 0.0)} c.", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (printed) Text(if (lang.name == "TG") "Чоп фиристода шуд (демо)" else "Отправлено на печать (демо)", color = androidx.compose.material3.MaterialTheme.colorScheme.secondary)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedPrintButton(tr(lang, "print")) { printed = true }
            Button(onClick = onNewSale) { Text(tr(lang, "new_sale"), fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun OutlinedPrintButton(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(text) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScannerScreen(vm: AppViewModel, onBack: () -> Unit, onFound: (Int) -> Unit) {
    val lang = vm.language
    var manualCode by remember { mutableStateOf("") }
    var notFound by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    val consumed = remember { AtomicBoolean(false) }
    val lifecycleOwner = LocalLifecycleOwner.current

    Column(Modifier.fillMaxSize()) {
        DorukhonaTopBar(tr(lang, "scan"), onBack = onBack)
        val context = LocalContext.current
        Box(Modifier.weight(1f)) {
            if (cameraError == null) {
                AndroidView(
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(0.dp)),
                    factory = { ctx ->
                        val previewView = PreviewView(ctx)
                        val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                        cameraProviderFuture.addListener({
                            try {
                                val provider = cameraProviderFuture.get()
                                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                                val scanner = BarcodeScanning.getClient()
                                val analysis = ImageAnalysis.Builder()
                                    .setTargetResolution(Size(1280, 720))
                                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                    .build()
                                analysis.setAnalyzer(ContextCompat.getMainExecutor(ctx)) { imageProxy ->
                                    val mediaImage = imageProxy.image
                                    if (mediaImage == null) {
                                        imageProxy.close()
                                        return@setAnalyzer
                                    }
                                    val input = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                                    scanner.process(input)
                                        .addOnSuccessListener { barcodes ->
                                            val code = barcodes.firstOrNull()?.rawValue
                                            if (code != null && consumed.compareAndSet(false, true)) {
                                                vm.findByBarcode(code) { med ->
                                                    if (med != null) onFound(med.id) else { consumed.set(false); notFound = true }
                                                }
                                            }
                                        }
                                        .addOnCompleteListener { imageProxy.close() }
                                }
                                provider.unbindAll()
                                provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                            } catch (e: Exception) {
                                cameraError = e.message ?: "camera error"
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    }
                )
                Surface(modifier = Modifier.align(Alignment.Center), color = androidx.compose.ui.graphics.Color(0x66000000), shape = RoundedCornerShape(12.dp)) {
                    Text("⌖", color = androidx.compose.ui.graphics.Color.White, fontSize = 120.sp, modifier = Modifier.padding(24.dp))
                }
            } else {
                Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                    Text(tr(lang, "enter_barcode"), fontWeight = FontWeight.Bold)
                    Text(cameraError ?: "", color = androidx.compose.ui.graphics.Color.Gray, fontSize = 12.sp)
                }
            }
        }
        Column(Modifier.padding(16.dp)) {
            if (notFound) Text(tr(lang, "not_found"), color = androidx.compose.material3.MaterialTheme.colorScheme.error)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(manualCode, { manualCode = it }, label = { Text(tr(lang, "enter_barcode")) }, singleLine = true, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    vm.findByBarcode(manualCode) { med ->
                        if (med != null) onFound(med.id) else notFound = true
                    }
                }) { Text(tr(lang, "found")) }
            }
        }
    }
}
