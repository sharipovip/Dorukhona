package com.darmon.app.data.sync

import com.darmon.app.data.local.CatalogUpdater
import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.entity.CatalogMetaEntity
import com.darmon.app.data.local.entity.MedicineEntity
import com.darmon.app.data.local.entity.SyncQueueEntity
import com.darmon.app.data.local.entity.SyncStatus
import com.darmon.app.data.remote.SupabaseApiException
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.remote.SyncApi
import com.darmon.app.data.remote.SyncGatewayException
import com.darmon.app.data.remote.dto.PushRequest
import com.darmon.app.data.remote.dto.SyncOperationDto
import com.darmon.app.di.AppVersion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import com.darmon.app.R
import com.darmon.app.core.AppStrings

data class SyncReport(
    val pushed: Int = 0,
    val duplicates: Int = 0,
    val rejected: Int = 0,
    /** HTTP 200 is not enough: every queued operation must be acknowledged. */
    val unconfirmed: Int = 0,
    /** Operations that are still pending after this run; never call that run fully confirmed. */
    val remainingOutbox: Int = 0,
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
    val isOk: Boolean
        get() = fatalError == null && !networkError && rejected == 0 && unconfirmed == 0 &&
            remainingOutbox == 0 && !loyaltySyncError && !expenseCatalogSyncError
}

data class PushOutcome(
    val pushed: Int = 0,
    val duplicates: Int = 0,
    val rejected: Int = 0,
    val unconfirmed: Int = 0,
)

/**
 * Оркестратор синхронизации:
 *  1) Если задан API_BASE_URL — сначала идёт через защищённый шлюз Cloudflare Worker (100k+ пользователей).
 *  2) При недоступности шлюза или отсутствии API_BASE_URL используется прямой
 *     Supabase fallback с public key и JWT текущего пользователя (RLS).
 *  3) Если нет интернета — касса и склад продолжают летать из локального SQLite, а чеки ждут в sync_queue.
 */
