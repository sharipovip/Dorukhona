package com.darmon.app.data.sync

import com.darmon.app.data.local.CatalogUpdater
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.entity.SyncStatus
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.remote.SyncApi
import com.darmon.app.data.remote.dto.PushRequest
import com.darmon.app.data.remote.dto.SyncOperationDto
import com.darmon.app.di.AppVersion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import com.darmon.app.R
import com.darmon.app.core.AppStrings

data class SyncReport(
    val pushed: Int = 0,
    val duplicates: Int = 0,
    val rejected: Int = 0,
    val pulledInventory: Int = 0,
    val catalogVersion: String? = null,
    val catalogUpdated: Boolean = false,
    val expenseCategoriesSynced: Int = 0,
    val electricitySettingsSynced: Int = 0,
    val loyaltyAggregatesSynced: Int = 0,
    val loyaltySyncError: Boolean = false,
    val expenseCatalogSyncError: Boolean = false,
    val fatalError: String? = null,
    val networkError: Boolean = false,
) {
    val isOk: Boolean get() = fatalError == null && !networkError && !loyaltySyncError
}

/**
 * Оркестратор синхронизации:
 *  1) Если задан API_BASE_URL — идёт через защищённый шлюз Cloudflare Worker (100k+ пользователей).
 *  2) Если API_BASE_URL пока не задан, но настроен SUPABASE_URL — синхронизируется напрямую с Supabase (RLS).
 *  3) Если нет интернета — касса и склад продолжают летать из локального SQLite, а чеки ждут в sync_queue.
 */
