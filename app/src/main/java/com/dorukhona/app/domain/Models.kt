package com.dorukhona.app.domain

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class UserRole { DIRECTOR, HEAD, CASHIER }
enum class Language { TG, RU }
enum class SyncStatus { SYNCED, PENDING }

fun roleFromString(s: String): UserRole = when (s) {
    "DIRECTOR" -> UserRole.DIRECTOR
    "HEAD" -> UserRole.HEAD
    else -> UserRole.CASHIER
}

@Entity(tableName = "medicines")
data class MedicineEntity(
    @PrimaryKey val id: Int,
    val nameTg: String,
    val nameRu: String,
    val activeTg: String,
    val activeRu: String,
    val barcode: String,
    val analogGroupId: String,
    val descriptionTg: String,
    val descriptionRu: String,
    val updatedAt: Long
)

@Entity(tableName = "inventory", primaryKeys = ["pharmacyId", "medicineId"])
data class InventoryEntity(
    val pharmacyId: Int,
    val medicineId: Int,
    val quantity: Int,
    val minThreshold: Int,
    val purchasePrice: Double,
    val retailPrice: Double,
    val expiryDate: String, // yyyy-MM-dd
    val updatedAt: Long
)

@Entity(tableName = "staff")
data class StaffEntity(
    @PrimaryKey val id: Int,
    val login: String,
    val password: String,
    val fullName: String,
    val role: String, // DIRECTOR / HEAD / CASHIER
    val pharmacyId: Int,
    val isActive: Boolean
)

@Entity(tableName = "pharmacies")
data class PharmacyEntity(
    @PrimaryKey val id: Int,
    val name: String,
    val address: String,
    val ownerLogin: String
)

@Entity(tableName = "sales")
data class SaleEntity(
    @PrimaryKey val id: Int,
    val pharmacyId: Int,
    val cashierId: Int,
    val totalAmount: Double,
    val createdAt: Long,
    val syncStatus: String // SYNCED / PENDING
)

@Entity(tableName = "sale_items")
data class SaleItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val saleId: Int,
    val medicineId: Int,
    val quantity: Int,
    val priceAtSale: Double
)

@Entity(tableName = "sync_queue")
data class SyncQueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val type: String,
    val payload: String,
    val createdAt: Long,
    val status: String
)

data class CartItem(val medicineId: Int, val quantity: Int)

data class MedicineWithStock(
    val medicine: MedicineEntity,
    val inventory: InventoryEntity?
) {
    val quantity: Int get() = inventory?.quantity ?: 0
    val retailPrice: Double get() = inventory?.retailPrice ?: 0.0
    val purchasePrice: Double get() = inventory?.purchasePrice ?: 0.0
}
