package com.darmon.app.ui.pos

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darmon.app.R
import com.darmon.app.data.local.dao.StaffDao
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.repository.CartLine
import com.darmon.app.data.repository.CatalogRepository
import com.darmon.app.data.repository.PosItem
import com.darmon.app.data.repository.SalesRepository
import com.darmon.app.data.sync.SyncSettings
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
import javax.inject.Inject

/** Препарат в списке поиска — только то, что нужно экрану. */
data class PosItemUi(
    val id: String,
    val nameTg: String,
    val nameRu: String?,
    val dosage: String?,
    val priceMinor: Long,
    val stockMilli: Long,
    val isOutOfStock: Boolean,
    val isLowStock: Boolean,
) {
    val priceText: String get() = Money.format(priceMinor)
    val stockText: String get() = Money.formatQty(stockMilli)
}

data class CartLineUi(
    val medicineId: String,
    val nameTg: String,
    val qtyMilli: Long,
    val priceMinor: Long,
    val stockMilli: Long,
) {
    val totalMinor: Long get() = Money.lineTotal(priceMinor, qtyMilli)
    val totalText: String get() = Money.format(totalMinor)
    val qtyText: String get() = Money.formatQty(qtyMilli)
}

data class PosUiState(
    val query: String = "",
    val results: List<PosItemUi> = emptyList(),
    val analogs: List<PosItemUi> = emptyList(),
    val analogForName: String? = null,
    val cart: List<CartLineUi> = emptyList(),
    val totalMinor: Long = 0,
    val itemsCount: Int = 0,
    val isSearching: Boolean = false,
    val searchTooShort: Boolean = false,
    val notFound: Boolean = false,
    val needsSetup: Boolean = false,
    val isPaying: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = false,
) {
    val totalText: String get() = Money.format(totalMinor)
}

