package com.dorukhona.app.ui.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.dorukhona.app.data.repository.AppRepository
import com.dorukhona.app.domain.CartItem
import com.dorukhona.app.domain.InventoryEntity
import com.dorukhona.app.domain.Language
import com.dorukhona.app.domain.MedicineEntity
import com.dorukhona.app.domain.MedicineWithStock
import com.dorukhona.app.domain.PharmacyEntity
import com.dorukhona.app.domain.SaleEntity
import com.dorukhona.app.domain.StaffEntity
import com.dorukhona.app.domain.SyncQueueEntity
import com.dorukhona.app.domain.UserRole
import com.dorukhona.app.domain.roleFromString
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class AppViewModel(private val repo: AppRepository) : ViewModel() {

    // ---- session state ----
    var language by mutableStateOf(Language.TG)
    var currentUser by mutableStateOf<StaffEntity?>(null)
    var currentPharmacyId by mutableStateOf(1)
    var cart by mutableStateOf<List<CartItem>>(emptyList())
    var lastSale by mutableStateOf<SaleEntity?>(null)
    var lastSaleItems by mutableStateOf<List<com.dorukhona.app.domain.SaleItemEntity>>(emptyList())
    var isOnline by mutableStateOf(true)
    var lastDbUpdate by mutableStateOf("2026-11-17")
    var message by mutableStateOf<String?>(null)

    // ---- database-backed state (Compose snapshot state, recomposes automatically) ----
    var medicines by mutableStateOf<List<MedicineEntity>>(emptyList())
        private set
    var inventory by mutableStateOf<List<InventoryEntity>>(emptyList())
        private set
    var sales by mutableStateOf<List<SaleEntity>>(emptyList())
        private set
    var staff by mutableStateOf<List<StaffEntity>>(emptyList())
        private set
    var pharmacies by mutableStateOf<List<PharmacyEntity>>(emptyList())
        private set
    var pendingSync by mutableStateOf<List<SyncQueueEntity>>(emptyList())
        private set

    fun init() {
        viewModelScope.launch {
            repo.seedIfEmpty()
            launch { repo.observeMedicines().collect { medicines = it } }
            launch { repo.observeInventory(currentPharmacyId).collect { inventory = it } }
            launch { repo.observeSales().collect { sales = it } }
            launch { repo.observeStaff().collect { staff = it } }
            launch { repo.observePharmacies().collect { pharmacies = it } }
            launch { repo.observePendingSync().collect { pendingSync = it } }
        }
    }

    val role: UserRole get() = currentUser?.let { roleFromString(it.role) } ?: UserRole.CASHIER
    val canSeeWarehouse: Boolean get() = role != UserRole.CASHIER
    val canSeeDirector: Boolean get() = role == UserRole.DIRECTOR

    fun setLanguage(lang: Language) { language = lang }
    fun setPharmacy(id: Int) { currentPharmacyId = id }
    fun clearMessage() { message = null }

    fun login(login: String, password: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val user = repo.findStaff(login, password)
            if (user != null) {
                currentUser = user
                currentPharmacyId = user.pharmacyId
                onResult(true)
            } else onResult(false)
        }
    }

    fun logout() {
        currentUser = null
        cart = emptyList()
        lastSale = null
    }

    fun registerPharmacy(name: String, address: String, login: String, password: String, fullName: String, onDone: () -> Unit) {
        viewModelScope.launch {
            repo.registerDirector(name, address, login, password, fullName)
            message = "created_ok"
            onDone()
        }
    }

    // ---- helpers ----
    fun medName(m: MedicineEntity): String = if (language == Language.TG) m.nameTg else m.nameRu
    fun medActive(m: MedicineEntity): String = if (language == Language.TG) m.activeTg else m.activeRu
    fun medDesc(m: MedicineEntity): String = if (language == Language.TG) m.descriptionTg else m.descriptionRu

    fun invFor(medicineId: Int): InventoryEntity? = inventory.firstOrNull { it.medicineId == medicineId }

    fun withStock(): List<MedicineWithStock> =
        medicines.map { MedicineWithStock(it, invFor(it.id)) }

    fun search(query: String): List<MedicineWithStock> {
        val q = query.trim().lowercase()
        val all = withStock()
        if (q.isEmpty()) return all
        return all.filter {
            it.medicine.nameRu.lowercase().contains(q) ||
            it.medicine.nameTg.lowercase().contains(q) ||
            it.medicine.activeRu.lowercase().contains(q) ||
            it.medicine.activeTg.lowercase().contains(q) ||
            it.medicine.barcode.contains(q)
        }
    }

    fun analogsFor(medicine: MedicineEntity): List<MedicineWithStock> =
        withStock().filter { it.medicine.analogGroupId == medicine.analogGroupId && it.medicine.id != medicine.id && it.quantity > 0 }
            .sortedByDescending { it.quantity }

    fun lowStock(): List<MedicineWithStock> =
        withStock().filter { it.inventory != null && it.quantity <= it.inventory.minThreshold }

    fun expiringSoon(days: Int = 90): List<MedicineWithStock> {
        val fmt = DateTimeFormatter.ISO_LOCAL_DATE
        val today = LocalDate.now()
        return withStock().filter {
            try {
                val d = LocalDate.parse(it.inventory?.expiryDate ?: "2099-01-01", fmt)
                !d.isBefore(today) && d.isBefore(today.plusDays(days.toLong()))
            } catch (e: Exception) { false }
        }
    }

    fun cartTotal(): Double = cart.sumOf { c -> (invFor(c.medicineId)?.retailPrice ?: 0.0) * c.quantity }
    fun cartCount(): Int = cart.sumOf { it.quantity }

    fun addToCart(medicineId: Int) {
        val inv = invFor(medicineId) ?: return
        if (inv.quantity <= 0) return
        val existing = cart.firstOrNull { it.medicineId == medicineId }
        cart = if (existing == null) cart + CartItem(medicineId, 1)
        else cart.map { if (it.medicineId == medicineId) it.copy(quantity = minOf(it.quantity + 1, inv.quantity)) else it }
    }

    fun updateCartQty(medicineId: Int, qty: Int) {
        if (qty <= 0) cart = cart.filterNot { it.medicineId == medicineId }
        else cart = cart.map { if (it.medicineId == medicineId) it.copy(quantity = qty) else it }
    }

    fun removeFromCart(medicineId: Int) { cart = cart.filterNot { it.medicineId == medicineId } }
    fun clearCart() { cart = emptyList() }

    fun checkout(onDone: () -> Unit) {
        val user = currentUser ?: return
        viewModelScope.launch {
            val sale = repo.checkout(cart, user.id, currentPharmacyId)
            if (sale != null) {
                lastSale = sale
                lastSaleItems = repo.saleItems(sale.id)
                cart = emptyList()
                onDone()
            }
        }
    }

    fun addStock(medicineId: Int, qty: Int, price: Double) {
        viewModelScope.launch { repo.addStock(currentPharmacyId, medicineId, qty, price) }
    }
    fun writeOff(medicineId: Int, qty: Int) {
        viewModelScope.launch { repo.writeOff(currentPharmacyId, medicineId, qty) }
    }
    fun revise(medicineId: Int, actual: Int) {
        viewModelScope.launch { repo.revise(currentPharmacyId, medicineId, actual) }
    }
    fun updatePrice(medicineId: Int, price: Double) {
        viewModelScope.launch { repo.updatePrice(currentPharmacyId, medicineId, price) }
    }
    fun addStaff(name: String, login: String, password: String, role: String) {
        viewModelScope.launch { repo.addStaff(name, login, password, role, currentPharmacyId) }
    }
    fun toggleStaff(s: StaffEntity) { viewModelScope.launch { repo.toggleStaff(s) } }
    fun addPharmacy(name: String, address: String) {
        viewModelScope.launch { repo.createPharmacy(name, address, currentUser?.login ?: "director") }
    }
    fun syncNow() { viewModelScope.launch { repo.syncNow() } }
    fun updateDatabase() { lastDbUpdate = LocalDate.now().toString() }
    suspend fun saleItems(saleId: Int) = repo.saleItems(saleId)
    fun findByBarcode(barcode: String, onResult: (MedicineEntity?) -> Unit) {
        viewModelScope.launch { onResult(repo.medicineByBarcode(barcode)) }
    }

    fun revenueToday(): Double {
        val today = LocalDate.now()
        return sales.filter {
            try {
                java.time.Instant.ofEpochMilli(it.createdAt)
                    .atZone(java.time.ZoneId.systemDefault())
                    .toLocalDate() == today
            } catch (e: Exception) { false }
        }.sumOf { it.totalAmount }
    }
    fun revenueDays(days: Int): Double {
        val from = System.currentTimeMillis() - days * 24L * 3600_000L
        return sales.filter { it.createdAt >= from }.sumOf { it.totalAmount }
    }
    fun profitEstimate(): Double {
        // Approximate 35% gross margin on the last-30-day revenue
        return revenueDays(30) * 0.35
    }
    fun topProducts(): List<Pair<MedicineWithStock, Int>> {
        // Demo: rank by on-hand quantity; after backend integration this uses real sale counts
        return withStock().sortedByDescending { it.quantity }.take(10).map { it to it.quantity }
    }

    companion object {
        fun factory(repo: AppRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(AppViewModel::class.java)) return AppViewModel(repo) as T
                    throw IllegalArgumentException("Unknown ViewModel")
                }
            }
    }
}
