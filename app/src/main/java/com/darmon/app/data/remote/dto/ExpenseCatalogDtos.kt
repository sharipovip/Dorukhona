package com.darmon.app.data.remote.dto

import com.darmon.app.data.local.entity.ElectricitySettingsEntity
import com.darmon.app.data.local.entity.ExpenseCategoryEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.Locale
import java.util.UUID

@Serializable
data class ExpenseCategoryRowDto(
    val id: String,
    @SerialName("org_id") val orgId: String,
    @SerialName("pharmacy_id") val pharmacyId: String,
    val name: String,
    @SerialName("normalized_name") val normalizedName: String,
    @SerialName("is_active") val isActive: Boolean,
    @SerialName("created_by") val createdBy: String,
    @SerialName("updated_by") val updatedBy: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
) {
    fun toEntity(expectedOrgId: String, expectedPharmacyId: String): ExpenseCategoryEntity {
        require(orgId == expectedOrgId && pharmacyId == expectedPharmacyId)
        listOf(id, orgId, pharmacyId, createdBy, updatedBy).forEach {
            require(UUID.fromString(it).toString() == it.lowercase(Locale.ROOT))
        }
        val cleanName = name.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 100)
        require(normalizedName == cleanName.lowercase(Locale.ROOT))
        return ExpenseCategoryEntity(
            id = id,
            orgId = orgId,
            pharmacyId = pharmacyId,
            name = cleanName,
            normalizedName = normalizedName,
            createdBy = createdBy,
            createdAt = Instant.parse(createdAt).toEpochMilli(),
            isActive = isActive,
            updatedAt = Instant.parse(updatedAt).toEpochMilli(),
            syncStatus = "synced",
        )
    }
}

@Serializable
data class ElectricitySettingsRowDto(
    @SerialName("org_id") val orgId: String,
    @SerialName("pharmacy_id") val pharmacyId: String,
    @SerialName("tariff_text") val tariffText: String,
    @SerialName("updated_by") val updatedBy: String,
    @SerialName("updated_at") val updatedAt: String,
) {
    fun toEntity(expectedOrgId: String, expectedPharmacyId: String): ElectricitySettingsEntity {
        require(orgId == expectedOrgId && pharmacyId == expectedPharmacyId)
        listOf(orgId, pharmacyId, updatedBy).forEach {
            require(UUID.fromString(it).toString() == it.lowercase(Locale.ROOT))
        }
        require(tariffText.length <= 32 && tariffText.matches(Regex("^[0-9]+(?:[.,][0-9]{1,4})?$")))
        require(tariffText.replace(',', '.').toBigDecimal() > java.math.BigDecimal.ZERO)
        return ElectricitySettingsEntity(
            orgId = orgId,
            pharmacyId = pharmacyId,
            tariffText = tariffText,
            updatedBy = updatedBy,
            updatedAt = Instant.parse(updatedAt).toEpochMilli(),
            syncStatus = "synced",
        )
    }
}
