package com.darmon.app.data.remote

import com.darmon.app.data.local.entity.ExpenseCategoryEntity
import com.darmon.app.data.remote.dto.ElectricitySettingsRowDto
import com.darmon.app.data.remote.dto.ExpenseCategoryRowDto
import kotlinx.coroutines.CancellationException
import java.time.Instant

class SupabaseCloudApi(val isConfigured: Boolean = true) {
    val categories = mutableListOf<ExpenseCategoryRowDto>()
    val settings = mutableMapOf<Pair<String, String>, ElectricitySettingsRowDto>()
    var fail = false
    var calls = 0
    var afterCategoryWrite: suspend () -> Unit = {}
    private fun checkRequest() { calls++; if (fail) throw IllegalStateException("offline") }

    suspend fun upsertExpenseCategory(accessToken: String, expectedStaffId: String, pharmacyId: String, category: ExpenseCategoryEntity): ExpenseCategoryRowDto {
        checkRequest()
        val found = categories.indexOfFirst { it.orgId == category.orgId && it.pharmacyId == pharmacyId && (it.id == category.id || it.normalizedName == category.normalizedName) }
        val now = Instant.ofEpochMilli(5000L + calls).toString()
        val row = if (found >= 0) categories[found].copy(name = category.name, normalizedName = category.normalizedName, isActive = category.isActive, updatedBy = expectedStaffId, updatedAt = now)
            else ExpenseCategoryRowDto(category.id, category.orgId, pharmacyId, category.name, category.normalizedName, category.isActive, expectedStaffId, expectedStaffId, Instant.ofEpochMilli(category.createdAt).toString(), now)
        if (found >= 0) categories[found] = row else categories.add(row)
        afterCategoryWrite()
        return row
    }
    suspend fun fetchExpenseCategories(accessToken: String, expectedStaffId: String, pharmacyId: String): List<ExpenseCategoryRowDto> {
        checkRequest(); return categories.filter { it.pharmacyId == pharmacyId }
    }
    suspend fun upsertElectricitySettings(accessToken: String, expectedStaffId: String, expectedOrgId: String, pharmacyId: String, tariffText: String): ElectricitySettingsRowDto {
        checkRequest()
        val row = ElectricitySettingsRowDto(expectedOrgId, pharmacyId, tariffText, expectedStaffId, Instant.ofEpochMilli(9000L + calls).toString())
        settings[expectedOrgId to pharmacyId] = row
        return row
    }
    suspend fun fetchElectricitySettings(accessToken: String, expectedStaffId: String, pharmacyId: String): List<ElectricitySettingsRowDto> {
        checkRequest(); return settings.values.filter { it.pharmacyId == pharmacyId }
    }
}
