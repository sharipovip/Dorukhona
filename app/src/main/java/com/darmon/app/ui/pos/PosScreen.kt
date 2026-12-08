package com.darmon.app.ui.pos

import androidx.compose.foundation.layout.imePadding

import com.darmon.app.ui.components.keyboardAwareField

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager
import com.darmon.app.R
import com.darmon.app.ui.components.CenterCardDialog
import com.darmon.app.ui.components.CompactSearchField
import com.darmon.app.ui.voice.VoiceSearchDialog
import com.darmon.app.ui.voice.isVoiceSearchAvailable
import com.darmon.app.ui.components.LanguageToggleButton
import com.darmon.app.ui.components.ScreenTitleRow
import com.darmon.app.core.AppLocale
import com.darmon.app.core.DrugText
import com.darmon.app.core.compat.CompatibilityChecker
import com.darmon.app.core.localizedDescription
import com.darmon.app.core.localizedIngredient
import com.darmon.app.core.localizedForm
import com.darmon.app.core.primaryName
import com.darmon.app.core.secondaryName
import com.darmon.app.data.local.model.Money
import com.darmon.app.ui.sync.SyncStatusTopBarAction
import com.darmon.app.ui.theme.AccentAmber
import com.darmon.app.ui.theme.AccentAmberSoft
import com.darmon.app.ui.theme.AccentRed
import com.darmon.app.ui.theme.AccentRedSoft
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenDark
import com.darmon.app.ui.theme.BrandGreenLight