@OptIn(FlowPreview::class)
@HiltViewModel
class PosViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalogRepository: CatalogRepository,
    private val salesRepository: SalesRepository,
    private val staffDao: StaffDao,
    private val syncSettings: SyncSettings,
) : ViewModel() {

    private val _state = MutableStateFlow(PosUiState())
    val state: StateFlow<PosUiState> = _state.asStateFlow()

    private val queryFlow = MutableStateFlow("")

    private var pharmacyId: String? = null
    private var cashierId: String = ""
    private var cart = Cart()

    init {
        viewModelScope.launch {
            pharmacyId = syncSettings.pharmacyIdValue()
            cashierId = staffDao.current()?.id.orEmpty()
            _state.update { it.copy(needsSetup = pharmacyId == null || cashierId.isBlank()) }
        }

        // Поиск с задержкой: кассир печатает быстро, запрос к базе делаем
        // только когда он остановился на 250 мс. Иначе на каждом символе
        // выполнялся бы полный поиск по 100 000 препаратов.
        viewModelScope.launch {
            queryFlow.debounce(250).collectLatest { query -> runSearch(query) }
        }
    }

    // ------------------------------------------------------------------ поиск
    fun onQueryChange(value: String) {
        _state.update { it.copy(query = value) }
        queryFlow.value = value
    }

    private suspend fun runSearch(rawQuery: String) {
        val query = rawQuery.trim()
        val pharmacy = pharmacyId

        if (query.length < 2 || pharmacy == null) {
            _state.update {
                it.copy(
                    results = emptyList(),
                    analogs = emptyList(),
                    analogForName = null,
                    notFound = false,
                    searchTooShort = query.isNotEmpty() && query.length < 2,
                    isSearching = false,
                )
            }
            return
        }

        _state.update { it.copy(isSearching = true, searchTooShort = false) }
        val found = runCatching { catalogRepository.search(query, pharmacy, limit = 30) }
            .getOrElse {
                Timber.w(it, "Поиск не удался")
                emptyList()
            }

        _state.update {
            it.copy(
                results = found.map(::toUi),
                isSearching = false,
                notFound = found.isEmpty(),
            )
        }
    }

    /** Кассир нажал на препарат, которого нет — показываем аналоги, которые есть. */
    fun onShowAnalogs(item: PosItemUi) {
        val pharmacy = pharmacyId ?: return
        viewModelScope.launch {
            val analogs = runCatching { catalogRepository.analogsInStock(item.id, pharmacy) }
                .getOrElse { emptyList() }
            _state.update {
                it.copy(analogs = analogs.map(::toUi), analogForName = item.nameTg)
            }
        }
    }

    fun onBarcodeScanned(barcode: String) {
        val pharmacy = pharmacyId ?: return
        viewModelScope.launch {
            val found = runCatching { catalogRepository.findByBarcode(barcode, pharmacy) }.getOrNull()
            if (found == null) {
                showMessage(context.getString(R.string.pos_barcode_not_found), isError = true)
                return@launch
            }
            _state.update { it.copy(query = found.medicine.nameTg) }
            addToCart(toUi(found))
        }
    }

    // ----------------------------------------------------------------- корзина
    fun addToCart(item: PosItemUi) {
        if (item.isOutOfStock) {
            onShowAnalogs(item)
            return
        }
        val line = CartLine(
            medicineId = item.id,
            nameTg = item.nameTg,
            qtyMilli = Cart.ONE_PACK_MILLI,
            priceMinor = item.priceMinor,
        )
        cart = cart.add(line, item.stockMilli)
        publishCart()
    }

    fun changeQuantity(medicineId: String, deltaMilli: Long) {
        val stock = _state.value.cart.firstOrNull { it.medicineId == medicineId }?.stockMilli ?: 0
        cart = cart.changeQty(medicineId, deltaMilli, stock)
        publishCart()
    }

    fun removeFromCart(medicineId: String) {
        cart = cart.remove(medicineId)
        publishCart()
    }

    fun clearCart() {
        cart = cart.clear()
        publishCart()
    }

    private fun publishCart() {
        _state.update {
            it.copy(
                cart = cart.lines.map { line ->
                    CartLineUi(
                        medicineId = line.medicineId,
                        nameTg = line.nameTg,
                        qtyMilli = line.qtyMilli,
                        priceMinor = line.priceMinor,
                        stockMilli = cartStockOf(line.medicineId),
                    )
                },
                totalMinor = cart.totalMinor,
                itemsCount = cart.itemsCount,
            )
        }
    }

    private fun cartStockOf(medicineId: String): Long =
        _state.value.results.firstOrNull { it.id == medicineId }?.stockMilli
            ?: _state.value.analogs.firstOrNull { it.id == medicineId }?.stockMilli
            ?: Long.MAX_VALUE

    // ------------------------------------------------------------------ оплата
    fun checkout(paymentMethod: String) {
        val pharmacy = pharmacyId
        if (pharmacy == null || cashierId.isBlank()) {
            showMessage(context.getString(R.string.pos_needs_setup), isError = true)
            return
        }
        if (cart.isEmpty || _state.value.isPaying) return

        _state.update { it.copy(isPaying = true) }
        viewModelScope.launch {
            val result = runCatching {
                salesRepository.checkout(
                    pharmacyId = pharmacy,
                    cashierId = cashierId,
                    shiftId = null,
                    lines = cart.toCheckoutLines(),
                    paymentMethod = paymentMethod,
                    allowNegativeStock = false,
                )
            }
            result
                .onSuccess { checkout ->
                    cart = cart.clear()
                    publishCart()
                    _state.update {
                        it.copy(
                            isPaying = false,
                            message = context.getString(
                                R.string.pos_paid_ok,
                                Money.format(checkout.totalMinor),
                            ),
                            messageIsError = false,
                        )
                    }
                    runSearch(_state.value.query)   // остатки изменились — обновляем список
                }
                .onFailure { error ->
                    Timber.w(error, "Оплата не прошла")
                    _state.update {
                        it.copy(
                            isPaying = false,
                            message = context.getString(
                                R.string.pos_pay_error,
                                error.message ?: error.javaClass.simpleName,
                            ),
                            messageIsError = true,
                        )
                    }
                }
        }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    private fun showMessage(text: String, isError: Boolean) {
        _state.update { it.copy(message = text, messageIsError = isError) }
    }

    private fun toUi(item: PosItem) = PosItemUi(
        id = item.medicine.id,
        nameTg = item.medicine.nameTg,
        nameRu = item.medicine.nameRu,
        dosage = item.medicine.dosage,
        priceMinor = item.priceMinor,
        stockMilli = item.stockMilli,
        isOutOfStock = item.isOutOfStock,
        isLowStock = item.isLowStock,
    )
}
