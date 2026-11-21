package com.darmon.app.data.local.dao

import com.darmon.app.data.local.entity.ElectricitySettingsEntity
import com.darmon.app.data.local.entity.ExpenseCategoryEntity

class ExpenseCategoryDao(initial: List<ExpenseCategoryEntity> = emptyList()) {
    val rows = initial.toMutableList()
    suspend fun pending(orgId: String, pharmacyId: String) = rows.filter {
        it.orgId == orgId && it.pharmacyId == pharmacyId && it.syncStatus == "pending"
    }
    suspend fun markSynced(id: String, orgId: String, pharmacyId: String, localUpdatedAt: Long): Int {
        val i = rows.indexOfFirst { it.id == id && it.orgId == orgId && it.pharmacyId == pharmacyId && it.syncStatus == "pending" && it.updatedAt == localUpdatedAt }
        if (i < 0) return 0
        rows[i] = rows[i].copy(syncStatus = "synced")
        return 1
    }
    suspend fun upsertRemote(category: ExpenseCategoryEntity) {
        rows.removeAll { (it.id == category.id || (it.orgId == category.orgId && it.pharmacyId == category.pharmacyId && it.normalizedName == category.normalizedName)) }
        rows.add(category)
    }
    suspend fun insertPulledIfMissing(category: ExpenseCategoryEntity): Long {
        if (rows.any { it.id == category.id || (it.orgId == category.orgId && it.pharmacyId == category.pharmacyId && it.normalizedName == category.normalizedName) }) return -1
        rows.add(category); return 1
    }
    suspend fun updatePulledIfAlreadySynced(id: String, orgId: String, pharmacyId: String, name: String, normalizedName: String, isActive: Boolean, createdBy: String, createdAt: Long, updatedAt: Long): Int {
        val i = rows.indexOfFirst { it.id == id && it.orgId == orgId && it.pharmacyId == pharmacyId && it.syncStatus == "synced" }
        if (i < 0) return 0
        rows[i] = rows[i].copy(name = name, normalizedName = normalizedName, isActive = isActive, createdBy = createdBy, createdAt = createdAt, updatedAt = updatedAt)
        return 1
    }
}

class ElectricitySettingsDao(initial: List<ElectricitySettingsEntity> = emptyList()) {
    val rows = initial.toMutableList()
    suspend fun pending(orgId: String, pharmacyId: String) = rows.firstOrNull { it.orgId == orgId && it.pharmacyId == pharmacyId && it.syncStatus == "pending" }
    suspend fun markSynced(orgId: String, pharmacyId: String, localUpdatedAt: Long): Int {
        val i = rows.indexOfFirst { it.orgId == orgId && it.pharmacyId == pharmacyId && it.syncStatus == "pending" && it.updatedAt == localUpdatedAt }
        if (i < 0) return 0
        rows[i] = rows[i].copy(syncStatus = "synced"); return 1
    }
    suspend fun upsertRemote(settings: ElectricitySettingsEntity) {
        rows.removeAll { it.orgId == settings.orgId && it.pharmacyId == settings.pharmacyId }
        rows.add(settings)
    }
    suspend fun insertPulledIfMissing(settings: ElectricitySettingsEntity): Long {
        if (rows.any { it.orgId == settings.orgId && it.pharmacyId == settings.pharmacyId }) return -1
        rows.add(settings); return 1
    }
    suspend fun updatePulledIfAlreadySynced(orgId: String, pharmacyId: String, tariffText: String, updatedBy: String, updatedAt: Long): Int {
        val i = rows.indexOfFirst { it.orgId == orgId && it.pharmacyId == pharmacyId && it.syncStatus == "synced" }
        if (i < 0) return 0
        rows[i] = rows[i].copy(tariffText = tariffText, updatedBy = updatedBy, updatedAt = updatedAt); return 1
    }
}
