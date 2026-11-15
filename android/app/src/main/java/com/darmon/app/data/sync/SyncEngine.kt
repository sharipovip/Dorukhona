package com.darmon.app.data.sync

import com.darmon.app.data.local.CatalogUpdater
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.entity.SyncStatus
import com.darmon.app.data.remote.SyncApi
import com.darmon.app.data.remote.dto.PushRequest
import com.darmon.app.data.remote.dto.SyncOperationDto
import com.darmon.app.di.AppVersion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Что получилось за один проход синхронизации. */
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
 * Оркестратор синхронизации: каталог → отправка очереди → приём изменений.
 *
 * Порядок именно такой: сначала каталог и остатки, потом чеки. Если сети мало,
 * устройство успеет хотя бы получить актуальные данные, а чеки уйдут позже —
 * они никуда не денутся, потому что лежат в sync_queue.
 */
@Singleton
class SyncEngine @Inject constructor(
    private val api: SyncApi,
    private val syncQueueDao: SyncQueueDao,
    private val inventoryDao: InventoryDao,
    private val salesDao: SalesDao,
    private val catalogUpdater: CatalogUpdater,
    private val settings: SyncSettings,
    private val json: Json,
    @AppVersion private val appVersion: String,
) {

    suspend fun syncNow(): SyncReport {
        // Пустая база (первый запуск) — наполняем демо-справочником из APK
        runCatching { catalogUpdater.seedDemoCatalogIfEmpty() }

        // Сборка без адреса шлюза — это нормально: касса работает офлайн,
        // чеки копятся и уйдут, когда адрес появится (после деплоя Worker'а).
        if (!api.isConfigured) {
            return SyncReport(fatalError = "Адрес шлюза не задан — работаем офлайн")
        }

        val pharmacyId = settings.pharmacyIdValue()
            ?: return SyncReport(fatalError = "Филиал не выбран")

        // «зависшие» IN_FLIGHT — обычно процесс убили во время отправки
        syncQueueDao.resetStuck()

        var report = SyncReport()

        // 1. Каталог: сначала дельта (маленькая), снапшот — только если дельты нет
        runCatching { updateCatalog() }
            .onSuccess { (version, updated) ->
                report = report.copy(catalogVersion = version, catalogUpdated = updated)
            }
            .onFailure {
                Timber.w(it, "Каталог не обновлён — продолжаем с текущим")
                report = report.copy(fatalError = it.message)
            }

        // 2. Отправка очереди
        runCatching { pushAll(pharmacyId) }
            .onSuccess { (pushed, dups, rejected) ->
                report = report.copy(pushed = pushed, duplicates = dups, rejected = rejected, fatalError = null)
            }
            .onFailure {
                Timber.w(it, "Отправка не удалась — чеки остались в очереди")
                report = report.copy(networkError = true, fatalError = it.message)
            }

        // 3. Приём изменений (остатки, цены, пороги)
        runCatching { pullChanges(pharmacyId) }
            .onSuccess { count -> report = report.copy(pulledInventory = count) }
            .onFailure {
                Timber.w(it, "Приём изменений не удался")
                report = report.copy(networkError = true)
            }

        if (report.isOk) {
            settings.setLastSync(System.currentTimeMillis())
            settings.setLastError(null)
        } else {
            settings.setLastError(report.fatalError)
        }
        return report
    }

    // ------------------------------------------------------------------ каталог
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
            Timber.i("Каталог обновлён дельтой до %s", manifest.version)
        } else {
            val snapshotUrl = manifest.snapshot?.url
                ?: return current to false     // снапшота нет — остаёмся на текущей версии
            val bytes = api.download(snapshotUrl)
            catalogUpdater.applySnapshot(bytes.inputStream(), manifest.version, manifest.snapshot?.sha256)
                .getOrThrow()
            Timber.i("Каталог загружен снапшотом %s", manifest.version)
        }
        return manifest.version to true
    }

    // ----------------------------------------------------------------- отправка
    private suspend fun pushAll(pharmacyId: String): Triple<Int, Int, Int> {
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

            val response = api.push(request)   // здесь сеть может бросить — это нормально, уйдёт в retry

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

            // Сервер уже видел этот client_uuid — значит операция применена ранее.
            // Это и есть идемпотентность: не отправляем второй раз и не задваиваем чек.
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
                    neverAt = Long.MAX_VALUE,            // больше не пытаемся
                )
                salesDao.markNeedsReview(op.clientUuid, op.reason ?: "отклонено сервером")
                rejected++
            }

            if (doneIds.isNotEmpty()) syncQueueDao.markDone(doneIds)

            // всё, что сервер не упомянул вовсе, повторяем с задержкой
            batch.filter { it.clientUuid !in handled }.forEach { item ->
                val attempts = item.attempts + 1
                syncQueueDao.markError(
                    id = item.localId,
                    error = "сервер не подтвердил операцию",
                    nextAttemptAt = System.currentTimeMillis() + SyncMappers.backoffMillis(attempts),
                )
            }

            // Если эта пачка ушла целиком — сразу пробуем следующую
            if (batch.size < BATCH_SIZE) return Triple(pushed, duplicates, rejected)
        }
        return Triple(pushed, duplicates, rejected)
    }

    private fun parsePayload(payloadJson: String): JsonObject =
        runCatching { json.parseToJsonElement(payloadJson).jsonObject }
            .getOrElse { JsonObject(emptyMap()) }

    // ------------------------------------------------------------------- приём
    private suspend fun pullChanges(pharmacyId: String): Int {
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

    private companion object {
        const val BATCH_SIZE = 100
        const val MAX_BATCHES_PER_RUN = 10
    }
}
