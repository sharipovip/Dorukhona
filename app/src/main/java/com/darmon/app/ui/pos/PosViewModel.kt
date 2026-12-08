package com.darmon.app.ui.pos

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.core.catalog.MedCategory
import com.darmon.app.core.catalog.MedSort
import com.darmon.app.core.compat.CompatibilityChecker
import com.darmon.app.core.customers.CustomerJournal
import com.darmon.app.core.payments.QrPaymentConfig
import com.darmon.app.core.payments.QrPaymentSettings
import com.darmon.app.core.favorites.FavoritesStore
import com.darmon.app.data.local.PendingLoyaltyRegistration
import com.darmon.app.data.local.LoyaltyPendingRegistrationStore
import com.darmon.app.data.local.dao.StaffDao
import com.darmon.app.data.local.entity.MedicineEntity
import com.darmon.app.data.local.entity.ShiftEntity
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.repository.AuthRepository
import com.darmon.app.data.repository.CartLine
import com.darmon.app.data.repository.CatalogRepository
import com.darmon.app.data.repository.PosItem
import com.darmon.app.data.repository.SalesRepository
import com.darmon.app.data.repository.ShiftSyncRepository
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.remote.LoyaltyRegistration
import com.darmon.app.data.sync.SyncSettings
import com.darmon.app.core.loyalty.LoyaltyCardCode
import com.darmon.app.core.loyalty.LoyaltyCheckDiscount
import com.darmon.app.core.loyalty.DiscountPolicy
import com.darmon.app.data.remote.dto.LoyaltyMonthlySummaryDto
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

enum class PosFilter { ALL, IN_STOCK, OUT_OF_STOCK, PRESCRIPTION, FAVORITE }

data class PosItemUi(
    val id: String,
    val medicine: MedicineEntity,
    val nameTg: String,
    val nameRu: String?,
    val dosage: String?,
    val priceMinor: Long,
    val purchasePriceMinor: Long,
    val stockMilli: Long,
    val nearestExpiry: Long?,
    val isOutOfStock: Boolean,
    val isLowStock: Boolean,
) {
    val priceText: String get() = Money.format(priceMinor)
    val stockText: String get() = Money.formatQty(stockMilli)
}

data class CartLineUi(
    val medicineId: String,
    val nameTg: String,
    val nameRu: String?,
    val dosage: String?,
    val qtyMilli: Long,
    val priceMinor: Long,
    val stockMilli: Long,
) {
    val totalMinor: Long get() = Money.lineTotal(priceMinor, qtyMilli)
    val totalText: String get() = Money.format(totalMinor)
    val qtyText: String get() = Money.formatQty(qtyMilli)
}

data class CompletedReceiptUi(
    val receiptNo: String,
    val pharmacyName: String,
    val paymentMethod: String,
    val lines: List<CartLineUi>,
    val discountMinor: Long,
    val totalMinor: Long,
    val customerName: String? = null,
    val hasPrescription: Boolean = false,
    /** «QR · Душанбе Сити · 992XXXXXXXXX» для безналичной оплаты. */
    val paymentRef: String? = null,
)

data class PosUiState(
    val pharmacyName: String = "",
    val staffName: String = "",
    val query: String = "",
    val activeFilter: PosFilter = PosFilter.ALL,
    /** Выбранная категория «бе ретсепт»; null — обычная витрина/поиск. */
    val activeCategory: String? = null,
    /** Как отсортирован список внутри категории. */
    val sortMode: MedSort = MedSort.DOSE_DESC,
    val results: List<PosItemUi> = emptyList(),
    val selectedDetailItem: PosItemUi? = null,
    val selectedDetailAnalogs: List<PosItemUi> = emptyList(),
    /** Одна ближайшая подсказка, когда поиск с опечаткой ничего не нашёл. */
    val suggestedItem: PosItemUi? = null,
    /** Коммерческие подсказки по прошлым чекам и явным правилам аптеки. */
    val companionSuggestions: List<PosItemUi> = emptyList(),
    val cart: List<CartLineUi> = emptyList(),
    val discountPercent: Int = 0,
    val subtotalMinor: Long = 0,
    val discountMinor: Long = 0,
    val totalMinor: Long = 0,
    val itemsCount: Int = 0,
    val activeShift: ShiftEntity? = null,
    val lastReceipt: CompletedReceiptUi? = null,
    val isSearching: Boolean = false,
    val searchTooShort: Boolean = false,
    val notFound: Boolean = false,
    val needsSetup: Boolean = false,
    val isPaying: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = false,
    /** Имя покупателя для текущей корзины; null = «Покупатель №N» по умолчанию. */
    val customerName: String? = null,
    /** Как будет показан анонимный покупатель («Покупатель №N»). */
    val anonymousBuyerPreview: String = "",
    val recentBuyers: List<String> = emptyList(),
    /** Результат справочной проверки совместимости корзины (диалог). */
    val compatReport: CompatibilityChecker.Report? = null,
    val favorites: Set<String> = emptySet(),
    val staffRole: String = "",
    val orgId: String? = null,
    val loyaltyCustomerId: String? = null,
    val loyaltyLabel: String? = null,
    val loyaltyPhoneLast4: String? = null,
    val loyaltyBasisPoints: Int = 0,
    val loyaltyScope: String? = null,
    val loyaltyPolicyRevision: Long? = null,
    val loyaltyQrForDisplay: String? = null,
    val loyaltyMonthlySummary: List<LoyaltyMonthlySummaryDto> = emptyList(),
    val loyaltyBusy: Boolean = false,
) {
    val totalText: String get() = Money.format(totalMinor)
}

