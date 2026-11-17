package com.darmon.app.ui.pos

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.core.compat.CompatibilityChecker
import com.darmon.app.core.localizedDescription
import com.darmon.app.core.localizedIngredient
import com.darmon.app.core.primaryName
import com.darmon.app.core.secondaryName
import com.darmon.app.data.local.model.Money
import com.darmon.app.ui.sync.SyncStatusHost
import com.darmon.app.ui.theme.AccentAmber
import com.darmon.app.ui.theme.AccentAmberSoft
import com.darmon.app.ui.theme.AccentBlue
import com.darmon.app.ui.theme.AccentRed
import com.darmon.app.ui.theme.AccentRedSoft
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenDark
import com.darmon.app.ui.theme.BrandGreenLight

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PosScreen(
    onOpenInventory: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PosViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lang by AppLocale.localeFlow.collectAsStateWithLifecycle()
    var showBuyerDialog by remember { mutableStateOf(false) }
    var scannerOpen by remember { mutableStateOf(false) }

    if (scannerOpen) {
        BarcodeScannerDialog(
            onResult = { code ->
                scannerOpen = false
                viewModel.onBarcodeScanned(code)
            },
            onDismiss = { scannerOpen = false },
        )
    }

    // Клиническая карточка препарата + все его аналоги
    state.selectedDetailItem?.let { selected ->
        MedicineDetailSheet(
            item = selected,
            analogs = state.selectedDetailAnalogs,
            lang = lang,
            canManagePhotos = state.canManagePhotos,
            onAdd = {
                viewModel.addToCart(it)
                viewModel.closeMedicineDetails()
            },
            onDismiss = viewModel::closeMedicineDetails,
        )
    }

    // Электронный чек после оплаты
    state.lastReceipt?.let { receipt ->
        ReceiptSummaryDialog(
            receipt = receipt,
            lang = lang,
            onShare = { text ->
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                context.startActivity(Intent.createChooser(sendIntent, null))
            },
            onDismiss = viewModel::dismissReceipt,
        )
    }

    if (showBuyerDialog) {
        BuyerDialog(
            currentName = state.customerName,
            anonymousName = state.anonymousBuyerPreview,
            recent = state.recentBuyers,
            onSave = { name ->
                viewModel.setCustomerName(name)
                showBuyerDialog = false
            },
            onPickRecent = { name ->
                viewModel.setCustomerName(name)
                showBuyerDialog = false
            },
            onDismiss = { showBuyerDialog = false },
        )
    }

    state.compatReport?.let { report ->
        CompatibilityDialog(report = report, onDismiss = viewModel::dismissCompatReport)
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.pos_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        if (state.pharmacyName.isNotBlank()) {
                            Text(
                                text = state.pharmacyName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    // Кнопка открытия / закрытия смены
                    val shiftOpen = state.activeShift != null
                    Surface(
                        onClick = viewModel::toggleShift,
                        shape = RoundedCornerShape(20.dp),
                        color = if (shiftOpen) BrandGreenLight else AccentAmberSoft,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (shiftOpen) Icons.Filled.StopCircle else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = if (shiftOpen) BrandGreen else AccentAmber,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (shiftOpen) {
                                    stringResource(R.string.pos_shift_active)
                                } else {
                                    stringResource(R.string.pos_shift_open)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (shiftOpen) BrandGreenDark else AccentAmber,
                            )
                        }
                    }

                    Spacer(Modifier.width(6.dp))

                    // Мгновенный переключатель языка ТҶ / РУ
                    Surface(
                        onClick = { AppLocale.toggle(context) },
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Language, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (lang == AppLocale.TAJIK) "ТҶ" else "РУ",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    IconButton(onClick = onSignOut) {
                        Icon(
                            Icons.AutoMirrored.Filled.Logout,
                            contentDescription = stringResource(R.string.action_sign_out),
                        )
                    }
                },
            )
        },
        bottomBar = {
            CartPanel(
                state = state,
                lang = lang,
                onDiscountChange = viewModel::setDiscountPercent,
                onIncrease = { id -> viewModel.changeQuantity(id, Cart.ONE_PACK_MILLI) },
                onDecrease = { id -> viewModel.changeQuantity(id, -Cart.ONE_PACK_MILLI) },
                onRemove = viewModel::removeFromCart,
                onClear = viewModel::clearCart,
                onPay = viewModel::checkout,
                onEditBuyer = { showBuyerDialog = true },
                onClearBuyer = viewModel::clearCustomer,
                onCheckCompat = viewModel::checkCompatibility,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            SyncStatusHost()

            state.message?.let { text ->
                Banner(
                    text = text,
                    color = if (state.messageIsError) MaterialTheme.colorScheme.error else BrandGreen,
                    onDismiss = viewModel::dismissMessage,
                )
            }

            // Поисковая строка + быстрая кнопка сканера штрихкодов
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = viewModel::onQueryChange,
                    placeholder = { Text(stringResource(R.string.pos_search_hint), maxLines = 1) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.onQueryChange("") }) {
                                Icon(Icons.Filled.Close, contentDescription = null)
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    ),
                    modifier = Modifier.weight(1f),
                )

                Button(
                    onClick = { scannerOpen = true },
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandGreen),
                ) {
                    Icon(Icons.Filled.QrCodeScanner, contentDescription = stringResource(R.string.pos_scan))
                }
            }

            // Быстрые фильтры витрины
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PosFilterChip(
                    selected = state.activeFilter == PosFilter.ALL,
                    label = stringResource(R.string.pos_filter_all),
                    onClick = { viewModel.onFilterChange(PosFilter.ALL) },
                )
                PosFilterChip(
                    selected = state.activeFilter == PosFilter.IN_STOCK,
                    label = stringResource(R.string.pos_filter_in_stock),
                    onClick = { viewModel.onFilterChange(PosFilter.IN_STOCK) },
                )
                PosFilterChip(
                    selected = state.activeFilter == PosFilter.OUT_OF_STOCK,
                    label = stringResource(R.string.pos_filter_out),
                    onClick = { viewModel.onFilterChange(PosFilter.OUT_OF_STOCK) },
                )
                PosFilterChip(
                    selected = state.activeFilter == PosFilter.PRESCRIPTION,
                    label = stringResource(R.string.pos_filter_rx),
                    onClick = { viewModel.onFilterChange(PosFilter.PRESCRIPTION) },
                )
                PosFilterChip(
                    selected = state.activeFilter == PosFilter.FAVORITE,
                    label = "★ Избранное",
                    onClick = { viewModel.onFilterChange(PosFilter.FAVORITE) },
                )
            }

            when {
                state.searchTooShort -> Hint(stringResource(R.string.pos_search_min))
                state.notFound -> Hint(stringResource(R.string.pos_no_results))
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(state.results, key = { it.id }) { item ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SearchResultCard(
                            item = item,
                            lang = lang,
                            inCartMilli = state.cart.firstOrNull { it.medicineId == item.id }?.qtyMilli ?: 0,
                            isFavorite = state.favorites.contains(item.id),
                            onToggleFavorite = { viewModel.toggleFavorite(item.id) },
                            onAdd = { viewModel.addToCart(item) },
                            onInspect = { viewModel.openMedicineDetails(item) },
                        )

                        // АВТОМАТИЧЕСКИЙ блок умных аналогов прямо под отсутствующим препаратом!
                        val inlineAnalogs = state.autoAnalogsByMedId[item.id].orEmpty()
                        if (item.isOutOfStock && inlineAnalogs.isNotEmpty()) {
                            InlineAnalogsBlock(
                                targetItem = item,
                                analogs = inlineAnalogs,
                                lang = lang,
                                onAddAnalog = viewModel::addToCart,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PosFilterChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = BrandGreenLight,
            selectedLabelColor = BrandGreenDark,
        ),
    )
}

@Composable
private fun SearchResultCard(
    item: PosItemUi,
    lang: String,
    inCartMilli: Long,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onAdd: () -> Unit,
    onInspect: () -> Unit,
) {
    val title = item.medicine.primaryName(lang)
    val subtitleParts = buildList {
        item.medicine.secondaryName(lang)?.let { add(it) }
        item.medicine.localizedIngredient(lang)?.let { add("МНН: $it") }
        item.dosage?.let { add(it) }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onInspect),
        colors = CardDefaults.cardColors(
            containerColor = if (item.isOutOfStock) {
                AccentAmberSoft.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        border = if (inCartMilli > 0) BorderStroke(1.5.dp, BrandGreen) else null,
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.medicine.isPrescription) {
                        StatusBadge(
                            text = stringResource(R.string.pos_rx_badge),
                            bg = AccentRedSoft,
                            fg = AccentRed,
                        )
                    }
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                            contentDescription = "Избранное",
                            tint = if (isFavorite) Color(0xFFE7A614) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                if (subtitleParts.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitleParts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when {
                        item.isOutOfStock -> StatusBadge(
                            text = stringResource(R.string.pos_out_of_stock),
                            bg = AccentRedSoft,
                            fg = AccentRed,
                        )
                        item.isLowStock -> StatusBadge(
                            text = "${stringResource(R.string.pos_stock, item.stockText)} · ${stringResource(R.string.pos_low_stock)}",
                            bg = AccentAmberSoft,
                            fg = AccentAmber,
                        )
                        else -> StatusBadge(
                            text = stringResource(R.string.pos_stock, item.stockText),
                            bg = BrandGreenLight,
                            fg = BrandGreenDark,
                        )
                    }

                    if (inCartMilli > 0) {
                        StatusBadge(
                            text = "${stringResource(R.string.pos_selected)}: ${(inCartMilli / Cart.ONE_PACK_MILLI)}",
                            bg = AccentBlue.copy(alpha = 0.14f),
                            fg = AccentBlue,
                        )
                    }
                }
            }

            Spacer(Modifier.width(10.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${item.priceText} ${stringResource(R.string.unit_tjs)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = BrandGreenDark,
                )
                Spacer(Modifier.height(6.dp))
                if (item.isOutOfStock) {
                    FilledTonalButton(
                        onClick = onInspect,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.pos_analogs_title).take(12), style = MaterialTheme.typography.labelSmall)
                    }
                } else {
                    Button(
                        onClick = onAdd,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.pos_add), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineAnalogsBlock(
    targetItem: PosItemUi,
    analogs: List<PosItemUi>,
    lang: String,
    onAddAnalog: (PosItemUi) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp),
        colors = CardDefaults.cardColors(containerColor = BrandGreenLight.copy(alpha = 0.65f)),
        border = BorderStroke(1.dp, BrandGreen.copy(alpha = 0.35f)),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = BrandGreen,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Column {
                    Text(
                        text = stringResource(R.string.pos_analogs_title),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = BrandGreenDark,
                    )
                    Text(
                        text = stringResource(R.string.pos_analogs_auto_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = BrandGreenDark.copy(alpha = 0.8f),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            analogs.forEach { analog ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = analog.medicine.primaryName(lang),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (analog.dosage != null && analog.dosage == targetItem.dosage) {
                                    StatusBadge(
                                        text = stringResource(R.string.pos_analog_same_dosage),
                                        bg = BrandGreenLight,
                                        fg = BrandGreenDark,
                                    )
                                }
                            }
                            Text(
                                text = "${stringResource(R.string.pos_stock, analog.stockText)} · ${analog.priceText} ${stringResource(R.string.unit_tjs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(
                            onClick = { onAddAnalog(analog) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(stringResource(R.string.pos_add), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MedicineDetailSheet(
    item: PosItemUi,
    analogs: List<PosItemUi>,
    lang: String,
    canManagePhotos: Boolean,
    onAdd: (PosItemUi) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Info, contentDescription = null, tint = BrandGreen)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.pos_medicine_info),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            Text(
                text = item.medicine.primaryName(lang),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            item.medicine.secondaryName(lang)?.let {
                Text(text = it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            HorizontalDivider()

            com.darmon.app.ui.photos.MedicinePhotoSection(
                medicineId = item.medicine.id,
                canManage = canManagePhotos,
                modifier = Modifier.fillMaxWidth(),
            )

            InfoRow(
                label = stringResource(R.string.pos_active_ingredient),
                value = item.medicine.localizedIngredient(lang) ?: "—",
            )
            InfoRow(
                label = stringResource(R.string.pos_dosage),
                value = listOfNotNull(item.medicine.dosageFormRu ?: item.medicine.dosageFormTg, item.medicine.dosage)
                    .joinToString(" · ")
                    .ifBlank { "—" },
            )
            InfoRow(
                label = stringResource(R.string.pos_manufacturer),
                value = listOfNotNull(item.medicine.manufacturer, item.medicine.country).joinToString(", ").ifBlank { "—" },
            )
            InfoRow(
                label = "Штрихкод / Реестр",
                value = listOfNotNull(item.medicine.barcode, item.medicine.registryNumber).joinToString(" · ").ifBlank { "—" },
            )
            item.medicine.localizedDescription(lang)?.let { desc ->
                Text(text = desc, style = MaterialTheme.typography.bodySmall)
            }

            if (!item.isOutOfStock) {
                Button(
                    onClick = { onAdd(item) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("${stringResource(R.string.pos_add)} · ${item.priceText} ${stringResource(R.string.unit_tjs)}")
                }
            }

            if (analogs.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.pos_analogs_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = BrandGreenDark,
                )
                analogs.forEach { analog ->
                    OutlinedButton(
                        onClick = { onAdd(analog) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(analog.medicine.primaryName(lang), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${analog.priceText} ${stringResource(R.string.unit_tjs)} (${analog.stockText})", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CartPanel(
    state: PosUiState,
    lang: String,
    onDiscountChange: (Int) -> Unit,
    onIncrease: (String) -> Unit,
    onDecrease: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    onPay: (String) -> Unit,
    onEditBuyer: () -> Unit,
    onClearBuyer: () -> Unit,
    onCheckCompat: () -> Unit,
) {
    Surface(
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (state.cart.isEmpty()) {
                            stringResource(R.string.pos_cart_empty)
                        } else {
                            stringResource(R.string.pos_items_count, state.itemsCount)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (state.cart.isNotEmpty()) {
                        TextButton(onClick = onClear) {
                            Text(stringResource(R.string.pos_clear_cart), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.pos_total) + ": ",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "${state.totalText} ${stringResource(R.string.unit_tjs)}",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = BrandGreenDark,
                    )
                }
            }

            // Строка покупателя: «Покупатель №N» по умолчанию или выбор из журнала
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .clickable(onClick = onEditBuyer)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Person,
                        contentDescription = null,
                        tint = BrandGreenDark,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = state.customerName ?: (state.anonymousBuyerPreview.ifBlank { "Покупатель" }),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.weight(1f))
                    if (state.customerName != null) {
                        IconButton(onClick = onClearBuyer, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Сбросить к анонимному", modifier = Modifier.size(16.dp))
                        }
                    } else {
                        Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
                if (state.cart.size >= 2) {
                    FilledTonalButton(
                        onClick = onCheckCompat,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Filled.FactCheck, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Проверить", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            if (state.cart.isNotEmpty()) {
                // Быстрая скидка: 0% / 5% / 10%
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "${stringResource(R.string.pos_discount)}:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    listOf(0, 5, 10).forEach { pct ->
                        FilterChip(
                            selected = state.discountPercent == pct,
                            onClick = { onDiscountChange(pct) },
                            label = { Text("$pct%", style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .heightIn(max = 150.dp)
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(state.cart, key = { it.medicineId }) { line ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = if (lang == AppLocale.RUSSIAN && !line.nameRu.isNullOrBlank()) line.nameRu else line.nameTg,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        append("${line.qtyText} × ${Money.format(line.priceMinor)}")
                                        line.dosage?.let { append("  ·  $it") }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onDecrease(line.medicineId) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Remove, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Text(line.qtyText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
                            IconButton(onClick = { onIncrease(line.medicineId) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Text(
                                text = line.totalText,
                                modifier = Modifier.padding(start = 6.dp),
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            IconButton(onClick = { onRemove(line.medicineId) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.pos_remove), modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onPay("cash") },
                        enabled = !state.isPaying,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text(stringResource(R.string.pos_pay_cash)) }

                    FilledTonalButton(
                        onClick = { onPay("card") },
                        enabled = !state.isPaying,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text(stringResource(R.string.pos_pay_card)) }

                    OutlinedButton(
                        onClick = { onPay("qr") },
                        enabled = !state.isPaying,
                        modifier = Modifier.weight(0.8f),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text(stringResource(R.string.pos_pay_qr)) }
                }
            }
        }
    }
}

@Composable
private fun ReceiptSummaryDialog(
    receipt: CompletedReceiptUi,
    lang: String,
    onShare: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val receiptText = remember(receipt, lang) {
        buildString {
            appendLine("ДОРУХОНА · ${receipt.pharmacyName}")
            appendLine("Чек №${receipt.receiptNo}")
            receipt.customerName?.let { appendLine("Покупатель: $it") }
            if (receipt.hasPrescription) appendLine("ОТПУЩЕНО ПО РЕЦЕПТУ")
            appendLine("--------------------------")
            receipt.lines.forEach { l ->
                val n = if (lang == AppLocale.RUSSIAN && !l.nameRu.isNullOrBlank()) l.nameRu else l.nameTg
                appendLine("$n: ${l.qtyText} × ${Money.format(l.priceMinor)} = ${l.totalText}")
            }
            if (receipt.discountMinor > 0) {
                appendLine("Скидка: -${Money.format(receipt.discountMinor)}")
            }
            appendLine("--------------------------")
            appendLine("ИТОГО: ${Money.format(receipt.totalMinor)} TJS (${receipt.paymentMethod.uppercase()})")
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(BrandGreenLight),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = BrandGreen, modifier = Modifier.size(28.dp))
            }
        },
        title = {
            Text(
                text = stringResource(R.string.pos_receipt_title, receipt.receiptNo),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                receipt.customerName?.let { name ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Покупатель", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (receipt.hasPrescription) {
                    StatusBadge(
                        text = "Рецептурный отпуск — фиксируется по закону",
                        bg = AccentRedSoft,
                        fg = AccentRed,
                    )
                }
                receipt.lines.forEach { line ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${line.qtyText}× ${if (lang == AppLocale.RUSSIAN && !line.nameRu.isNullOrBlank()) line.nameRu else line.nameTg}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(text = line.totalText, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(R.string.pos_total), fontWeight = FontWeight.Bold)
                    Text(
                        "${Money.format(receipt.totalMinor)} ${stringResource(R.string.unit_tjs)}",
                        fontWeight = FontWeight.ExtraBold,
                        color = BrandGreenDark,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onShare(receiptText) }) {
                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.pos_share_receipt))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

@Composable
internal fun StatusBadge(
    text: String,
    bg: Color,
    fg: Color,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
    ) {
        Text(
            text = text,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun Banner(
    text: String,
    color: Color,
    onDismiss: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (onDismiss != null) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Filled.Close, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun BuyerDialog(
    currentName: String?,
    anonymousName: String,
    recent: List<String>,
    onSave: (String) -> Unit,
    onPickRecent: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember { mutableStateOf(currentName.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(BrandGreenLight),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Person, contentDescription = null, tint = BrandGreen, modifier = Modifier.size(24.dp))
            }
        },
        title = { Text("Покупатель", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Оставьте поле пустым — чек уйдёт «$anonymousName». Имя необязательно, данные хранятся только на этом устройстве.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("Имя или телефон") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (recent.isNotEmpty()) {
                    Text("Последние покупатели:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        recent.take(8).forEach { name ->
                            AssistChip(
                                onClick = { onPickRecent(name) },
                                label = { Text(name) },
                                leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null, modifier = Modifier.size(15.dp)) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(input) }) {
                Text(if (input.isBlank()) "Применить «$anonymousName»" else "Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

@Composable
private fun CompatibilityDialog(
    report: CompatibilityChecker.Report,
    onDismiss: () -> Unit,
) {
    val (bg, fg) = when (report.level) {
        CompatibilityChecker.Level.OK -> Color(0xFFDCFCE7) to Color(0xFF166534)
        CompatibilityChecker.Level.WARN -> Color(0xFFFEF3C7) to Color(0xFF92400E)
        CompatibilityChecker.Level.DANGER -> Color(0xFFFEE2E2) to Color(0xFF991B1B)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Filled.FactCheck,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(32.dp),
            )
        },
        title = {
            Text(
                text = report.title,
                fontWeight = FontWeight.Bold,
                color = fg,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(shape = RoundedCornerShape(10.dp), color = bg) {
                    Text(
                        text = "Справочная проверка — решение принимает фармацевт или врач.",
                        style = MaterialTheme.typography.labelMedium,
                        color = fg,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                report.details.forEach { line ->
                    Text("• $line", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}