/** Что показываем вместо суммы, когда кассир скрыл цены. */
private const val MASKED_PRICE = "•••"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PosScreen(
    modifier: Modifier = Modifier,
    viewModel: PosViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lang by AppLocale.localeFlow.collectAsStateWithLifecycle()
    var showBuyerDialog by remember { mutableStateOf(false) }
    var loyaltyDialogOpen by remember { mutableStateOf(false) }
    var loyaltyRegistrationOpen by remember { mutableStateOf(false) }
    var scannerOpen by remember { mutableStateOf(false) }
    // QR-пардохт: экрани QR ва танзимоти он
    var qrDialogOpen by rememberSaveable { mutableStateOf(false) }
    // Z-отчёт: открывается из шапки кассы. Данные только читаются.
    var shiftReportOpen by rememberSaveable { mutableStateOf(false) }
    // Голосовой поиск: разрешение спрашиваем только по нажатию микрофона.
    var voiceDialogOpen by rememberSaveable { mutableStateOf(false) }
    var voiceUnavailable by remember { mutableStateOf(false) }
    // Показываем голосовой поиск только если телефон умеет распознавать речь —
    // иначе микрофон вводил бы в заблуждение.
    val voiceAvailable = remember(context) { isVoiceSearchAvailable(context) }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            voiceDialogOpen = true
        } else {
            // Отказ — не ошибка: поиск остаётся текстовым, просто сообщаем.
            viewModel.showMessage(true, R.string.voice_permission_denied)
        }
    }
    val shiftReportViewModel: ShiftReportViewModel = hiltViewModel()
    val shiftReportState by shiftReportViewModel.state.collectAsStateWithLifecycle()
    var qrSetupOpen by rememberSaveable { mutableStateOf(false) }
    // Скрыть суммы на экране (клиент смотрит на кассу). Живёт только в этой
    // сессии экрана — после перезапуска цены снова видны.
    var hidePrices by rememberSaveable { mutableStateOf(false) }
    val qrConfig by viewModel.qrConfig.collectAsStateWithLifecycle()
    LaunchedEffect(state.loyaltyQrForDisplay) {
        if (state.loyaltyQrForDisplay != null) loyaltyRegistrationOpen = false
    }

    if (scannerOpen) {
        BarcodeScannerDialog(
            onResult = { code ->
                scannerOpen = false
                if (com.darmon.app.core.loyalty.LoyaltyCardCode.parse(code) != null) {
                    viewModel.lookupLoyaltyCard(code)
                } else {
                    viewModel.onBarcodeScanned(code)
                }
            },
            onDismiss = { scannerOpen = false },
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

    if (qrDialogOpen) {
        QrPaymentDialog(
            config = qrConfig,
            amountText = "${Money.format(state.totalMinor)} ${stringResource(R.string.unit_tjs)}",
            onConfirm = { phone ->
                qrDialogOpen = false
                // Оплата возможна и без QR-кода, если в танзимот вошёл только
                // номер карты — тогда чек закрывается по переводу на карту.
                if (qrConfig.isReady || qrConfig.cardForSelectedBank().isNotBlank()) {
                    viewModel.setQrReference(qrConfig.reference(phone))
                    viewModel.checkout("qr")
                }
            },
            onDismiss = { qrDialogOpen = false },
            onOpenSettings = {
                qrDialogOpen = false
                qrSetupOpen = true
            },
        )
    }

    if (qrSetupOpen) {
        QrSetupDialog(
            config = qrConfig,
            onSave = { config ->
                viewModel.saveQrConfig(config)
                qrSetupOpen = false
            },
            onDismiss = { qrSetupOpen = false },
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

    if (loyaltyDialogOpen) {
        LoyaltyCardDialog(
            customerName = state.loyaltyLabel,
            phoneLast4 = state.loyaltyPhoneLast4,
            discountBasisPoints = state.loyaltyBasisPoints,
            cardScope = state.loyaltyScope,
            director = state.staffRole == "director",
            busy = state.loyaltyBusy,
            summary = state.loyaltyMonthlySummary,
            onScan = { loyaltyDialogOpen = false; scannerOpen = true },
            onRegister = { loyaltyDialogOpen = false; loyaltyRegistrationOpen = true },
            onSummary = viewModel::loadLoyaltyMonthlySummary,
            onReissue = viewModel::reissueSelectedLoyaltyCard,
            onClear = viewModel::clearLoyaltyCard,
            onDismiss = { loyaltyDialogOpen = false },
        )
    }
    if (loyaltyRegistrationOpen) {
        LoyaltyRegistrationDialog(
            busy = state.loyaltyBusy,
            onSave = { first, last, phone, consent ->
                viewModel.registerLoyaltyCard(first, last, phone, consent)
            },
            onDismiss = { loyaltyRegistrationOpen = false },
        )
    }
    state.loyaltyQrForDisplay?.let { qr ->
        LoyaltyQrCardDialog(qrCode = qr, onDismiss = viewModel::dismissNewLoyaltyCard)
    }

    if (shiftReportOpen) {
        ShiftReportDialog(
            report = shiftReportState.report,
            loading = shiftReportState.loading,
            errorRes = shiftReportState.errorRes,
            shiftOpen = shiftReportState.shiftOpen,
            shift = state.activeShift,
            pharmacyName = state.pharmacyName,
            cashierName = viewModel.currentCashierName(),
            onCloseShift = { actualCashMinor ->
                // Смена закрывается тем же репозиторием, что и раньше; добавляется
                // только фактическая касса, чтобы расхождение было настоящим.
                viewModel.closeShiftWithCash(actualCashMinor)
                shiftReportOpen = false
            },
            onDismiss = { shiftReportOpen = false },
        )
    }

    // Нет системного распознавания речи (нет сервисов Google): подсказываем,
    // что делать, но не мешаем работать. Показывается один раз на экране.
    LaunchedEffect(voiceUnavailable) {
        if (voiceUnavailable) {
            viewModel.showMessage(true, R.string.voice_unavailable)
            voiceUnavailable = false
        }
    }

    if (voiceDialogOpen) {
        VoiceSearchDialog(
            onDismiss = { voiceDialogOpen = false },
            onAccept = { parsed ->
                voiceDialogOpen = false
                viewModel.applyVoiceQuery(parsed.query, if (parsed.quantity > 0) parsed.quantity else 0)
            },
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
                    // Название аптеки — на одной строке с разделом (не под ним).
                    ScreenTitleRow(
                        title = stringResource(R.string.pos_title),
                        pharmacyName = state.pharmacyName,
                    )
                },
                actions = {
                    // Смена: как раньше — с надписью «Открыть смену» / «Закрыть смену»
                    val shiftOpen = state.activeShift != null
                    Surface(
                        onClick = viewModel::toggleShift,
                        shape = RoundedCornerShape(16.dp),
                        color = if (shiftOpen) BrandGreenLight else AccentAmberSoft,
                        modifier = Modifier.height(30.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = if (shiftOpen) Icons.Filled.StopCircle else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = if (shiftOpen) BrandGreen else AccentAmber,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = stringResource(
                                    if (shiftOpen) R.string.pos_shift_close else R.string.pos_shift_open,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (shiftOpen) BrandGreenDark else AccentAmber,
                                maxLines = 1,
                            )
                        }
                    }
                    // Воздух между сменой и иконками
                    // Z-отчёт по смене: небольшой значок рядом со сменой.
                    IconButton(
                        onClick = {
                            shiftReportViewModel.load(state.activeShift, viewModel.currentCashierId())
                            shiftReportOpen = true
                        },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Assessment,
                            contentDescription = stringResource(R.string.shift_report_title_z),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    // Скрыть/показать цены одним касанием — маленькая кнопка,
                    // чтобы клиент не видел суммы на экране.
                    IconButton(
                        onClick = { hidePrices = !hidePrices },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = if (hidePrices) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = stringResource(
                                if (hidePrices) R.string.pos_show_prices else R.string.pos_hide_prices,
                            ),
                            tint = if (hidePrices) AccentAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    // Синхронизация: только иконка состояния (подробности — в шторке)
                    SyncStatusTopBarAction()
                    // Отступ между «облачком» и языком — как просили
                    Spacer(Modifier.width(6.dp))
                    // Язык: «ТҶ» / «РУ» — переключение прямо из шапки
                    LanguageToggleButton()
                    Spacer(Modifier.width(4.dp))
                },
            )
        },
        bottomBar = {
            CartPanel(
                state = state,
                lang = lang,
                hidePrices = hidePrices,
                onDiscountChange = viewModel::setDiscountPercent,
                onIncrease = { id -> viewModel.changeQuantity(id, Cart.ONE_PACK_MILLI) },
                onDecrease = { id -> viewModel.changeQuantity(id, -Cart.ONE_PACK_MILLI) },
                onRemove = viewModel::removeFromCart,
                onClear = viewModel::clearCart,
                onPay = viewModel::checkout,
                onQrPay = { qrDialogOpen = true },
                onEditBuyer = { showBuyerDialog = true },
                onOpenLoyalty = { loyaltyDialogOpen = true },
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
            state.message?.let { text ->
                Banner(
                    text = text,
                    color = if (state.messageIsError) MaterialTheme.colorScheme.error else BrandGreen,
                    onDismiss = viewModel::dismissMessage,
                )
            }

            // Поисковая строка + быстрая кнопка сканера штрихкодов
            CompactSearchField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                placeholder = stringResource(R.string.pos_search_hint),
                onScan = { scannerOpen = true },
                onVoice = if (!voiceAvailable) null else {
                    {
                    when {
                        !isVoiceSearchAvailable(context) -> voiceUnavailable = true
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO,
                        ) == PackageManager.PERMISSION_GRANTED -> voiceDialogOpen = true
                        else -> micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                    }
                },
                scanDescription = stringResource(R.string.pos_scan),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )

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
                    label = stringResource(R.string.pos_favorites),
                    onClick = { viewModel.onFilterChange(PosFilter.FAVORITE) },
                )
            }

            // «Бе ретсепт»: категории для покупателя без рецепта
            CategoryChipsRow(
                selected = state.activeCategory,
                onSelect = viewModel::onCategoryChange,
            )

            // Сортировка внутри категории: доза / цена / название
            if (state.activeCategory != null) {
                SortChipsRow(
                    selected = state.sortMode,
                    onSelect = viewModel::onSortChange,
                )
            }

            if (state.searchTooShort) Hint(stringResource(R.string.pos_search_min))

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (state.notFound) {
                    item(key = "no-results") {
                        val candidate = state.suggestedItem
                        if (candidate == null) {
                            Hint(stringResource(R.string.pos_no_results))
                        } else {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = BrandGreenLight.copy(alpha = 0.55f)),
                                border = BorderStroke(1.dp, BrandGreen.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        stringResource(R.string.pos_possible_match_title, candidate.medicine.primaryName(lang)),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    OutlinedButton(
                                        onClick = viewModel::applySuggestedSearch,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(5.dp))
                                        Text(stringResource(R.string.pos_possible_match_button, candidate.medicine.primaryName(lang)))
                                    }
                                }
                            }
                        }
                    }
                }

                if (state.companionSuggestions.isNotEmpty()) {
                    item(key = "smart-companions") {
                        CompanionSuggestionsBlock(
                            hidePrices = hidePrices,
                            items = state.companionSuggestions,
                            lang = lang,
                            onAdd = viewModel::addToCart,
                        )
                    }
                }

                items(state.results, key = { it.id }) { item ->
                    SearchResultCard(
                        item = item,
                        hidePrices = hidePrices,
                        lang = lang,
                        inCartMilli = state.cart.firstOrNull { it.medicineId == item.id }?.qtyMilli ?: 0,
                        isFavorite = state.favorites.contains(item.id),
                        onToggleFavorite = { viewModel.toggleFavorite(item.id) },
                        onAdd = { viewModel.addToCart(item) },
                        onInspect = { viewModel.openMedicineDetails(item) },
                    )
                }
            }
        }
    }

    state.selectedDetailItem?.let { selected ->
        MedicineDetailsCard(
            item = selected,
            analogs = state.selectedDetailAnalogs,
            lang = lang,
            onAdd = { medicine ->
                viewModel.addToCart(medicine)
                viewModel.closeMedicineDetails()
            },
            onDismiss = viewModel::closeMedicineDetails,
        )
    }
}