@Singleton
class SyncEngine @Inject constructor(
    private val api: SyncApi,
    private val supabaseApi: SupabaseCloudApi,
    private val syncQueueDao: SyncQueueDao,
    private val catalogDao: CatalogDao,
    private val inventoryDao: InventoryDao,
    private val salesDao: SalesDao,
    private val catalogUpdater: CatalogUpdater,
    private val settings: SyncSettings,
    private val expenseCatalogSync: ExpenseCatalogSyncCoordinator,
    private val loyaltyAccrualSync: LoyaltyAccrualSyncCoordinator,
    private val json: Json,
    @AppVersion private val appVersion: String,
) {

    /** Periodic and immediate WorkManager jobs may overlap; serialize the outbox. */
    private val syncMutex = Mutex()

    suspend fun syncNow(): SyncReport = syncMutex.withLock {
        syncNowLocked()
    }

    private suspend fun syncNowLocked(): SyncReport {
        runCatching { catalogUpdater.seedCatalogIfEmpty() }

        val pharmacyId = settings.pharmacyIdValue()
            ?: return failedReport(AppStrings.get(R.string.sync_error_no_pharmacy))
        val staffId = settings.staffIdValue()?.takeIf { it.isNotBlank() }
            ?: return failedReport(AppStrings.get(R.string.sync_error_no_session))

        if (!api.isConfigured && !supabaseApi.isConfigured) {
            return failedReport(AppStrings.get(R.string.sync_local_only_report))
        }

        syncQueueDao.resetStuck()
        runCatching { ensureCustomMedicineOperationsQueued(staffId) }
            .onFailure { Timber.w(it, "Не удалось восстановить операции пользовательского каталога") }
        runCatching { refreshAccessTokenIfNeeded() }
            .onFailure { Timber.w(it, "Не удалось обновить access token; сервер проверит текущую сессию") }
        var report = SyncReport()

        if (api.isConfigured) {
            runCatching { updateCatalog() }
                .onSuccess { (version, updated) ->
                    report = report.copy(catalogVersion = version, catalogUpdated = updated)
                }
                .onFailure {
                    Timber.w(it, "Каталог не обновлён — продолжаем с текущим")
                }

            // API_BASE_URL is preferred, but it must not turn a temporary Worker
            // outage into a permanent sync outage. The direct path still uses
            // only the public Supabase key plus this user's JWT; no service key
            // is ever placed in the APK.
            val directToken = settings.accessTokenValue()?.takeIf { it.isNotBlank() }
            val canUseDirectFallback = supabaseApi.isConfigured && directToken != null
            var pushFailed = false

            runCatching { pushViaGateway(staffId) }
                .onSuccess { outcome ->
                    report = report.copy(
                        pushed = outcome.pushed,
                        duplicates = outcome.duplicates,
                        rejected = outcome.rejected,
                        unconfirmed = outcome.unconfirmed,
                    )
                }
                .onFailure { gatewayError ->
                    Timber.w(gatewayError, "Отправка через шлюз не удалась; проверяем прямой Supabase fallback")
                    if (canUseDirectFallback) {
                        runCatching {
                            // Gateway may have marked a batch in_flight before
                            // the connection failed. Re-open it before retrying
                            // through the idempotent Supabase RPC.
                            syncQueueDao.resetStuck()
                            pushDirectToSupabase(directToken, staffId)
                        }
                            .onSuccess { outcome ->
                                report = report.copy(
                                    pushed = outcome.pushed,
                                    duplicates = outcome.duplicates,
                                    rejected = outcome.rejected,
                                    unconfirmed = outcome.unconfirmed,
                                )
                                Timber.i("Push подтверждён прямым Supabase fallback после ошибки шлюза")
                            }
                            .onFailure { directError ->
                                pushFailed = true
                                Timber.w(directError, "Прямой fallback push также не удался")
                                report = report.copy(
                                    networkError = true,
                                    fatalError = syncFailureMessage(directError, push = true),
                                )
                            }
                    } else {
                        pushFailed = true
                        report = report.copy(
                            networkError = true,
                            fatalError = syncFailureMessage(gatewayError, push = true, gateway = true),
                        )
                    }
                }

            runCatching { pullViaGateway(pharmacyId) }
                .onSuccess { count -> report = report.copy(pulledInventory = count) }
                .onFailure { gatewayError ->
                    Timber.w(gatewayError, "Приём дельт через шлюз не удался; проверяем прямой Supabase fallback")
                    if (canUseDirectFallback) {
                        runCatching { pullDirectFromSupabase(directToken, pharmacyId) }
                            .onSuccess { count ->
                                report = report.copy(
                                    pulledInventory = count,
                                    networkError = pushFailed,
                                    fatalError = if (pushFailed) report.fatalError else null,
                                )
                                Timber.i("Pull подтверждён прямым Supabase fallback после ошибки шлюза")
                            }
                            .onFailure { directError ->
                                Timber.w(directError, "Прямой fallback pull также не удался")
                                report = report.copy(
                                    networkError = true,
                                    fatalError = report.fatalError ?: syncFailureMessage(directError, push = false),
                                )
                            }
                    } else {
                        report = report.copy(
                            networkError = true,
                            fatalError = report.fatalError ?: syncFailureMessage(gatewayError, push = false, gateway = true),
                        )
                    }
                }
        } else {
            // Прямая синхронизация с Supabase требует действующий токен. Без него
            // пропущенные push/pull не должны выглядеть как подтверждённый успех.
            val token = settings.accessTokenValue()
            if (token.isNullOrBlank()) {
                report = report.copy(fatalError = AppStrings.get(R.string.sync_error_no_session))
            } else {
                runCatching { pushDirectToSupabase(token, staffId) }
                    .onSuccess { outcome ->
                        report = report.copy(
                            pushed = outcome.pushed,
                            duplicates = outcome.duplicates,
                            rejected = outcome.rejected,
                            unconfirmed = outcome.unconfirmed,
                        )
                    }
                    .onFailure { error ->
                        Timber.w(error, "Прямая отправка в Supabase отложена")
                        report = report.copy(
                            networkError = true,
                            fatalError = syncFailureMessage(error, push = true),
                        )
                    }

                runCatching { pullDirectFromSupabase(token, pharmacyId) }
                    .onSuccess { count -> report = report.copy(pulledInventory = count) }
                    .onFailure { error ->
                        Timber.w(error, "Прямое получение остатков из Supabase отложено")
                        report = report.copy(
                            networkError = true,
                            fatalError = report.fatalError ?: syncFailureMessage(error, push = false),
                        )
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

        val remainingOutbox = runCatching { syncQueueDao.countUnsent(staffId) }
            .onFailure { Timber.w(it, "Не удалось проверить остаток outbox") }
            .getOrElse { Int.MAX_VALUE }
        report = report.copy(remainingOutbox = remainingOutbox)

        if (report.isOk) {
            settings.setLastSync(System.currentTimeMillis())
            settings.setLastError(null)
        } else {
            // A failed pull can have no exception message in fatalError; keep a
            // non-empty marker so the UI never reports an unconfirmed sync as OK.
            settings.setLastError(
                report.fatalError?.takeIf { it.isNotBlank() }
                    ?: when {
                        report.rejected > 0 -> AppStrings.get(R.string.sync_op_rejected)
                        report.unconfirmed > 0 -> AppStrings.get(R.string.sync_op_unconfirmed)
                        report.remainingOutbox > 0 -> AppStrings.get(R.string.sync_op_waiting)
                        report.loyaltySyncError || report.expenseCatalogSyncError ->
                            AppStrings.get(R.string.sync_error_not_confirmed)
                        else -> AppStrings.get(R.string.sync_error_not_confirmed)
                    },
            )
        }
        return report
    }

    private suspend fun failedReport(message: String): SyncReport {
        settings.setLastError(message)
        return SyncReport(fatalError = message)
    }

    /**
     * APKs released before medicine_upsert could already have custom medicines
     * and stock receipts in separate local databases. Reconstruct any missing
     * catalog operation before sending those rows. This also repairs a crash
     * between the catalog write and outbox write, without deleting or rewriting
     * the user's local stock history.
     */
    private suspend fun ensureCustomMedicineOperationsQueued(ownerStaffId: String) {
        val stockRows = syncQueueDao.unsentStockOperations(ownerStaffId)
        val firstStockByMedicine = stockRows
            .mapNotNull { row -> medicineIdFromPayload(row.payloadJson)?.let { it to row } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, rows) -> rows.minWithOrNull(compareBy<SyncQueueEntity> { it.createdAt }.thenBy { it.localId }) }
        val customMedicines = catalogDao.customMedicines()
        if (customMedicines.isEmpty()) return

        val knownMedicineIds = syncQueueDao.allMedicineUpsertPayloads()
            .mapNotNull { payload -> medicineIdFromPayload(payload) }
            .toMutableSet()

        for (medicine in customMedicines) {
            val medicineId = medicine.id
            if (medicineId in knownMedicineIds) continue
            // Pull hydrates the catalog from another device. Do not turn that
            // remote row into a new local write on the next periodic run.
            if (catalogDao.meta("remote_custom:$medicineId") == "1") continue
            val firstStock = firstStockByMedicine[medicineId]
            val operationTime = medicine.updatedAt.takeIf { it > 0L }
                ?: firstStock?.occurredAt
                ?: System.currentTimeMillis()
            syncQueueDao.enqueue(
                SyncQueueEntity(
                    clientUuid = UUID.randomUUID().toString(),
                    type = "medicine_upsert",
                    payloadJson = customMedicinePayload(medicine),
                    // The dependency must sort before an old stock row even
                    // when both events were created in the same millisecond.
                    createdAt = firstStock?.let { stock ->
                        if (stock.createdAt == Long.MIN_VALUE) Long.MIN_VALUE else stock.createdAt - 1L
                    } ?: operationTime,
                    occurredAt = operationTime,
                    status = SyncStatus.PENDING,
                    ownerStaffId = ownerStaffId,
                )
            )
            knownMedicineIds += medicineId
            Timber.i("В очередь добавлен пропущенный medicine_upsert для %s", medicineId)
        }
    }

    private fun medicineIdFromPayload(payloadJson: String): String? =
        runCatching {
            json.parseToJsonElement(payloadJson)
                .jsonObject["medicine_id"]
                ?.jsonPrimitive
                ?.contentOrNull
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()

    private fun customMedicinePayload(medicine: MedicineEntity): String = buildJsonObject {
        put("medicine_id", medicine.id)
        put("external_key", medicine.externalKey ?: "custom-${medicine.id}")
        put("name_tg", medicine.nameTg)
        put("name_ru", medicine.nameRu ?: medicine.nameTg)
        put("active_ingredient_tg", medicine.activeIngredientTg ?: "")
        put("active_ingredient_ru", medicine.activeIngredientRu ?: "")
        put("dosage", medicine.dosage ?: "")
        put("dosage_form_tg", medicine.dosageFormTg ?: "")
        put("dosage_form_ru", medicine.dosageFormRu ?: "")
        put("barcode", medicine.barcode ?: "")
        medicine.analogGroupId?.let { put("analog_group_id", it) }
        put("category_key", medicine.categoryKey ?: "other")
        put("is_otc", medicine.isOtc)
        put("dose_mg", medicine.doseMg)
        put("unit", medicine.unit)
    }.toString()

    private fun syncFailureMessage(error: Throwable, push: Boolean, gateway: Boolean = false): String {
        if (error.message == AppStrings.get(R.string.sync_error_no_session)) {
            return AppStrings.get(R.string.sync_error_no_session)
        }

        val status = when (error) {
            is SyncGatewayException -> error.statusCode
            is SupabaseApiException -> error.statusCode
            else -> null
        }
        return when {
            status == 401 || status == 403 -> AppStrings.get(R.string.sync_error_session_rejected)
            gateway && status == 404 ->
                AppStrings.get(R.string.sync_error_gateway_not_found)
            gateway || error is SyncGatewayException ->
                AppStrings.get(R.string.sync_error_gateway_unavailable)
            else -> AppStrings.get(
                if (push) R.string.sync_error_direct_push else R.string.sync_error_direct_pull,
            )
        }
    }

    /** Convert safe server error codes into text that can be shown in Issues. */
    private fun operationFailureMessage(error: Throwable?): String {
        val code = when (error) {
            is SupabaseApiException -> error.errorCode ?: error.serverMessage
            is SyncGatewayException -> error.serverCode ?: error.serverMessage
            else -> null
        }.orEmpty().lowercase()
        return when {
            code.contains("permission") || code.contains("access") || code.contains("denied") ||
                code.contains("role") || code == "42501" ->
                AppStrings.get(R.string.sync_op_not_allowed)
            code.contains("invalid") || code.contains("required") || code == "22023" ->
                AppStrings.get(R.string.sync_op_invalid)
            code.contains("duplicate") || code.contains("conflict") || code == "23505" ->
                AppStrings.get(R.string.sync_op_conflict)
            else -> AppStrings.get(R.string.sync_op_rejected)
        }
    }

    private fun operationFailureMessage(reason: String?): String =
        operationFailureMessage(
            reason?.let { SyncGatewayException(422, "operation", serverCode = it, cause = IllegalStateException(it)) },
        )

    private suspend fun refreshAccessTokenIfNeeded() {
        if (!supabaseApi.isConfigured) return
        settings.accessTokenValue()?.takeIf { it.isNotBlank() } ?: return
        val expiresAt = settings.accessTokenExpiresAtValue()
        if (expiresAt == 0L || expiresAt - System.currentTimeMillis() > TOKEN_REFRESH_SKEW_MS) return
        val refresh = settings.refreshTokenValue()?.takeIf { it.isNotBlank() } ?: return
        val response = supabaseApi.refreshSession(refresh)
        val access = response.accessToken?.takeIf { it.isNotBlank() } ?: return
        val nextRefresh = response.refreshToken?.takeIf { it.isNotBlank() } ?: refresh
        val nextExpiry = response.expiresIn?.takeIf { it > 0L }?.let {
            System.currentTimeMillis() + it * 1000L
        } ?: expiresAt
        settings.setSessionTokens(access, nextRefresh, nextExpiry)
        Timber.d("Supabase session refreshed")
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

    private suspend fun pushViaGateway(ownerStaffId: String): PushOutcome {
        var pushed = 0
        var duplicates = 0
        var rejected = 0
        var unconfirmed = 0

        repeat(MAX_BATCHES_PER_RUN) {
            val batch = syncQueueDao.takeBatch(
                now = System.currentTimeMillis(),
                limit = BATCH_SIZE,
                ownerStaffId = ownerStaffId,
            )
            if (batch.isEmpty()) return PushOutcome(pushed, duplicates, rejected, unconfirmed)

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
                val reason = operationFailureMessage(op.reason)
                syncQueueDao.markConflict(
                    id = item.localId,
                    error = reason,
                    neverAt = Long.MAX_VALUE,
                )
                salesDao.markNeedsReview(op.clientUuid, reason)
                rejected++
            }

            if (doneIds.isNotEmpty()) syncQueueDao.markDone(doneIds)

            val missingAcknowledgements = batch.filter { it.clientUuid !in handled }
            unconfirmed += missingAcknowledgements.size
            missingAcknowledgements.forEach { item ->
                val attempts = item.attempts + 1
                syncQueueDao.markError(
                    id = item.localId,
                    error = AppStrings.get(R.string.sync_op_unconfirmed),
                    nextAttemptAt = System.currentTimeMillis() + SyncMappers.backoffMillis(attempts),
                )
            }

            if (batch.size < BATCH_SIZE) return PushOutcome(pushed, duplicates, rejected, unconfirmed)
        }
        return PushOutcome(pushed, duplicates, rejected, unconfirmed)
    }

    private suspend fun pullViaGateway(pharmacyId: String): Int {
        val since = settings.cursorValue()
        val response = api.pull(since, pharmacyId)
        return applyPullResponse(response, pharmacyId)
    }

    /**
     * Direct Supabase is a real fallback, not a best-effort single item path.
     * Drain the same number of batches as the Worker path and mark each
     * acknowledgement immediately, so a later network error cannot leave
     * already-confirmed rows in IN_FLIGHT until the next run.
     */
    private suspend fun pushDirectToSupabase(token: String?, ownerStaffId: String): PushOutcome {
        if (token.isNullOrBlank()) return PushOutcome()
        var pushed = 0
        var duplicates = 0
        var rejected = 0
        var unconfirmed = 0

        repeat(MAX_BATCHES_PER_RUN) {
            val batch = syncQueueDao.takeBatch(
                now = System.currentTimeMillis(),
                limit = BATCH_SIZE,
                ownerStaffId = ownerStaffId,
            )
            if (batch.isEmpty()) return PushOutcome(pushed, duplicates, rejected, unconfirmed)

            for (item in batch) {
                syncQueueDao.markInFlight(listOf(item.localId))
                val response = try {
                    supabaseApi.applySyncOperation(
                        accessToken = token,
                        operation = SyncOperationDto(
                            clientUuid = item.clientUuid,
                            type = item.type,
                            occurredAt = Instant.ofEpochMilli(item.occurredAt).toString(),
                            payload = parsePayload(item.payloadJson),
                        ),
                        deviceId = settings.deviceId,
                    )
                } catch (error: Throwable) {
                    Timber.w(error, "Прямая атомарная операция отложена: ${item.type}")
                    val status = (error as? SupabaseApiException)?.statusCode
                    // 404 is normally an unavailable/missing RPC deployment,
                    // not a bad business operation. Keep it retryable just like
                    // timeout, rate limiting and 5xx responses.
                    //
                    // 403 is NOT retryable: PostgREST returns it for a row-level
                    // business denial (another organization's medicine, an
                    // inactive medicine). Retrying forever left the receipt in
                    // the outbox and every sync run reported a session error.
                    val retryable = error !is SupabaseApiException ||
                        status == 401 || status == 404 ||
                        status == 408 || status == 429 || (status != null && status >= 500)
                    if (retryable) {
                        val attempts = item.attempts + 1
                        syncQueueDao.markError(
                            id = item.localId,
                            error = AppStrings.get(R.string.sync_op_waiting),
                            nextAttemptAt = System.currentTimeMillis() + SyncMappers.backoffMillis(attempts),
                        )
                        throw error
                    }
                    val reason = operationFailureMessage(error)
                    syncQueueDao.markConflict(id = item.localId, error = reason, neverAt = Long.MAX_VALUE)
                    salesDao.markNeedsReview(item.clientUuid, reason)
                    rejected++
                    continue
                }

                when (response["status"]?.jsonPrimitive?.contentOrNull) {
                    "applied" -> {
                        syncQueueDao.markDone(listOf(item.localId))
                        if (item.type == "sale") salesDao.setSyncStatus(item.clientUuid, SyncStatus.DONE)
                        pushed++
                    }
                    "duplicate" -> {
                        syncQueueDao.markDone(listOf(item.localId))
                        if (item.type == "sale") salesDao.setSyncStatus(item.clientUuid, SyncStatus.DONE)
                        duplicates++
                    }
                    else -> {
                        // A JSON response without an explicit applied/duplicate
                        // acknowledgement is never success, even over HTTP 200.
                        val attempts = item.attempts + 1
                        syncQueueDao.markError(
                            id = item.localId,
                            error = AppStrings.get(R.string.sync_op_unconfirmed),
                            nextAttemptAt = System.currentTimeMillis() + SyncMappers.backoffMillis(attempts),
                        )
                        unconfirmed++
                    }
                }
            }

            if (batch.size < BATCH_SIZE) return PushOutcome(pushed, duplicates, rejected, unconfirmed)
        }
        return PushOutcome(pushed, duplicates, rejected, unconfirmed)
    }

    private suspend fun pullDirectFromSupabase(token: String?, pharmacyId: String): Int {
        if (token.isNullOrBlank()) return 0
        val since = settings.cursorValue()
        val response = supabaseApi.pullInventory(token, pharmacyId, since)
        return applyPullResponse(response, pharmacyId)
    }

    /**
     * Серверная заглушка «Товар 4baf9a2d» появляется, если сборка прислала
     * складскую операцию без названия препарата. Если такой же товар уже есть
     * локально с настоящим названием — оставляем локальные данные: иначе
     * добавленный товар после синхронизации «переезжает» в конец справочника
     * под чужим именем и выглядит как пропавший.
     */
    private suspend fun keepLocalNamesOfCustomMedicines(
        rows: List<MedicineEntity>,
    ): List<MedicineEntity> {
        val stubs = rows.filter {
            it.externalKey?.startsWith("custom-") == true &&
                !it.deleted &&
                SyncMappers.isPlaceholderMedicineName(it.nameTg)
        }
        if (stubs.isEmpty()) return rows
        val localById = stubs.map { it.id }
            .chunked(400)                       // лимит параметров SQLite — 999
            .flatMap { ids -> catalogDao.byIds(ids) }
            .associateBy { it.id }
        if (localById.isEmpty()) return rows
        return rows.map { remote ->
            val local = localById[remote.id] ?: return@map remote
            if (local.deleted || SyncMappers.isPlaceholderMedicineName(local.nameTg)) return@map remote
            remote.copy(
                nameTg = local.nameTg,
                nameRu = local.nameRu,
                searchName = local.searchName,
                activeIngredientTg = local.activeIngredientTg,
                activeIngredientRu = local.activeIngredientRu,
                dosage = local.dosage,
                dosageFormTg = local.dosageFormTg,
                dosageFormRu = local.dosageFormRu,
                barcode = local.barcode,
                unit = local.unit,
                categoryKey = local.categoryKey,
                isOtc = local.isOtc,
                isPrescription = local.isPrescription,
                doseMg = local.doseMg,
            )
        }
    }

    /** Apply inventory, batch and organization-medicine data before advancing the cursor. */
    private suspend fun applyPullResponse(
        response: com.darmon.app.data.remote.dto.PullResponse,
        pharmacyId: String,
    ): Int {
        val now = System.currentTimeMillis()
        val medicines = keepLocalNamesOfCustomMedicines(
            response.tables.medicines.mapNotNull(SyncMappers::toMedicineEntity),
        )
        if (medicines.isNotEmpty()) {
            catalogDao.upsertMedicines(medicines)
            medicines
                .filter { it.externalKey?.startsWith("custom-") == true }
                .forEach { catalogDao.putMeta(CatalogMetaEntity("remote_custom:${it.id}", "1")) }
        }

        val entities = response.tables.inventory.mapNotNull { row ->
            SyncMappers.toInventoryEntity(row, pharmacyId, now)
        }
        if (entities.isNotEmpty()) {
            // Сервер хранит остаток со своим id — вытесняем локальные дубли,
            // иначе на один товар остаётся две строки и остаток «плавает».
            // 400 пар = 800 параметров, меньше лимита SQLite (999).
            entities.chunked(400).forEach { chunk ->
                inventoryDao.deleteStaleRows(
                    pharmacyId = pharmacyId,
                    medicineIds = chunk.map { it.medicineId },
                    keepIds = chunk.map { it.id },
                )
            }
            inventoryDao.upsertAll(entities)
        }

        val batches = response.tables.batches.mapNotNull { row ->
            SyncMappers.toInventoryBatchEntity(row, pharmacyId, now)
        }
        if (batches.isNotEmpty()) inventoryDao.upsertBatches(batches)

        val nextCursor = response.cursor?.takeIf { it.hasMore }?.next
        when {
            !nextCursor.isNullOrBlank() -> settings.setCursor(nextCursor)
            !response.serverTime.isNullOrBlank() -> settings.setCursor(response.serverTime!!)
        }
        return entities.size
    }

    private fun parsePayload(payloadJson: String): JsonObject =
        runCatching { json.parseToJsonElement(payloadJson).jsonObject }
            .getOrElse { JsonObject(emptyMap()) }

    private companion object {
        const val BATCH_SIZE = 100
        const val MAX_BATCHES_PER_RUN = 10
        const val TOKEN_REFRESH_SKEW_MS = 60_000L
    }
}
