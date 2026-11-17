package com.darmon.app.data.sync

import com.darmon.app.data.local.CatalogUpdater
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.entity.SyncStatus
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.repository.MedicinePhotoRepository
import com.darmon.app.data.remote.SyncApi
import com.darmon.app.data.remote.dto.PushRequest
import com.darmon.app.data.remote.dto.SyncOperationDto
import com.darmon.app.di.AppVersion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

data class SyncReport(
    val pushed: Int = 0,
    val duplicates: Int = 0,
    val rejected: Int = 0,
    val pulledInventory: Int = 0,
    val catalogVersion: String? = null,
    val catalogUpdated: Boolean = false,
    val fatalError: String? = null,
    val networkError: Boolean = false,
) {
    val isOk: Boolean get() = fatalError == null && !networkError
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
    private val photoRepository: MedicinePhotoRepository,
    private val settings: SyncSettings,
    private val json: Json,
    @AppVersion private val appVersion: String,
) {

    suspend fun syncNow(): SyncReport {
        runCatching { catalogUpdater.seedCatalogIfEmpty() }

        val pharmacyId = settings.pharmacyIdValue()
            ?: return SyncReport(fatalError = "Филиал не выбран")

        if (!api.isConfigured && !supabaseApi.isConfigured) {
            return SyncReport(fatalError = "Работаем автономно (локальный SQLite)")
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
                    report = report.copy(networkError = true, fatalError = it.message)
                }

            runCatching { pullViaGateway(pharmacyId) }
                .onSuccess { count -> report = report.copy(pulledInventory = count) }
                .onFailure {
                    Timber.w(it, "Приём дельт через шлюз не удался")
                    report = report.copy(networkError = true)
                }
        } else {
            // Прямая синхронизация с Supabase при отсутствии промежуточного Worker'а
            val token = settings.accessTokenValue()
            runCatching { pushDirectToSupabase(token) }
                .onSuccess { pushed -> report = report.copy(pushed = pushed) }
                .onFailure {
                    Timber.w(it, "Прямая отправка в Supabase отложена")
                    report = report.copy(networkError = true, fatalError = it.message)
                }

            runCatching { pullDirectFromSupabase(token, pharmacyId) }
                .onSuccess { count -> report = report.copy(pulledInventory = count) }
                .onFailure {
                    Timber.w(it, "Прямое получение остатков из Supabase отложено")
                    report = report.copy(networkError = true)
                }
        }

        // Фото упаковок, сохранённые офлайн, догружаем в Storage в фоне.
        runCatching { photoRepository.syncPendingPhotos() }
            .onFailure { Timber.w(it, "Фото пока не выгрузились") }

        if (report.isOk) {
            settings.setLastSync(System.currentTimeMillis())
            settings.setLastError(null)
        } else {
            settings.setLastError(report.fatalError)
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
                    error = op.reason ?: "отклонено сервером",
                    neverAt = Long.MAX_VALUE,
                )
                salesDao.markNeedsReview(op.clientUuid, op.reason ?: "отклонено сервером")
                rejected++
            }

            if (doneIds.isNotEmpty()) syncQueueDao.markDone(doneIds)

            batch.filter { it.clientUuid !in handled }.forEach { item ->
                val attempts = item.attempts + 1
                syncQueueDao.markError(
                    id = item.localId,
                    error = "сервер не подтвердил операцию",
                    nextAttemptAt = System.currentTimeMillis() + SyncMappers.backoffMillis(attempts),
                )
            }

            if (batch.size < BATCH_SIZE) return Triple(pushed, duplicates, rejected)
        }
        return Triple(pushed, duplicates, rejected)
    }

    private suspend fun pullViaGateway(pharmacyId: String): Int {
        val since = settings.cursorValue()
        val response = api.pull(since)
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
                        val head = payload["sale"]?.jsonObject
                        if (head != null) {
                            supabaseApi.postRow(token, "sales", head)
                        }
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

                        payload["items"]?.jsonArray?.forEach { element ->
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
                    error = "ожидание синхронизации",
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