@Composable
private fun PosFilterChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.height(32.dp),
        shape = CircleShape,
        color = if (selected) BrandGreenLight else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (selected) BrandGreen.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) BrandGreenDark else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SearchResultCard(
    item: PosItemUi,
    hidePrices: Boolean,
    lang: String,
    inCartMilli: Long,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onAdd: () -> Unit,
    onInspect: () -> Unit,
) {
    val title = item.medicine.primaryName(lang)
    val stockColor = when {
        item.isOutOfStock -> AccentRed
        item.isLowStock -> AccentAmber
        else -> BrandGreen
    }
    // Статус наличия — иконкой (текст «Доступно/Нет в наличии» остался только
    // в подробностях и в описании для TalkBack), чтобы строка была низкой.
    val stockIcon = when {
        item.isOutOfStock -> Icons.Filled.Cancel
        item.isLowStock -> Icons.Filled.Warning
        else -> Icons.Filled.Inventory2
    }
    val stockDescription = when {
        item.isOutOfStock -> stringResource(R.string.pos_out_of_stock)
        item.isLowStock -> stringResource(R.string.pos_low_stock)
        else -> stringResource(R.string.pos_in_stock)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onInspect),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = if (inCartMilli > 0) BorderStroke(1.dp, BrandGreen.copy(alpha = 0.7f)) else null,
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    DrugText.shortDose(item.dosage)?.let { dose ->
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = dose,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    if (item.medicine.isPrescription) {
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.pos_rx_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentRed,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = stockIcon,
                        contentDescription = stockDescription,
                        tint = stockColor,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = item.stockText,
                        style = MaterialTheme.typography.labelSmall,
                        color = stockColor,
                        maxLines = 1,
                    )
                    if (inCartMilli > 0) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.pos_selected_count, Money.formatQty(inCartMilli)),
                            style = MaterialTheme.typography.labelSmall,
                            color = BrandGreenDark,
                            maxLines = 1,
                        )
                    }
                }
            }

            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = if (isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                    contentDescription = stringResource(R.string.pos_favorites),
                    tint = if (isFavorite) Color(0xFFE7A614) else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
            }
            Text(
                text = if (hidePrices) MASKED_PRICE else item.priceText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = BrandGreenDark,
                maxLines = 1,
            )
            // Добавление: кнопка заметная, но компактная — по просьбе
            // владельца уменьшена (40 → 34 dp), чтобы в строку влезало больше.
            FilledIconButton(
                onClick = if (item.isOutOfStock) onInspect else onAdd,
                modifier = Modifier.size(34.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (item.isOutOfStock) BrandGreenLight else BrandGreen,
                    contentColor = if (item.isOutOfStock) BrandGreenDark else Color.White,
                ),
            ) {
                Icon(
                    imageVector = if (item.isOutOfStock) Icons.Filled.AutoAwesome else Icons.Filled.Add,
                    contentDescription = stringResource(if (item.isOutOfStock) R.string.reference_analogs else R.string.pos_add),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * Карточка препарата — по центру экрана, с анимацией появления.
 *
 * Раньше это была выдвижная шторка снизу: она прижималась к нижней навигации
 * и спорила с ней, а нажатие на препарат открывало блок «где-то внизу».
 * Теперь карточка компактная, по центру, появляется с ростом от 90 %,
 * а список под ней не сдвигается.
 */
@Composable
private fun MedicineDetailsCard(
    item: PosItemUi,
    analogs: List<PosItemUi>,
    lang: String,
    onAdd: (PosItemUi) -> Unit,
    onDismiss: () -> Unit,
) {
    CenterCardDialog(onDismiss = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Шапка карточки
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.medicine.primaryName(lang),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                )
                item.medicine.secondaryName(lang)?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (item.medicine.isPrescription) {
                StatusBadge(stringResource(R.string.pos_rx_badge), AccentRedSoft, AccentRed)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .imePadding().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DetailInfoRow(
                    stringResource(R.string.pos_active_ingredient),
                    item.medicine.localizedIngredient(lang),
                )
                DetailInfoRow(
                    stringResource(R.string.pos_dosage),
                    DrugText.formAndDose(item.medicine.localizedForm(lang), item.medicine.dosage),
                )
                DetailInfoRow(
                    stringResource(R.string.pos_manufacturer),
                    listOfNotNull(item.medicine.manufacturer, item.medicine.country)
                        .joinToString(" · ").ifBlank { null },
                )
                DetailInfoRow(
                    stringResource(R.string.pos_barcode_registry),
                    listOfNotNull(item.medicine.barcode, item.medicine.registryNumber)
                        .joinToString(" · ").ifBlank { null },
                )
                DetailInfoRow(
                    stringResource(R.string.pos_stock, item.stockText),
                    "${item.priceText} ${stringResource(R.string.unit_tjs)}",
                )
                item.medicine.localizedDescription(lang)?.takeIf { it.isNotBlank() }?.let {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 3.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                if (analogs.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 3.dp))
                    Text(
                        stringResource(R.string.pos_analogs_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = BrandGreenDark,
                    )
                    Text(
                        stringResource(R.string.pos_analogs_auto_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    analogs.forEach { analog ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    analog.medicine.primaryName(lang),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    analog.priceText + " " + stringResource(R.string.unit_tjs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { onAdd(analog) }) {
                                Text(stringResource(R.string.pos_add), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            // Действия — внизу карточки
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!item.isOutOfStock) {
                    Button(
                        onClick = { onAdd(item) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            stringResource(R.string.pos_add) + " · " + item.priceText + " " +
                                stringResource(R.string.unit_tjs),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = if (item.isOutOfStock) Modifier.weight(1f) else Modifier,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(stringResource(R.string.action_close), style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun DetailInfoRow(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CompanionSuggestionsBlock(
    hidePrices: Boolean,
    items: List<PosItemUi>,
    lang: String,
    onAdd: (PosItemUi) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = BrandGreenLight.copy(alpha = 0.42f)),
        border = BorderStroke(1.dp, BrandGreen.copy(alpha = 0.24f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = BrandGreen, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Column {
                    Text(
                        stringResource(R.string.pos_companions_title),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = BrandGreenDark,
                    )
                    Text(
                        stringResource(R.string.pos_companions_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items.forEach { item ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        Row(
                            modifier = Modifier
                                .width(190.dp)
                                .padding(start = 8.dp, end = 2.dp, top = 3.dp, bottom = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.medicine.primaryName(lang),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (hidePrices) MASKED_PRICE
                                    else "${item.priceText} ${stringResource(R.string.unit_tjs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onAdd(item) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.pos_add), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CartPanel(
    state: PosUiState,
    lang: String,
    hidePrices: Boolean,
    onDiscountChange: (Int) -> Unit,
    onIncrease: (String) -> Unit,
    onDecrease: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    onPay: (String) -> Unit,
    onQrPay: () -> Unit,
    onEditBuyer: () -> Unit,
    onOpenLoyalty: () -> Unit,
    onClearBuyer: () -> Unit,
    onCheckCompat: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }

    Surface(
        tonalElevation = 5.dp,
        shadowElevation = 6.dp,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Surface(
                onClick = { expanded = !expanded },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 12.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Одна строка: что в чеке · итог · быстрая оплата · развернуть.
                    Text(
                        text = if (state.cart.isEmpty()) {
                            stringResource(R.string.pos_cart_title)
                        } else {
                            stringResource(R.string.pos_cart_summary, state.itemsCount)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = if (hidePrices) MASKED_PRICE
                        else "${state.totalText} ${stringResource(R.string.unit_tjs)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (state.cart.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else BrandGreenDark,
                        maxLines = 1,
                    )
                    if (state.cart.isNotEmpty()) {
                        // Не оплачиваем одним касанием: открываем способы оплаты,
                        // иначе кассир может случайно закрыть чек «наличными».
                        IconButton(
                            onClick = { expanded = true },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = stringResource(R.string.pos_open_payment),
                                tint = BrandGreen,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = stringResource(
                            if (expanded) R.string.pos_cart_collapse else R.string.pos_cart_expand,
                        ),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    if (state.cart.isEmpty()) {
                        Text(
                            stringResource(R.string.pos_cart_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                onClick = onClear,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(stringResource(R.string.pos_clear_cart), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    // Customer selection remains available, but is hidden while the panel is collapsed.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                .clickable(onClick = onEditBuyer)
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Person, contentDescription = null, tint = BrandGreenDark, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = state.customerName
                                    ?: state.anonymousBuyerPreview.takeIf { it.isNotBlank() }
                                    ?: stringResource(R.string.pos_customer),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (state.customerName != null) {
                                IconButton(onClick = onClearBuyer, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.pos_reset_customer), modifier = Modifier.size(15.dp))
                                }
                            } else {
                                Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(15.dp))
                            }
                        }
                        OutlinedButton(onClick = onOpenLoyalty, enabled = !state.loyaltyBusy && !state.isPaying,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                            Icon(Icons.Filled.QrCodeScanner, contentDescription = stringResource(R.string.loyalty_card_title), modifier = Modifier.size(16.dp))
                        }
                        if (state.cart.size >= 2) {
                            FilledTonalButton(
                                onClick = onCheckCompat,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Filled.FactCheck, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.pos_check_compatibility), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    if (state.cart.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.pos_discount),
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
                        if (state.loyaltyCustomerId != null) {
                            Text(
                                stringResource(
                                    if (state.discountPercent > 0) R.string.loyalty_card_not_applied else R.string.loyalty_card_applied,
                                    if (state.discountPercent > 0) state.discountPercent else state.loyaltyBasisPoints / 100,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 112.dp)
                                .padding(vertical = 3.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            items(state.cart, key = { it.medicineId }) { line ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = if (lang == AppLocale.RUSSIAN && !line.nameRu.isNullOrBlank()) line.nameRu else line.nameTg,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (hidePrices) {
                                                "${line.qtyText} × $MASKED_PRICE"
                                            } else {
                                                "${line.qtyText} × ${Money.format(line.priceMinor)}" +
                                                    (DrugText.shortDose(line.dosage)?.let { " · $it" } ?: "")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(onClick = { onDecrease(line.medicineId) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.action_less), modifier = Modifier.size(16.dp))
                                    }
                                    Text(line.qtyText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                                    IconButton(onClick = { onIncrease(line.medicineId) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.action_more), modifier = Modifier.size(16.dp))
                                    }
                                    Text(
                                        text = if (hidePrices) MASKED_PRICE else line.totalText,
                                        modifier = Modifier.padding(start = 4.dp),
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.bodySmall,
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
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Button(
                                onClick = { onPay("cash") },
                                enabled = !state.isPaying,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 8.dp),
                            ) { Text(stringResource(R.string.pos_pay_cash), style = MaterialTheme.typography.labelMedium) }
                            FilledTonalButton(
                                onClick = { onPay("card") },
                                enabled = !state.isPaying,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 8.dp),
                            ) { Text(stringResource(R.string.pos_pay_card), style = MaterialTheme.typography.labelMedium) }
                            OutlinedButton(
                                onClick = { onQrPay() },
                                enabled = !state.isPaying,
                                modifier = Modifier.weight(0.8f),
                                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 8.dp),
                            ) { Text(stringResource(R.string.pos_pay_qr), style = MaterialTheme.typography.labelMedium) }
                        }
                    }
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
    val receiptHeading = stringResource(R.string.pos_receipt_heading, receipt.pharmacyName)
    val receiptNumber = stringResource(R.string.pos_receipt_number, receipt.receiptNo)
    val buyerLabel = receipt.customerName?.let { stringResource(R.string.pos_receipt_buyer, it) }
    val rxLabel = stringResource(R.string.pos_receipt_prescription)
    val qrRefLabel = receipt.paymentRef?.let { stringResource(R.string.qr_pay_receipt_ref, it) }
    val discountLabel = stringResource(R.string.pos_receipt_discount, Money.format(receipt.discountMinor))
    val receiptPaymentLabel = when (receipt.paymentMethod.lowercase()) {
        "cash" -> stringResource(R.string.pos_payment_cash_label)
        "card" -> stringResource(R.string.pos_payment_card_label)
        "qr" -> stringResource(R.string.pos_payment_qr_label)
        else -> receipt.paymentMethod.uppercase()
    }
    val totalLabel = stringResource(
        R.string.pos_receipt_total,
        Money.format(receipt.totalMinor),
        receiptPaymentLabel,
        stringResource(R.string.unit_tjs),
    )
    val receiptText = remember(receipt, lang, receiptHeading, receiptNumber, buyerLabel, rxLabel, qrRefLabel, discountLabel, totalLabel) {
        buildString {
            appendLine(receiptHeading)
            appendLine(receiptNumber)
            buyerLabel?.let { appendLine(it) }
            if (receipt.hasPrescription) appendLine(rxLabel)
            qrRefLabel?.let { appendLine(it) }
            appendLine("--------------------------")
            receipt.lines.forEach { line ->
                val name = if (lang == AppLocale.RUSSIAN && !line.nameRu.isNullOrBlank()) line.nameRu else line.nameTg
                appendLine("$name: ${line.qtyText} × ${Money.format(line.priceMinor)} = ${line.totalText}")
            }
            if (receipt.discountMinor > 0) appendLine(discountLabel)
            appendLine("--------------------------")
            appendLine(totalLabel)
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
                        Text(stringResource(R.string.pos_customer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                }
                qrRefLabel?.let { label ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            stringResource(R.string.pos_payment_qr_label),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            receipt.paymentRef.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                        )
                    }
                }
                if (receipt.hasPrescription) {
                    StatusBadge(
                        text = stringResource(R.string.pos_prescription_legal),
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
        title = { Text(stringResource(R.string.pos_customer), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.pos_buyer_hint, anonymousName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(stringResource(R.string.pos_buyer_name_phone)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                )
                if (recent.isNotEmpty()) {
                    Text(stringResource(R.string.pos_buyer_recent), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                Text(
                    if (input.isBlank()) stringResource(R.string.pos_buyer_apply, anonymousName)
                    else stringResource(R.string.pos_buyer_save),
                )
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
                        text = stringResource(R.string.pos_compat_disclaimer),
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
