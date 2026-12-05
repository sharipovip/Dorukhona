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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    val isOk: Boolean
        get() = fatalError == null && !networkError && rejected == 0 && !loyaltySyncError && !expenseCatalogSyncError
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
                    .onSuccess { (pushed, duplicates, rejected) ->
                        report = report.copy(pushed = pushed, duplicates = duplicates, rejected = rejected)
                    }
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

        val nextCursor = response.cursor?.takeIf { it.hasMore }?.next
        when {
            !nextCursor.isNullOrBlank() -> settings.setCursor(nextCursor)
            !response.serverTime.isNullOrBlank() -> settings.setCursor(response.serverTime!!)
        }
        return entities.size
    }

    private suspend fun pushDirectToSupabase(token: String?): Triple<Int, Int, Int> {
        if (token.isNullOrBlank()) return Triple(0, 0, 0)
        val batch = syncQueueDao.takeBatch(now = System.currentTimeMillis(), limit = BATCH_SIZE)
        if (batch.isEmpty()) return Triple(0, 0, 0)

        var pushed = 0
        var duplicates = 0
        var rejected = 0
        val doneIds = mutableListOf<Long>()

        for (item in batch) {
            syncQueueDao.markInFlight(listOf(item.localId))
            val result = runCatching {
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
            }
            result.onSuccess { response ->
                when (response["status"]?.jsonPrimitive?.content) {
                    "applied" -> {
                        doneIds += item.localId
                        if (item.type == "sale") salesDao.setSyncStatus(item.clientUuid, SyncStatus.DONE)
                        pushed++
                    }
                    "duplicate" -> {
                        doneIds += item.localId
                        if (item.type == "sale") salesDao.setSyncStatus(item.clientUuid, SyncStatus.DONE)
                        duplicates++
                    }
                    else -> {
                        val attempts = item.attempts + 1
                        syncQueueDao.markError(
                            id = item.localId,
                            error = AppStrings.get(R.string.sync_op_unconfirmed),
                            nextAttemptAt = System.currentTimeMillis() + SyncMappers.backoffMillis(attempts),
                        )
                    }
                }
            }.onFailure { error ->
                Timber.w(error, "Прямая атомарная операция отложена: ${item.type}")
                val attempts = item.attempts + 1
                syncQueueDao.markError(
                    id = item.localId,
                    error = error.message?.take(200) ?: AppStrings.get(R.string.sync_op_waiting),
                    nextAttemptAt = System.currentTimeMillis() + SyncMappers.backoffMillis(attempts),
                )
                rejected++
            }
        }
        if (doneIds.isNotEmpty()) syncQueueDao.markDone(doneIds)
        return Triple(pushed, duplicates, rejected)
    }

    private suspend fun pullDirectFromSupabase(token: String?, pharmacyId: String): Int {
        if (token.isNullOrBlank()) return 0
        val since = settings.cursorValue()
        val response = supabaseApi.pullInventory(token, pharmacyId, since)
        val now = System.currentTimeMillis()
        val entities = response.tables.inventory.mapNotNull { row ->
            SyncMappers.toInventoryEntity(row, pharmacyId, now)
        }
        if (entities.isNotEmpty()) inventoryDao.upsertAll(entities)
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