@Singleton
class SyncEngine @Inject constructor(
    private val api: SyncApi,
    private val supabaseApi: SupabaseCloudApi,
    private val syncQueueDao: SyncQueueDao,
    private val inventoryDao: InventoryDao,
    private val salesDao: SalesDao,
    private val catalogUpdater: CatalogUpdater,
    private val settings: SyncSettings,
    private val expenseCatalogSync: ExpenseCatalogSyncCoordinator,
    private val loyaltyAccrualSync: LoyaltyAccrualSyncCoordinator,
    private val json: Json,
    @AppVersion private val appVersion: String,
) {

    suspend fun syncNow(): SyncReport {
        runCatching { catalogUpdater.seedCatalogIfEmpty() }

        val pharmacyId = settings.pharmacyIdValue()
            ?: return SyncReport(fatalError = AppStrings.get(R.string.sync_error_no_pharmacy))

        if (!api.isConfigured && !supabaseApi.isConfigured) {
            return SyncReport(fatalError = AppStrings.get(R.string.sync_local_only_report))
        }

        syncQueueDao.resetStuck()
        var report = SyncReport()

        if (api.isConfigured) {
            runCatching { updateCatalog() }
                .onSuccess { (version, updated) ->
                    report = report.copy(catalogVersion = version, catalogUpdated = updated)
                }
                .onFailure {
                    Timber.w(it, "Каталог не обновлён — продолжаем с текущим")
                }

            runCatching { pushViaGateway() }
                .onSuccess { (pushed, dups, rejected) ->
                    report = report.copy(pushed = pushed, duplicates = dups, rejected = rejected)
                }
                .onFailure {
                    Timber.w(it, "Отправка через шлюз не удалась")
                    report = report.copy(
                        networkError = true,
                        fatalError = AppStrings.get(R.string.sync_error_gateway_push),
                    )
                }

            runCatching { pullViaGateway(pharmacyId) }
                .onSuccess { count -> report = report.copy(pulledInventory = count) }
                .onFailure {
                    Timber.w(it, "Приём дельт через шлюз не удался")
                    report = report.copy(networkError = true)
                }
        } else {
            // Прямая синхронизация с Supabase требует действующий токен. Без него
            // пропущенные push/pull не должны выглядеть как подтверждённый успех.
            val token = settings.accessTokenValue()
            if (token.isNullOrBlank()) {
                report = report.copy(fatalError = AppStrings.get(R.string.sync_error_no_session))
            } else {
                runCatching { pushDirectToSupabase(token) }
                    .onSuccess { pushed -> report = report.copy(pushed = pushed) }
                    .onFailure {
                        Timber.w(it, "Прямая отправка в Supabase отложена")
                        report = report.copy(
                            networkError = true,
                            fatalError = AppStrings.get(R.string.sync_error_direct_push),
                        )
                    }

                runCatching { pullDirectFromSupabase(token, pharmacyId) }
                    .onSuccess { count -> report = report.copy(pulledInventory = count) }
                    .onFailure {
                        Timber.w(it, "Прямое получение остатков из Supabase отложено")
                        report = report.copy(networkError = true)
                    }
            }
        }


        // Loyalty aggregates use a separate restricted RPC/outbox, never the sale payload.
        runCatching { loyaltyAccrualSync.sync(pharmacyId) }
            .onSuccess { result -> report = report.copy(loyaltyAggregatesSynced = result.sent, loyaltySyncError = result.pending > 0) }
            .onFailure {
                Timber.w(it, "Сводка карты отложена")
                report = report.copy(loyaltySyncError = true)
            }

        // Category/tariff sync is a separate authenticated RPC path, also run by
        // the existing periodic/online WorkManager worker. Pending local changes
        // remain queued if the backend migration or network is unavailable.
        val catalogStaffId = settings.staffIdValue()
        val catalogToken = settings.accessTokenValue()
        if (supabaseApi.isConfigured && !catalogStaffId.isNullOrBlank() && !catalogToken.isNullOrBlank()) {
            try {
                val catalog = expenseCatalogSync.sync(catalogStaffId, pharmacyId)
                if (!catalog.blocked) {
                    report = report.copy(
                        expenseCategoriesSynced = catalog.categoriesSent + catalog.categoriesPulled,
                        electricitySettingsSynced = catalog.settingsSent + catalog.settingsPulled,
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Синхронизация категорий расходов и тарифа отложена")
                // Catalog failure must not block the established sales/stock sync path.
                // Its pending edits remain local and are reported in ExpenseScreen.
                report = report.copy(expenseCatalogSyncError = true)
            }
        }

        if (report.isOk) {
            settings.setLastSync(System.currentTimeMillis())
            settings.setLastError(null)
        } else {
            // A failed pull can have no exception message in fatalError; keep a
            // non-empty marker so the UI never reports an unconfirmed sync as OK.
            settings.setLastError(
                report.fatalError?.takeIf { it.isNotBlank() }
                    ?: AppStrings.get(R.string.sync_error_not_confirmed),
            )
        }
        return report
    }

    private suspend fun updateCatalog(): Pair<String?, Boolean> {
        val manifest = api.manifest()
        val current = catalogUpdater.currentVersion()
        if (current == manifest.version) return manifest.version to false

        val deltaUrl = manifest.delta?.url
        val canDelta = deltaUrl != null &&
            !catalogUpdater.requiresFullSnapshot(current, manifest.delta?.fromVersion)

        if (canDelta) {
            val bytes = api.download(deltaUrl!!)
            catalogUpdater.applyDelta(bytes.inputStream(), manifest.version, manifest.delta?.sha256)
                .getOrThrow()
        } else {
            val snapshotUrl = manifest.snapshot?.url ?: return current to false
            val bytes = api.download(snapshotUrl)
            catalogUpdater.applySnapshot(bytes.inputStream(), manifest.version, manifest.snapshot?.sha256)
                .getOrThrow()
        }
        return manifest.version to true
    }

    private suspend fun pushViaGateway(): Triple<Int, Int, Int> {
        var pushed = 0
        var duplicates = 0
        var rejected = 0

        repeat(MAX_BATCHES_PER_RUN) {
            val batch = syncQueueDao.takeBatch(now = System.currentTimeMillis(), limit = BATCH_SIZE)
            if (batch.isEmpty()) return Triple(pushed, duplicates, rejected)

            val ids = batch.map { it.localId }
            syncQueueDao.markInFlight(ids)

            val request = PushRequest(
                deviceId = settings.deviceId,
                appVersion = appVersion,
                ops = batch.map { item ->
                    SyncOperationDto(
                        clientUuid = item.clientUuid,
                        type = item.type,
                        occurredAt = Instant.ofEpochMilli(item.occurredAt).toString(),
                        payload = parsePayload(item.payloadJson),
                    )
                },
            )

            val response = api.push(request)
            val byUuid = batch.associateBy { it.clientUuid }
            val doneIds = mutableListOf<Long>()
            val handled = mutableSetOf<String>()

            response.applied.forEach { op ->
                handled += op.clientUuid
                val item = byUuid[op.clientUuid] ?: return@forEach
                doneIds += item.localId
                if (item.type == "sale") salesDao.setSyncStatus(op.clientUuid, SyncStatus.DONE)
                pushed++
            }
            response.duplicates.forEach { op ->
                handled += op.clientUuid
                val item = byUuid[op.clientUuid] ?: return@forEach
                doneIds += item.localId
                if (item.type == "sale") salesDao.setSyncStatus(op.clientUuid, SyncStatus.DONE)
                duplicates++
            }
            response.rejected.forEach { op ->
                handled += op.clientUuid
                val item = byUuid[op.clientUuid] ?: return@forEach
                syncQueueDao.markConflict(
                    id = item.localId,
                    error = op.reason ?: AppStrings.get(R.string.sync_op_rejected),
                    neverAt = Long.MAX_VALUE,
                )
                salesDao.markNeedsReview(op.clientUuid, op.reason ?: AppStrings.get(R.string.sync_op_rejected))
                rejected++
            }

            if (doneIds.isNotEmpty()) syncQueueDao.markDone(doneIds)

            batch.filter { it.clientUuid !in handled }.forEach { item ->
                val attempts = item.attempts + 1
                syncQueueDao.markError(
                    id = item.localId,
                    error = AppStrings.get(R.string.sync_op_unconfirmed),
                    nextAttemptAt = System.currentTimeMillis() + SyncMappers.backoffMillis(attempts),
                )
            }

            if (batch.size < BATCH_SIZE) return Triple(pushed, duplicates, rejected)
        }
        return Triple(pushed, duplicates, rejected)
    }

    private suspend fun pullViaGateway(pharmacyId: String): Int {
        val since = settings.cursorValue()
        val response = api.pull(since, pharmacyId)
        val now = System.currentTimeMillis()

        val entities = response.tables.inventory.mapNotNull { row ->
            SyncMappers.toInventoryEntity(row, pharmacyId, now)
        }
        if (entities.isNotEmpty()) inventoryDao.upsertAll(entities)

        response.serverTime?.let { settings.setCursor(it) }
        return entities.size
    }

    private suspend fun pushDirectToSupabase(token: String?): Int {
        if (token.isNullOrBlank()) return 0
        val batch = syncQueueDao.takeBatch(now = System.currentTimeMillis(), limit = 50)
        if (batch.isEmpty()) return 0

        var pushed = 0
        val doneIds = mutableListOf<Long>()
        batch.forEach { item ->
            syncQueueDao.markInFlight(listOf(item.localId))
            val ok = runCatching {
                val payload = parsePayload(item.payloadJson)
                when (item.type) {
                    "sale" -> {
                        val head = payload["sale"]?.jsonObject ?: error("sale без шапки")
                        val items = payload["items"]?.jsonArray ?: JsonArray(emptyList())
                        if (items.isEmpty()) error("sale без позиций")

                        fun str(key: String): String? =
                            head[key]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                        fun decOr(key: String, fallback: java.math.BigDecimal?): java.math.BigDecimal =
                            str(key)?.replace(',', '.')?.toBigDecimalOrNull()
                                ?: fallback
                                ?: error("нет/не число: $key")

                        val total = decOr("total_amount", null)
                        val discount = decOr("discount_amount", java.math.BigDecimal.ZERO)
                        val subtotal = decOr("subtotal", total.add(discount))
                        val pharmacyId = str("pharmacy_id") ?: error("нет pharmacy_id")
                        val cashierId = str("cashier_id") ?: error("нет cashier_id")
                        val occurredAt = str("occurred_at") ?: error("нет occurred_at")
                        val saleRowId = str("id") ?: java.util.UUID.randomUUID().toString()
                        val deviceId = str("device_id") ?: settings.deviceId

                        // upsert по стабильному id — повтор не задваивает чек
                        supabaseApi.postRow(token, "sales", buildJsonObject {
                            put("id", saleRowId)
                            put("client_uuid", item.clientUuid)
                            put("pharmacy_id", pharmacyId)
                            put("cashier_id", cashierId)
                            str("shift_id")?.let { put("shift_id", it) }
                            str("receipt_no")?.let { put("receipt_no", it) }
                            put("subtotal", subtotal)
                            put("total_discount", discount)
                            put("total_amount", total)
                            put("payment_method", str("payment_method")?.lowercase() ?: "cash")
                            put("occurred_at", occurredAt)
                            put("device_uuid", deviceId)
                        })

                        val itemRows = buildJsonArray {
                            items.forEach { element ->
                                val it = element.jsonObject
                                val itemId = it["id"]?.jsonPrimitive?.content?.takeIf { v -> v.isNotBlank() }
                                    ?: java.util.UUID.randomUUID().toString()
                                val quantity = it["quantity"]?.jsonPrimitive?.content?.replace(',', '.')?.toBigDecimalOrNull()
                                    ?: error("qty отсутствует в позиции чека")
                                val price = it["price_at_sale"]?.jsonPrimitive?.content?.replace(',', '.')?.toBigDecimalOrNull()
                                    ?: error("price_at_sale отсутствует в позиции чека")
                                add(buildJsonObject {
                                    put("id", itemId)
                                    put("sale_id", saleRowId)
                                    put("pharmacy_id", pharmacyId)
                                    put("occurred_at", occurredAt)
                                    put("medicine_id", it["medicine_id"]?.jsonPrimitive?.content
                                        ?: error("medicine_id отсутствует в позиции чека"))
                                    put("medicine_name",
                                        it["medicine_name"]?.jsonPrimitive?.content?.takeIf { n -> n.isNotBlank() }
                                            ?: (it["medicine_id"]?.jsonPrimitive?.content ?: ""))
                                    put("quantity", quantity)
                                    put("price_at_sale", price)
                                    put("purchase_price",
                                        it["purchase_price"]?.jsonPrimitive?.content?.replace(',', '.')?.toBigDecimalOrNull()
                                            ?: java.math.BigDecimal.ZERO)
                                    put("discount",
                                        it["discount"]?.jsonPrimitive?.content?.replace(',', '.')?.toBigDecimalOrNull()
                                            ?: java.math.BigDecimal.ZERO)
                                })
                            }
                        }
                        supabaseApi.postRows(token, "sale_items", itemRows)

                        // продажа = отрицательное движение: триггер пересчитает остаток на сервере
                        val movementRows = buildJsonArray {
                            items.forEach { element ->
                                val it = element.jsonObject
                                val quantity = it["quantity"]?.jsonPrimitive?.content?.replace(',', '.')?.toBigDecimalOrNull()
                                    ?: java.math.BigDecimal.ZERO
                                add(buildJsonObject {
                                    put("client_uuid", item.clientUuid)
                                    put("pharmacy_id", pharmacyId)
                                    put("medicine_id", it["medicine_id"]?.jsonPrimitive?.content ?: "")
                                    put("movement_type", "sale")
                                    put("qty_delta", quantity.negate())
                                    it["purchase_price"]?.jsonPrimitive?.content?.replace(',', '.')?.toBigDecimalOrNull()
                                        ?.let { v -> put("unit_cost", v) }
                                    it["price_at_sale"]?.jsonPrimitive?.content?.replace(',', '.')?.toBigDecimalOrNull()
                                        ?.let { v -> put("retail_price", v) }
                                    put("ref_type", "sale")
                                    put("reason", "продажа")
                                    put("device_uuid", deviceId)
                                })
                            }
                        }
                        supabaseApi.postRows(token, "stock_movements", movementRows)
                    }
                    "stock_receipt", "write_off", "stocktake" -> {
                        val movType = if (item.type == "stock_receipt") "receipt" else item.type
                        val body = buildJsonObject {
                            payload["pharmacy_id"]?.let { put("pharmacy_id", it.jsonPrimitive.content) }
                            payload["medicine_id"]?.let { put("medicine_id", it.jsonPrimitive.content) }
                            put("movement_type", movType)
                            payload["quantity_delta"]?.let { put("quantity_delta", it.jsonPrimitive.content) }
                            payload["reason"]?.let { put("reason", it.jsonPrimitive.content) }
                            put("occurred_at", Instant.ofEpochMilli(item.occurredAt).toString())
                        }
                        supabaseApi.postRow(token, "stock_movements", body)
                    }
                    "sale_return" -> {
                        // Возврат покупателя. Пишем шапку, затем позиции.
                        //
                        // ВАЖНО: если тип операции неизвестен, SyncEngine раньше
                        // помечал её как успешную (else -> Unit) и выбрасывал —
                        // данные молча терялись. Теперь неизвестный тип считается
                        // ОШИБКОЙ и повторяется, а не пропадает.
                        val returnId = payload["return_id"]?.jsonPrimitive?.content
                            ?: error("sale_return без return_id")
                        val head = buildJsonObject {
                            put("id", returnId)
                            put("client_uuid", returnId)
                            payload["sale_id"]?.let { put("sale_id", it.jsonPrimitive.content) }
                            payload["pharmacy_id"]?.let { put("pharmacy_id", it.jsonPrimitive.content) }
                            payload["cashier_id"]?.let { put("cashier_id", it.jsonPrimitive.content) }
                            payload["shift_id"]?.let { put("shift_id", it.jsonPrimitive.content) }
                            payload["total_amount"]?.let { put("total_amount", it.jsonPrimitive.content) }
                            payload["payment_method"]?.let { put("payment_method", it.jsonPrimitive.content) }
                            payload["reason"]?.let { put("reason", it.jsonPrimitive.content) }
                            payload["occurred_at"]?.let { put("occurred_at", it.jsonPrimitive.content) }
                        }
                        supabaseApi.postRow(token, "sale_returns", head)

                        // позиции возврата + движения склада; без suspend-вызовов внутри билдера
                        val itemPayload = payload["items"]?.jsonArray ?: kotlinx.serialization.json.JsonArray(emptyList())
                        val movementRowsJson = buildJsonArray {
                            itemPayload.forEach { element ->
                                val item = element.jsonObject
                                add(buildJsonObject {
                                    put("client_uuid", returnId)
                                    payload["pharmacy_id"]?.let { put("pharmacy_id", it.jsonPrimitive.content) }
                                    item["medicine_id"]?.let { put("medicine_id", it.jsonPrimitive.content) }
                                    put("movement_type", "return")
                                    item["quantity"]?.let { put("qty_delta", it.jsonPrimitive.content) }
                                    put("ref_type", "return")
                                    put("ref_id", returnId)
                                    put("reason", "возврат покупателя")
                                })
                            }
                        }
                        itemPayload.forEach { element ->
                            val item = element.jsonObject
                            val row = buildJsonObject {
                                put("return_id", returnId)
                                payload["pharmacy_id"]?.let { put("pharmacy_id", it.jsonPrimitive.content) }
                                item["medicine_id"]?.let { put("medicine_id", it.jsonPrimitive.content) }
                                item["quantity"]?.let { put("quantity", it.jsonPrimitive.content) }
                                item["price_at_sale"]?.let { put("price_at_sale", it.jsonPrimitive.content) }
                            }
                            supabaseApi.postRow(token, "sale_return_items", row)
                        }
                        if (movementRowsJson.size > 0) {
                            supabaseApi.postRows(token, "stock_movements", movementRowsJson)
                        }
                    }
                    "staff_upsert" -> {
                        supabaseApi.postRow(token, "staff_profiles", buildJsonObject {
                            payload["id"]?.jsonPrimitive?.content?.let { put("id", it) }
                            put("user_id", payload["user_id"]?.jsonPrimitive?.content
                                ?: error("staff_upsert: нет user_id"))
                            put("org_id", payload["org_id"]?.jsonPrimitive?.content
                                ?: error("staff_upsert: нет org_id"))
                            payload["pharmacy_id"]?.jsonPrimitive?.content?.let { put("pharmacy_id", it) }
                            put("full_name", payload["full_name"]?.jsonPrimitive?.content ?: "Сотрудник")
                            put("role", (payload["role"]?.jsonPrimitive?.content ?: "cashier").lowercase())
                        })
                    }
                    // Неизвестный тип — это ОШИБКА, а не "успешно".
                    // Раньше здесь стояло else -> Unit, из-за чего операции
                    // (например, register_org) тихо пропадали.
                    else -> error("Неизвестный тип операции синхронизации: ${item.type}")
                }
            }.isSuccess

            if (ok) {
                doneIds += item.localId
                if (item.type == "sale") salesDao.setSyncStatus(item.clientUuid, SyncStatus.DONE)
                pushed++
            } else {
                val attempts = item.attempts + 1
                syncQueueDao.markError(
                    id = item.localId,
                    error = AppStrings.get(R.string.sync_op_waiting),
                    nextAttemptAt = System.currentTimeMillis() + SyncMappers.backoffMillis(attempts),
                )
            }
        }
        if (doneIds.isNotEmpty()) syncQueueDao.markDone(doneIds)
        return pushed
    }

    private suspend fun pullDirectFromSupabase(token: String?, pharmacyId: String): Int {
        if (token.isNullOrBlank()) return 0
        val since = settings.cursorValue()
        val rows = supabaseApi.pullInventory(token, pharmacyId, since)
        val now = System.currentTimeMillis()
        val entities = rows.mapNotNull { SyncMappers.toInventoryEntity(it, pharmacyId, now) }
        if (entities.isNotEmpty()) {
            inventoryDao.upsertAll(entities)
            rows.lastOrNull()?.serverUpdatedAt?.let { settings.setCursor(it) }
        }
        return entities.size
    }

    private fun parsePayload(payloadJson: String): JsonObject =
        runCatching { json.parseToJsonElement(payloadJson).jsonObject }
            .getOrElse { JsonObject(emptyMap()) }

    private companion object {
        const val BATCH_SIZE = 100
        const val MAX_BATCHES_PER_RUN = 10
    }
}
