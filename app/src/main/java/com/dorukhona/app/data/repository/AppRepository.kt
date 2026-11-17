package com.dorukhona.app.data.repository

import com.dorukhona.app.data.local.AppDatabase
import com.dorukhona.app.data.mock.MockData
import com.dorukhona.app.domain.CartItem
import com.dorukhona.app.domain.InventoryEntity
import com.dorukhona.app.domain.MedicineEntity
import com.dorukhona.app.domain.PharmacyEntity
import com.dorukhona.app.domain.SaleEntity
import com.dorukhona.app.domain.SaleItemEntity
import com.dorukhona.app.domain.StaffEntity
import com.dorukhona.app.domain.SyncQueueEntity
import kotlinx.coroutines.flow.Flow

/**
 * Data layer. Now: Room (SQLite) + Mock seed.
 * Later: replace internals with Supabase calls — ViewModel and UI stay the same.
 * See core/BackendConfig.kt
 */
class AppRepository(private val db: AppDatabase) {

    suspend fun seedIfEmpty() {
        if (db.medicineDao().count() == 0) {
            db.medicineDao().insertAll(MockData.medicines())
            db.inventoryDao().insertAll(MockData.inventory(1))
            db.inventoryDao().insertAll(MockData.inventory(2))
            db.inventoryDao().insertAll(MockData.inventory(3))
            db.staffDao().insertAll(MockData.staff())
            db.pharmacyDao().insertAll(MockData.pharmacies())
            MockData.sales().forEach { db.saleDao().insert(it) }
            db.saleDao().insertItems(MockData.saleItems())
        }
    }

    fun observeMedicines(): Flow<List<MedicineEntity>> = db.medicineDao().observeAll()
    fun observeInventory(pharmacyId: Int): Flow<List<InventoryEntity>> = db.inventoryDao().observeByPharmacy(pharmacyId)
    fun observeSales(): Flow<List<SaleEntity>> = db.saleDao().observeAll()
    fun observeStaff(): Flow<List<StaffEntity>> = db.staffDao().observeAll()
    fun observePharmacies(): Flow<List<PharmacyEntity>> = db.pharmacyDao().observeAll()
    fun observePendingSync(): Flow<List<SyncQueueEntity>> = db.syncDao().observePending()

    suspend fun findStaff(login: String, password: String): StaffEntity? =
        db.staffDao().find(login.trim(), password.trim())

    suspend fun checkout(cart: List<CartItem>, cashierId: Int, pharmacyId: Int): SaleEntity? {
        if (cart.isEmpty()) return null
        val newId = db.saleDao().maxId() + 1
        var total = 0.0
        val items = mutableListOf<SaleItemEntity>()
        for (c in cart) {
            val inv = db.inventoryDao().byMedicine(pharmacyId, c.medicineId) ?: continue
            val qty = minOf(c.quantity, inv.quantity)
            if (qty <= 0) continue
            total += inv.retailPrice * qty
            items.add(SaleItemEntity(0, newId, c.medicineId, qty, inv.retailPrice))
            db.inventoryDao().update(inv.copy(quantity = inv.quantity - qty, updatedAt = System.currentTimeMillis()))
        }
        if (items.isEmpty()) return null
        val sale = SaleEntity(newId, pharmacyId, cashierId, total, System.currentTimeMillis(), "PENDING")
        db.saleDao().insert(sale)
        db.saleDao().insertItems(items)
        db.syncDao().insert(SyncQueueEntity(0, "SALE", "sale:$newId", System.currentTimeMillis(), "PENDING"))
        return sale
    }

    suspend fun addStock(pharmacyId: Int, medicineId: Int, qty: Int, purchasePrice: Double) {
        val inv = db.inventoryDao().byMedicine(pharmacyId, medicineId) ?: return
        db.inventoryDao().update(inv.copy(quantity = inv.quantity + qty, purchasePrice = purchasePrice, updatedAt = System.currentTimeMillis()))
        db.syncDao().insert(SyncQueueEntity(0, "STOCK_IN", "med:$medicineId qty:$qty", System.currentTimeMillis(), "PENDING"))
    }

    suspend fun writeOff(pharmacyId: Int, medicineId: Int, qty: Int) {
        val inv = db.inventoryDao().byMedicine(pharmacyId, medicineId) ?: return
        db.inventoryDao().update(inv.copy(quantity = maxOf(0, inv.quantity - qty), updatedAt = System.currentTimeMillis()))
    }

    suspend fun revise(pharmacyId: Int, medicineId: Int, actualQty: Int) {
        val inv = db.inventoryDao().byMedicine(pharmacyId, medicineId) ?: return
        db.inventoryDao().update(inv.copy(quantity = actualQty, updatedAt = System.currentTimeMillis()))
    }

    suspend fun updatePrice(pharmacyId: Int, medicineId: Int, retailPrice: Double) {
        val inv = db.inventoryDao().byMedicine(pharmacyId, medicineId) ?: return
        db.inventoryDao().update(inv.copy(retailPrice = retailPrice, updatedAt = System.currentTimeMillis()))
    }

    suspend fun addStaff(fullName: String, login: String, password: String, role: String, pharmacyId: Int) {
        val id = db.staffDao().maxId() + 1
        db.staffDao().insert(StaffEntity(id, login.trim(), password.trim(), fullName.trim(), role, pharmacyId, true))
    }

    suspend fun toggleStaff(staff: StaffEntity) {
        db.staffDao().update(staff.copy(isActive = !staff.isActive))
    }

    suspend fun createPharmacy(name: String, address: String, ownerLogin: String): PharmacyEntity {
        val id = db.pharmacyDao().maxId() + 1
        val p = PharmacyEntity(id, name.trim(), address.trim(), ownerLogin)
        db.pharmacyDao().insert(p)
        db.inventoryDao().insertAll(MockData.inventory(id))
        return p
    }

    suspend fun registerDirector(pharmacyName: String, address: String, login: String, password: String, fullName: String) {
        val p = createPharmacy(pharmacyName, address, login)
        addStaff(fullName, login, password, "DIRECTOR", p.id)
    }

    suspend fun syncNow(): Int {
        val pending = db.syncDao().pendingOnce()
        db.syncDao().markAllSynced()
        db.syncDao().markSalesSynced()
        return pending.size
    }

    suspend fun saleItems(saleId: Int): List<SaleItemEntity> = db.saleDao().items(saleId)
    suspend fun allSaleItems(): List<SaleItemEntity> = db.saleDao().allItems()
    suspend fun medicineByBarcode(barcode: String): MedicineEntity? = db.medicineDao().byBarcode(barcode.trim())
}