@OptIn(FlowPreview::class)
@HiltViewModel
class PosViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
    private val catalogRepository: CatalogRepository,
    private val salesRepository: SalesRepository,
    private val staffDao: StaffDao,
    private val shiftSyncRepository: ShiftSyncRepository,
    private val loyaltyPendingStore: LoyaltyPendingRegistrationStore,
    private val favoritesStore: FavoritesStore,
    private val customerJournal: CustomerJournal,
    private val qrPaymentSettings: QrPaymentSettings,
    private val supabaseApi: SupabaseCloudApi,
    private val syncSettings: SyncSettings,
) : ViewModel() {

    private val _state = MutableStateFlow(PosUiState())
    val state: StateFlow<PosUiState> = _state.asStateFlow()

    /**
     * Танзимоти QR-пардохт: банк, номи дорухона ва матни QR, ки бонк додааст.
     * Дар дастгоҳ нигоҳ дошта мешавад (ниг. QrPaymentSettings).
     */
    private val _qrConfig = MutableStateFlow(qrPaymentSettings.load())
    val qrConfig: StateFlow<QrPaymentConfig> = _qrConfig.asStateFlow()

    /** Маълумоти QR барои чеки ҷорӣ: «QR · Душанбе Сити · 992XXXXXXXXX». */
    private var qrReference: String? = null
    /** Opaque token only held in memory; never put into a sale, receipt, or log. */
    private var loyaltyQrCode: String? = null
    private var currentOrgId: String? = null
    private data class PendingCardReissue(val customerId: String, val requestId: String, val version: Long, val qr: String)
    private var pendingCardReissue: PendingCardReissue? = null

    fun saveQrConfig(config: QrPaymentConfig) {
        qrPaymentSettings.save(config)
        _qrConfig.value = qrPaymentSettings.load()
        showMessage(localizedContext().getString(R.string.qr_setup_saved), isError = false)
    }

    fun setQrReference(reference: String?) {
        qrReference = reference
    }

    private val queryFlow = MutableStateFlow("")

    private var pharmacyId: String? = null
    private var cashierId: String = ""

    /** Количество, названное голосом: применяется к первому выбранному товару. */
    private var pendingQuantity: Int = 0
    private var cart = Cart()
    private var knownItems = mutableMapOf<String, PosItemUi>()

    init {
        _state.update {
            it.copy(
                favorites = favoritesStore.ids(),
                anonymousBuyerPreview = anonymousBuyerName(),
                recentBuyers = customerJournal.recentNamed(),
            )
        }
        viewModelScope.launch {
            authRepository.sessionFlow.collectLatest { session ->
                val pharm = session.pharmacy
                val staff = session.staff
                pharmacyId = pharm?.id
                cashierId = staff?.id.orEmpty()
                currentOrgId = staff?.orgId
                val shift = if (pharm != null && staff != null) {
                    staffDao.openShift(pharm.id, staff.id)
                } else null

                _state.update {
                    it.copy(
                        pharmacyName = pharm?.name.orEmpty(),
                        staffName = staff?.fullName.orEmpty(),
                        activeShift = shift,
                        staffRole = staff?.role.orEmpty(),
                        orgId = staff?.orgId,
                        needsSetup = pharmacyId == null || cashierId.isBlank(),
                    )
                }
                refreshList(_state.value.query)
            }
        }

        viewModelScope.launch {
            queryFlow.debounce(200).collectLatest { q -> refreshList(q) }
        }
    }

    fun onQueryChange(value: String) {
        _state.update {
            it.copy(
                query = value,
                suggestedItem = null,
                selectedDetailItem = null,
                selectedDetailAnalogs = emptyList(),
                notFound = false,
                searchTooShort = false,
                isSearching = true,
            )
        }
        queryFlow.value = value
    }

    /** Заменить опечатанный запрос названием предложенного препарата. */
    fun applySuggestedSearch() {
        val suggested = _state.value.suggestedItem ?: return
        onQueryChange(suggested.medicine.nameTg)
    }

    /**
     * Раздел «бе ретсепт»: покупатель без рецепта выбирает категорию
     * («дарди сар», «дарди шикам», «дил»…), а не ищет по названию.
     * null — вернуться к обычной витрине и поиску.
     */
    fun onCategoryChange(categoryKey: String?) {
        _state.update { it.copy(activeCategory = categoryKey, query = "") }
        queryFlow.value = ""
        viewModelScope.launch { refreshList("") }
    }

    /** Сортировка: по дозе (самое сильное сверху), по цене, по названию. */
    fun onSortChange(mode: MedSort) {
        if (_state.value.sortMode == mode) return
        _state.update { it.copy(sortMode = mode) }
        viewModelScope.launch { refreshList(_state.value.query) }
    }

    fun onFilterChange(filter: PosFilter) {
        _state.update { it.copy(activeFilter = filter) }
        viewModelScope.launch { refreshList(_state.value.query) }
    }

    private suspend fun refreshList(rawQuery: String) {
        val pharmacy = pharmacyId ?: return
        val query = rawQuery.trim()

        if (query.length == 1) {
            _state.update {
                it.copy(
                    results = emptyList(),
                    suggestedItem = null,
                    notFound = false,
                    searchTooShort = true,
                    isSearching = false,
                )
            }
            return
        }

        _state.update { it.copy(isSearching = true, searchTooShort = false) }

        val category = _state.value.activeCategory
        val rawItems = runCatching {
            when {
                query.isNotEmpty() -> catalogRepository.search(query, pharmacy, limit = 40)
                category != null -> catalogRepository.byCategory(category, pharmacy, otcOnly = true)
                else -> catalogRepository.browse(pharmacy, limit = 80)
            }
        }.getOrElse {
            Timber.w(it, "Ошибка загрузки каталога кассы")
            emptyList()
        }

        val mapped = rawItems.map(::toUi)
        mapped.forEach { knownItems[it.id] = it }

        val filter = _state.value.activeFilter
        val filtered = mapped.filter { item ->
            when (filter) {
                PosFilter.ALL -> true
                PosFilter.IN_STOCK -> !item.isOutOfStock
                PosFilter.OUT_OF_STOCK -> item.isOutOfStock
                PosFilter.PRESCRIPTION -> item.medicine.isPrescription
                PosFilter.FAVORITE -> _state.value.favorites.contains(item.id)
            }
        }

        val notFound = query.length >= 2 && filtered.isEmpty()
        val fuzzySuggestion = if (notFound && rawItems.isEmpty() && query.length >= 3) {
            runCatching { catalogRepository.closestMatch(query, pharmacy)?.let(::toUi) }
                .onFailure { Timber.w(it, "Не удалось подобрать вариант для опечатки") }
                .getOrNull()
        } else null
        fuzzySuggestion?.let { knownItems[it.id] = it }

        val pinnedIds = _state.value.companionSuggestions.map { it.id }.toSet()
        val orderedResults = when {
            // внутри категории действует выбранная сортировка
            query.isEmpty() && category != null -> when (_state.value.sortMode) {
                // «самое высокодозное» — первым, как просил владелец аптеки
                MedSort.DOSE_DESC -> filtered.sortedWith(
                    compareByDescending<PosItemUi> { it.medicine.doseMg }.thenBy { it.nameTg }
                )
                // сначала то, что есть на складе, и самое дешёвое
                MedSort.PRICE_ASC -> filtered.sortedWith(
                    compareBy<PosItemUi> { it.isOutOfStock }.thenBy { it.priceMinor }.thenBy { it.nameTg }
                )
                MedSort.NAME -> filtered.sortedBy { it.nameTg }
            }
            else -> filtered.sortedBy { if (it.id in pinnedIds) 0 else 1 }
        }

        _state.update {
            it.copy(
                results = orderedResults,
                suggestedItem = fuzzySuggestion,
                isSearching = false,
                notFound = notFound,
            )
        }
    }

    fun openMedicineDetails(item: PosItemUi) {
        _state.update {
            it.copy(selectedDetailItem = item, selectedDetailAnalogs = emptyList())
        }
        val pharmacy = pharmacyId ?: return
        viewModelScope.launch {
            val analogs = runCatching {
                catalogRepository.analogsInStock(item.medicine, pharmacy, limit = 10)
            }.getOrDefault(emptyList()).map(::toUi)
            analogs.forEach { knownItems[it.id] = it }
            _state.update { current ->
                if (current.selectedDetailItem?.id == item.id) {
                    current.copy(selectedDetailAnalogs = analogs)
                } else {
                    current
                }
            }
        }
    }

    fun closeMedicineDetails() {
        _state.update { it.copy(selectedDetailItem = null, selectedDetailAnalogs = emptyList()) }
    }

    fun onBarcodeScanned(barcode: String) {
        if (_state.value.isPaying) return
        val pharmacy = pharmacyId ?: return
        viewModelScope.launch {
            val found = runCatching { catalogRepository.findByBarcode(barcode, pharmacy) }.getOrNull()
            if (found == null) {
                showMessage(localizedContext().getString(R.string.pos_barcode_not_found), isError = true)
                return@launch
            }
            val ui = toUi(found)
            knownItems[ui.id] = ui
            onQueryChange(ui.nameTg)
            if (ui.isOutOfStock) {
                openMedicineDetails(ui)
            } else {
                addToCart(ui)
            }
        }
    }

    // ----------------------------------------------------------------- смена
    fun toggleShift() {
        val pharm = pharmacyId ?: return
        if (cashierId.isBlank()) return
        viewModelScope.launch {
            val current = _state.value.activeShift
            val now = System.currentTimeMillis()
            if (current == null) {
                val opened = shiftSyncRepository.open(pharm, cashierId, now)
                _state.update { it.copy(activeShift = opened) }
            } else {
                shiftSyncRepository.close(current, now, 0)
                _state.update { it.copy(activeShift = null) }
            }
        }
    }

    /**
     * Закрыть смену с указанной фактической кассой.
     *
     * Отличие от [toggleShift]: кассир вводит, сколько денег реально в ящике,
     * и это значение уходит в `closing_cash_actual_minor`. Так расхождение
     * перестаёт быть фиктивным нулём и Z-отчёт показывает правду.
     *
     * Чек не отправляется сразу: смена закрывается в локальной базе и ставится
     * в очередь синхронизации ровно как раньше (`ShiftSyncRepository.close`).
     */
    fun closeShiftWithCash(actualCashMinor: Long) {
        val current = _state.value.activeShift ?: return
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            shiftSyncRepository.close(current, now, actualCashMinor)
            _state.update { it.copy(activeShift = null) }
        }
    }

    /**
     * Имя кассира для Z-отчёта.
     *
     * Отчёт печатают и отдают в бухгалтерию: без имени непонятно, кто закрыл
     * смену. Значение уже лежит в состоянии — отдельного запроса не нужно.
     */
    fun currentCashierName(): String = _state.value.staffName

    /**
     * id кассира для Z-отчёта.
     *
     * Нужен, чтобы добрать чеки и возвраты, созданные старым APK без shift_id:
     * отчёт считает их по кассиру с момента открытия смены.
     */
    fun currentCashierId(): String = cashierId

    /**
     * Голосовой поиск: подставить распознанную фразу.
     *
     * Количество (если кассир его назвал — «пять парацетамол») кладётся в
     * pendingQuantity. В корзину ничего не попадает само: сначала человек
     * видит результаты и выбирает нужное лекарство.
     */
    fun applyVoiceQuery(query: String, quantity: Int) {
        pendingQuantity = quantity
        onQueryChange(query)
    }

    // ----------------------------------------------------------------- корзина
    fun addToCart(item: PosItemUi) {
        if (_state.value.isPaying) return
        if (item.isOutOfStock) {
            openMedicineDetails(item)
            return
        }
        knownItems[item.id] = item
        // Если количество назвали голосом («пять парацетамол») — берём его.
        // Работает один раз: дальше корзина ведёт себя как обычно.
        val qtyMilli = if (pendingQuantity > 0) {
            pendingQuantity * Cart.ONE_PACK_MILLI
        } else {
            Cart.ONE_PACK_MILLI
        }
        pendingQuantity = 0
        val line = CartLine(
            medicineId = item.id,
            nameTg = item.nameTg,
            qtyMilli = qtyMilli,
            priceMinor = item.priceMinor,
            purchasePriceMinor = item.purchasePriceMinor,
            nameRu = item.nameRu,
        )
        cart = cart.add(line, item.stockMilli)
        publishCart()
        loadCompanionSuggestions(item)
    }

    /**
     * Сначала предлагает вручную заданные коммерческие сочетания (включая
     * пример «парацетамол → цитрамон», если такой товар есть в каталоге),
     * затем товары, которые реально покупали вместе в этой аптеке.
     * Это не медицинская рекомендация; в выдачу попадают только товары в наличии.
     */
    private fun loadCompanionSuggestions(item: PosItemUi) {
        val pharmacy = pharmacyId ?: return
        viewModelScope.launch {
            val normalized = catalogRepository.normalize(
                listOfNotNull(
                    item.medicine.nameTg,
                    item.medicine.nameRu,
                    item.medicine.activeIngredientTg,
                    item.medicine.activeIngredientRu,
                    item.medicine.searchName,
                ).joinToString(" "),
            )
            val configuredSearches = if (
                listOf("парацетамол", "паратсетамол", "парасетамол").any(normalized::contains)
            ) listOf("цитрамон") else emptyList()

            val configured = configuredSearches.flatMap { term ->
                runCatching { catalogRepository.search(term, pharmacy, limit = 3) }
                    .getOrDefault(emptyList())
            }
            val coPurchasedIds = runCatching {
                salesRepository.frequentlyBoughtWith(pharmacy, item.id, limit = 5)
            }.getOrDefault(emptyList())
            val coPurchased = coPurchasedIds.mapNotNull { id ->
                runCatching { catalogRepository.byId(id, pharmacy) }.getOrNull()
            }

            val suggestions = (configured + coPurchased)
                .distinctBy { it.medicine.id }
                .filter { it.medicine.id != item.id && !it.isOutOfStock }
                .take(5)
                .map(::toUi)
            suggestions.forEach { knownItems[it.id] = it }
            _state.update { it.copy(companionSuggestions = suggestions) }
        }
    }

    fun changeQuantity(medicineId: String, deltaMilli: Long) {
        if (_state.value.isPaying) return
        val stock = knownItems[medicineId]?.stockMilli ?: Long.MAX_VALUE
        cart = cart.changeQty(medicineId, deltaMilli, stock)
        publishCart()
    }

    fun removeFromCart(medicineId: String) {
        if (_state.value.isPaying) return
        cart = cart.remove(medicineId)
        publishCart()
    }

    fun setDiscountPercent(percent: Int) {
        if (_state.value.isPaying) return
        _state.update { it.copy(discountPercent = percent.coerceIn(0, 50)) }
        publishCart()
    }

    fun clearCart() {
        if (_state.value.isPaying) return
        cart = cart.clear()
        _state.update { it.copy(discountPercent = 0, companionSuggestions = emptyList()) }
        publishCart()
    }

    private fun publishCart() {
        val subtotal = cart.totalMinor
        val pct = _state.value.discountPercent
        val manualDiscount = (subtotal * pct) / 100L
        val cardRate = _state.value.loyaltyBasisPoints
        val cardDiscount = if (_state.value.loyaltyCustomerId != null)
            LoyaltyCheckDiscount.amountMinor(subtotal, cardRate, hasOtherDiscount = pct > 0)
        else 0L
        val discount = (manualDiscount + cardDiscount).coerceAtMost(subtotal)
        val finalTotal = (subtotal - discount).coerceAtLeast(0L)

        _state.update {
            it.copy(
                cart = cart.lines.map { line ->
                    val known = knownItems[line.medicineId]
                    CartLineUi(
                        medicineId = line.medicineId,
                        nameTg = line.nameTg,
                        nameRu = known?.nameRu,
                        dosage = known?.medicine?.dosage?.takeIf { it.isNotBlank() },
                        qtyMilli = line.qtyMilli,
                        priceMinor = line.priceMinor,
                        stockMilli = known?.stockMilli ?: Long.MAX_VALUE,
                    )
                },
                subtotalMinor = subtotal,
                discountMinor = discount,
                totalMinor = finalTotal,
                itemsCount = cart.itemsCount,
            )
        }
    }

    fun clearLoyaltyCard() {
        loyaltyQrCode = null
        _state.update { it.copy(loyaltyCustomerId = null, loyaltyLabel = null, loyaltyPhoneLast4 = null,
            loyaltyBasisPoints = 0, loyaltyScope = null, loyaltyPolicyRevision = null, loyaltyMonthlySummary = emptyList()) }
        publishCart()
    }

    fun dismissNewLoyaltyCard() = _state.update { it.copy(loyaltyQrForDisplay = null) }

    fun lookupLoyaltyCard(scanned: String) {
        if (_state.value.isPaying) return
        val code = LoyaltyCardCode.parse(scanned) ?: run {
            showMessage("QR карты имеет неверный формат", isError = true); return
        }
        val pharmacy = pharmacyId ?: return
        val staff = cashierId
        viewModelScope.launch {
            _state.update { it.copy(loyaltyBusy = true) }
            runCatching {
                val token = syncSettings.accessTokenValue()?.takeIf { it.isNotBlank() } ?: error("Нужен вход в сеть")
                supabaseApi.getLoyaltyCheckoutQuote(token, staff, pharmacy, code)
                    ?: error("Карта не найдена или уже отозвана")
            }.onSuccess { quote ->
                loyaltyQrCode = code
                _state.update { it.copy(
                    loyaltyCustomerId = quote.customerId,
                    loyaltyLabel = "${quote.firstName} ${quote.lastName}".trim(),
                    loyaltyPhoneLast4 = quote.phoneLast4,
                    loyaltyBasisPoints = quote.discountBasisPoints,
                    loyaltyScope = quote.cardScope,
                    loyaltyPolicyRevision = quote.policyRevision,
                    loyaltyBusy = false,
                ) }
                publishCart()
                showMessage("Карта найдена. QR не подтверждает личность — проверьте клиента отдельно.", isError = false)
            }.onFailure { error ->
                _state.update { it.copy(loyaltyBusy = false) }
                showMessage(error.message ?: "Не удалось проверить карту онлайн", isError = true)
            }
        }
    }

    fun registerLoyaltyCard(firstName: String, lastName: String, phone: String, consent: Boolean) {
        val pharmacy = pharmacyId ?: return
        val org = currentOrgId ?: return
        if (_state.value.staffRole != "director") {
            showMessage("Карту может зарегистрировать только директор", isError = true); return
        }
        if (!consent) {
            showMessage("Нужно подтвердить согласие клиента", isError = true); return
        }
        viewModelScope.launch {
            _state.update { it.copy(loyaltyBusy = true) }
            runCatching {
                val token = syncSettings.accessTokenValue()?.takeIf { it.isNotBlank() } ?: error("Нужен вход в сеть")
                // Card registration is independent from the discount policy. A
                // pharmacy may issue a card before its director configures a
                // rate; the server validates the scope and stores the card.
                val selectedScope = runCatching {
                    supabaseApi.fetchLoyaltyPolicy(token, org, pharmacy)?.defaultScope
                }.getOrNull()?.takeIf { it in setOf("branch", "network") } ?: "branch"
                val first = firstName.trim()
                val last = lastName.trim()
                val normalizedPhone = phone.trim()
                require(first.length in 1..100 && last.length in 1..100) { "Проверьте имя и фамилию клиента" }
                require(normalizedPhone.matches(Regex("^\\+?[0-9]{7,15}$"))) { "Проверьте номер телефона клиента" }
                val persistedAny = loyaltyPendingStore.loadAny()
                val persisted = persistedAny?.takeIf {
                    it.orgId == org && it.staffId == cashierId && it.pharmacyId == pharmacy
                }
                val pending = persisted?.takeIf {
                    it.firstName == first && it.lastName == last && it.phone == normalizedPhone
                } ?: persistedAny?.let {
                    error("Сначала завершите незавершённую регистрацию предыдущего клиента")
                } ?: PendingLoyaltyRegistration(
                    orgId = org,
                    staffId = cashierId,
                    pharmacyId = pharmacy,
                    customerId = UUID.randomUUID().toString(),
                    qrCode = LoyaltyCardCode.create(),
                    firstName = first,
                    lastName = last,
                    phone = normalizedPhone,
                    scope = selectedScope,
                )
                // Save before the HTTP request. If the response is lost or the
                // process is killed, the next attempt reuses the same UUID and
                // QR, so the server returns duplicate instead of creating a card.
                loyaltyPendingStore.save(pending)
                val result = supabaseApi.registerLoyaltyCustomer(token, LoyaltyRegistration(
                    customerId = pending.customerId, pharmacyId = pharmacy, firstName = pending.firstName,
                    lastName = pending.lastName, phone = pending.phone, scope = pending.scope,
                    qrCode = pending.qrCode, consent = true,
                ))
                check(result in setOf("created", "duplicate"))
                loyaltyPendingStore.clear(pending.customerId)
                pending.qrCode
            }.onSuccess { qr ->
                _state.update { it.copy(loyaltyBusy = false, loyaltyQrForDisplay = qr) }
            }.onFailure { error ->
                _state.update { it.copy(loyaltyBusy = false) }
                showMessage(error.message ?: "Не удалось зарегистрировать карту", isError = true)
            }
        }
    }

    fun reissueSelectedLoyaltyCard(identityChecked: Boolean) {
        val customer = _state.value.loyaltyCustomerId ?: return
        if (_state.value.staffRole != "director" || !identityChecked) {
            showMessage("Перевыпуск доступен директору только после проверки личности клиента", isError = true); return
        }
        viewModelScope.launch {
            _state.update { it.copy(loyaltyBusy = true) }
            runCatching {
                val token = syncSettings.accessTokenValue()?.takeIf { it.isNotBlank() } ?: error("Нужен интернет для перевыпуска")
                val pending = pendingCardReissue?.takeIf { it.customerId == customer } ?: run {
                    val status = supabaseApi.loyaltyCardStatus(token, customer)
                    PendingCardReissue(customer, UUID.randomUUID().toString(), status.version, LoyaltyCardCode.create())
                        .also { pendingCardReissue = it }
                }
                val ack = supabaseApi.reissueLoyaltyCard(token, customer, pending.requestId, pending.version, pending.qr, true)
                check(ack.status in setOf("created", "duplicate")) { "Карта была изменена; сначала выполните поиск заново" }
                pendingCardReissue = null
                pending.qr
            }.onSuccess { qr ->
                loyaltyQrCode = null
                _state.update { it.copy(loyaltyBusy = false, loyaltyQrForDisplay = qr,
                    loyaltyCustomerId = null, loyaltyLabel = null, loyaltyPhoneLast4 = null,
                    loyaltyBasisPoints = 0, loyaltyScope = null, loyaltyPolicyRevision = null,
                    loyaltyMonthlySummary = emptyList()) }
                publishCart()
            }.onFailure { error ->
                _state.update { it.copy(loyaltyBusy = false) }
                showMessage(error.message ?: "Не удалось перевыпустить карту", isError = true)
            }
        }
    }

    fun loadLoyaltyMonthlySummary() {
        val customer = _state.value.loyaltyCustomerId ?: return
        val pharmacy = pharmacyId ?: return
        val staff = cashierId
        if (_state.value.staffRole != "director") {
            showMessage("Сводка доступна только директору", isError = true); return
        }
        viewModelScope.launch {
            _state.update { it.copy(loyaltyBusy = true) }
            runCatching {
                val token = syncSettings.accessTokenValue()?.takeIf { it.isNotBlank() } ?: error("Нужен доступ к сети")
                supabaseApi.getLoyaltyMonthlySummary(token, staff, pharmacy, customer)
            }.onSuccess { rows -> _state.update { it.copy(loyaltyBusy = false, loyaltyMonthlySummary = rows) } }
                .onFailure { error ->
                    _state.update { it.copy(loyaltyBusy = false) }
                    showMessage(error.message ?: "Не удалось загрузить сводку", isError = true)
                }
        }
    }

    // ------------------------------------------------------------------ оплата
    fun checkout(paymentMethod: String) {
        val pharmacy = pharmacyId
        if (pharmacy == null || cashierId.isBlank()) {
            showMessage(localizedContext().getString(R.string.pos_needs_setup), isError = true)
            return
        }
        if (cart.isEmpty || _state.value.isPaying) return

        val checkoutCart = cart
        val snapshotLines = _state.value.cart
        val pharmName = _state.value.pharmacyName
        val buyer = _state.value.customerName?.trim()?.ifBlank { null }
            ?: anonymousBuyerName()
        val buyerIsAnonymous = _state.value.customerName.isNullOrBlank()
        val refForReceipt = if (paymentMethod.equals("qr", ignoreCase = true)) qrReference else null
        val hasRx = checkoutCart.lines.any { line ->
            knownItems[line.medicineId]?.medicine?.isPrescription == true
        }

        val selectedLoyaltyId = _state.value.loyaltyCustomerId
        val selectedLoyaltyQr = loyaltyQrCode
        _state.update { it.copy(isPaying = true) }
        viewModelScope.launch {
            var currentCardRate = 0
            if (selectedLoyaltyId != null) {
                val freshQuote = runCatching {
                    val token = syncSettings.accessTokenValue()?.takeIf { it.isNotBlank() } ?: error("Нет подключения к серверу карт")
                    val code = selectedLoyaltyQr ?: error("QR карты нужно отсканировать заново")
                    supabaseApi.getLoyaltyCheckoutQuote(token, cashierId, pharmacy, code)
                        ?.takeIf { it.customerId == selectedLoyaltyId } ?: error("Карта недействительна или отозвана")
                }.getOrNull()
                if (freshQuote == null) {
                    clearLoyaltyCard()
                    _state.update { it.copy(isPaying = false) }
                    showMessage("Не удалось проверить карту онлайн. Скидка карты снята; нажмите оплату ещё раз без неё.", isError = true)
                    return@launch
                }
                if (freshQuote.policyRevision != _state.value.loyaltyPolicyRevision ||
                    freshQuote.discountBasisPoints != _state.value.loyaltyBasisPoints) {
                    _state.update { it.copy(isPaying = false, loyaltyBasisPoints = freshQuote.discountBasisPoints,
                        loyaltyPolicyRevision = freshQuote.policyRevision) }
                    publishCart()
                    showMessage("Правило скидки изменилось. Проверьте новую сумму и подтвердите оплату ещё раз.", isError = false)
                    return@launch
                }
                currentCardRate = freshQuote.discountBasisPoints
            }
            val subtotalMinor = checkoutCart.totalMinor
            val manualDiscount = (subtotalMinor * _state.value.discountPercent) / 100L
            val loyaltyDiscount = if (selectedLoyaltyId != null)
                LoyaltyCheckDiscount.amountMinor(subtotalMinor, currentCardRate, hasOtherDiscount = manualDiscount > 0)
            else 0L
            val discountMinor = (manualDiscount + loyaltyDiscount).coerceAtMost(subtotalMinor)
            val result = runCatching {
                salesRepository.checkout(
                    pharmacyId = pharmacy,
                    cashierId = cashierId,
                    shiftId = _state.value.activeShift?.id,
                    lines = checkoutCart.toCheckoutLines(),
                    paymentMethod = paymentMethod,
                    allowNegativeStock = false,
                    extraDiscountMinor = discountMinor,
                    customerName = buyer,
                    hasPrescription = hasRx,
                    // QR: в чеке сохраняем банк и телефон клиента (только локально)
                    paymentRef = if (paymentMethod.equals("qr", ignoreCase = true)) qrReference else null,
                    loyaltyCustomerIdForAggregate = selectedLoyaltyId,
                )
            }
            result
                .onSuccess { checkout ->
                    qrReference = null
                    loyaltyQrCode = null
                    cart = cart.clear()
                    if (buyerIsAnonymous) {
                        customerJournal.saleClosedAnonymously()
                    } else {
                        customerJournal.rememberNamed(buyer)
                    }
                    _state.update {
                        it.copy(
                            isPaying = false,
                            discountPercent = 0,
                            loyaltyCustomerId = null,
                            loyaltyLabel = null,
                            loyaltyPhoneLast4 = null,
                            loyaltyBasisPoints = 0,
                            loyaltyScope = null,
                            loyaltyPolicyRevision = null,
                            loyaltyMonthlySummary = emptyList(),
                            customerName = null,
                            anonymousBuyerPreview = anonymousBuyerName(),
                            recentBuyers = customerJournal.recentNamed(),
                            lastReceipt = CompletedReceiptUi(
                                receiptNo = checkout.receiptNo,
                                pharmacyName = pharmName,
                                paymentMethod = paymentMethod,
                                lines = snapshotLines,
                                discountMinor = discountMinor,
                                totalMinor = checkout.totalMinor,
                                customerName = buyer,
                                hasPrescription = hasRx,
                                paymentRef = refForReceipt,
                            ),
                            message = localizedContext().getString(
                                R.string.pos_paid_ok,
                                Money.format(checkout.totalMinor),
                            ),
                            messageIsError = false,
                        )
                    }
                    publishCart()
                    refreshList(_state.value.query)
                }
                .onFailure { error ->
                    qrReference = null
                    Timber.w(error, "Оплата не прошла")
                    _state.update {
                        it.copy(
                            isPaying = false,
                            message = localizedContext().getString(
                                R.string.pos_pay_error,
                                error.message ?: error.javaClass.simpleName,
                            ),
                            messageIsError = true,
                        )
                    }
                }
        }
    }

    // ----------------------------------------------------------------- избранное
    fun toggleFavorite(medicineId: String) {
        val next = favoritesStore.toggle(medicineId)
        _state.update { it.copy(favorites = next) }
        if (_state.value.activeFilter == PosFilter.FAVORITE) {
            viewModelScope.launch { refreshList(_state.value.query) }
        }
    }

    // ----------------------------------------------------------------- покупатель
    fun setCustomerName(rawName: String) {
        val name = rawName.trim()
        _state.update {
            it.copy(
                customerName = name.ifBlank { null },
                recentBuyers = customerJournal.recentNamed(),
            )
        }
    }

    fun clearCustomer() {
        _state.update { it.copy(customerName = null) }
    }

    // ------------------------------------------------------------- совместимость
    /** Справочная проверка корзины (2+ препарата) против дублей МНН и общих групп. */
    fun checkCompatibility() {
        val lines = _state.value.cart
        val medicines = lines.mapNotNull { knownItems[it.medicineId]?.medicine }
        if (medicines.size < 2) {
            _state.update {
                it.copy(
                    compatReport = CompatibilityChecker.Report(
                        level = CompatibilityChecker.Level.OK,
                        title = localizedContext().getString(R.string.compat_too_few),
                        details = emptyList(),
                    ),
                )
            }
            return
        }
        _state.update { it.copy(compatReport = CompatibilityChecker.analyze(medicines, localizedContext())) }
    }

    fun dismissCompatReport() = _state.update { it.copy(compatReport = null) }

    fun dismissReceipt() = _state.update { it.copy(lastReceipt = null) }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    /** Показать сообщение из ресурсов (например, отказ в микрофоне). */
    fun showMessage(isError: Boolean, messageRes: Int) {
        showMessage(localizedContext().getString(messageRes), isError)
    }

    private fun showMessage(text: String, isError: Boolean) {
        _state.update { it.copy(message = text, messageIsError = isError) }
    }

    private fun localizedContext() = AppLocale.contextFor(context, AppLocale.current(context))

    private fun anonymousBuyerName(): String =
        localizedContext().getString(R.string.pos_anonymous_buyer, customerJournal.nextAnonymousNumber())

    private fun toUi(item: PosItem) = PosItemUi(
        id = item.medicine.id,
        medicine = item.medicine,
        nameTg = item.medicine.nameTg,
        nameRu = item.medicine.nameRu,
        dosage = item.medicine.dosage,
        priceMinor = item.priceMinor,
        purchasePriceMinor = item.purchasePriceMinor,
        stockMilli = item.stockMilli,
        nearestExpiry = item.nearestExpiry,
        isOutOfStock = item.isOutOfStock,
        isLowStock = item.isLowStock,
    )
}
