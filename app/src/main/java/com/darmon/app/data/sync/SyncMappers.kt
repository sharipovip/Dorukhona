package com.darmon.app.data.sync

import com.darmon.app.data.local.entity.InventoryBatchEntity
import com.darmon.app.data.local.entity.InventoryEntity
import com.darmon.app.data.local.entity.MedicineEntity
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.remote.dto.InventoryBatchRowDto
import com.darmon.app.data.remote.dto.InventoryRowDto
import com.darmon.app.data.remote.dto.MedicineRowDto
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.min

/**
 * Чистые функции преобразования — без Android, поэтому их проверяют
 * обычные JVM-тесты (см. SyncMappersTest).
 */
object SyncMappers {

    private const val MAX_BACKOFF_MS = 60L * 60L * 1000L   // час
    private const val BASE_BACKOFF_MS = 30L * 1000L        // 30 секунд

    /** 1-я неудача — 30 с, 2-я — минута, 3-я — 2 мин ... но не больше часа. */
    fun backoffMillis(attempts: Int): Long {
        if (attempts <= 0) return BASE_BACKOFF_MS
        var delay = BASE_BACKOFF_MS
        repeat(min(attempts, 10)) { delay *= 2 }
        return min(delay, MAX_BACKOFF_MS)
    }

    /** JSON-число или строка → BigDecimal. Никаких Double: они теряют копейки. */
    fun decimalOrZero(value: JsonPrimitive?): BigDecimal {
        val text = value?.content?.replace(',', '.')?.trim()
        if (text.isNullOrEmpty()) return BigDecimal.ZERO
        return text.toBigDecimalOrNull() ?: BigDecimal.ZERO
    }

    /** То же самое id, что в pipeline.py и в SQL (fn_catalog_id). */
    fun catalogId(prefix: String, key: String): String {
        val digest = MessageDigest.getInstance("MD5").digest((prefix + key).toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-" +
            "${hex.substring(16, 20)}-${hex.substring(20, 32)}"
    }

    fun externalKeyFromRegistry(registryNumber: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest(registryNumber.trim().lowercase().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(20)
    }

    fun medicineIdFor(row: InventoryRowDto): String? = row.medicineId
        ?: row.medicineKey?.let { catalogId("med:", externalKeyFromRegistry(it)) }

    /**
     * Строка остатка с сервера → локальная запись.
     * Возвращает null, если не удалось определить препарат — такую строку
     * пропускаем, но остальные применяем (одна битая запись не ломает синхронизацию).
     */
    fun toInventoryEntity(
        row: InventoryRowDto,
        pharmacyId: String,
        updatedAtFallback: Long,
    ): InventoryEntity? {
        val medicineId = medicineIdFor(row) ?: return null
        val id = row.id ?: catalogId("inv:", pharmacyId + medicineId)

        return InventoryEntity(
            id = id,
            pharmacyId = pharmacyId,
            medicineId = medicineId,
            quantityMilli = Money.qtyFromUnits(decimalOrZero(row.quantity)),
            reservedMilli = 0,
            minThresholdMilli = Money.qtyFromUnits(decimalOrZero(row.minThreshold)),
            purchasePriceMinor = Money.fromAmount(decimalOrZero(row.purchasePrice)),
            retailPriceMinor = Money.fromAmount(decimalOrZero(row.retailPrice)),
            nearestExpiry = parseDateMillis(row.nearestExpiry),
            isActive = true,
            version = 1,
            updatedAt = parseIsoMillis(row.serverUpdatedAt) ?: updatedAtFallback,
        )
    }

    fun toInventoryBatchEntity(
        row: InventoryBatchRowDto,
        pharmacyId: String,
        updatedAtFallback: Long,
    ): InventoryBatchEntity? {
        val medicineId = row.medicineId?.takeIf { it.isNotBlank() } ?: return null
        val id = row.id?.takeIf { it.isNotBlank() }
            ?: catalogId("batch:", "$pharmacyId:$medicineId:${row.batchNumber.orEmpty()}:${row.expiryDate.orEmpty()}")
        return InventoryBatchEntity(
            id = id,
            pharmacyId = pharmacyId,
            medicineId = medicineId,
            batchNumber = row.batchNumber,
            expiryDate = parseDateMillis(row.expiryDate),
            quantityMilli = Money.qtyFromUnits(decimalOrZero(row.quantity)),
            purchasePriceMinor = Money.fromAmount(decimalOrZero(row.purchasePrice)),
            retailPriceMinor = Money.fromAmount(decimalOrZero(row.retailPrice)),
        )
    }

    /**
     * Заглушка, которую сервер создаёт сам, если складская операция пришла без
     * названия препарата («Товар 4baf9a2d» — см. миграцию 0029). Такой строке
     * нельзя позволять затирать название, введённое человеком.
     */
    private val PLACEHOLDER_MEDICINE_NAME = Regex("^Товар [0-9a-fA-F-]{4,40}$")

    fun isPlaceholderMedicineName(name: String?): Boolean {
        val text = name?.trim().orEmpty()
        return text.isEmpty() || PLACEHOLDER_MEDICINE_NAME.matches(text)
    }

    fun toMedicineEntity(row: MedicineRowDto): MedicineEntity? {
        val id = row.id?.takeIf { it.isNotBlank() } ?: return null
        val nameTg = row.nameTg?.takeIf { it.isNotBlank() } ?: return null
        val nameRu = row.nameRu?.takeIf { it.isNotBlank() }
        val searchName = row.searchName?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(nameTg, nameRu, row.nameEn, row.activeIngredientTg, row.activeIngredientRu)
                .joinToString(" ")
                .lowercase()
        return MedicineEntity(
            id = id,
            externalKey = row.externalKey,
            nameTg = nameTg,
            nameRu = nameRu,
            nameEn = row.nameEn,
            searchName = searchName,
            activeIngredientTg = row.activeIngredientTg,
            activeIngredientRu = row.activeIngredientRu,
            dosage = row.dosage,
            dosageFormTg = row.dosageFormTg,
            dosageFormRu = row.dosageFormRu,
            barcode = row.barcode,
            analogGroupId = row.analogGroupId,
            unit = row.unit ?: "дона",
            isPrescription = row.isPrescription ?: !(row.isOtc ?: true),
            isVerified = row.isVerified ?: false,
            categoryKey = row.categoryKey,
            isOtc = row.isOtc ?: true,
            doseMg = decimalOrZero(row.doseMg).toDouble(),
            deleted = row.deletedAt != null,
            version = row.version ?: 1L,
            updatedAt = parseIsoMillis(row.serverUpdatedAt) ?: 0L,
        )
    }

    /** ISO-8601 → миллисекунды. Непонятный формат не должен ронять синхронизацию. */
    fun parseIsoMillis(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        return runCatching { java.time.Instant.parse(text).toEpochMilli() }
            .recoverCatching { java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() }
            .getOrNull()
    }

    /** PostgreSQL DATE values are sent as YYYY-MM-DD; keep them at UTC midnight locally. */
    fun parseDateMillis(text: String?): Long? = runCatching {
        text?.takeIf { it.isNotBlank() }?.let {
            LocalDate.parse(it).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
    }.getOrNull()
}
