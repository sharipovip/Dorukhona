package com.darmon.app.data.repository

import androidx.room.withTransaction
import com.darmon.app.data.local.AppDatabase
import com.darmon.app.data.local.dao.StaffDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.entity.ShiftEntity
import com.darmon.app.data.local.entity.SyncQueueEntity
import com.darmon.app.data.local.entity.SyncStatus
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.sync.SyncScheduler
import com.darmon.app.data.sync.SyncSettings
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the local shift and its durable outbox record in one Room transaction.
 * A sale may reference shift_id, therefore the open operation is queued before
 * the sale and the server can satisfy the foreign key when the batch is retried.
 */
@Singleton
class ShiftSyncRepository @Inject constructor(
    private val database: AppDatabase,
    private val staffDao: StaffDao,
    private val syncQueueDao: SyncQueueDao,
    private val syncScheduler: SyncScheduler,
    private val syncSettings: SyncSettings,
) {
    suspend fun open(pharmacyId: String, cashierId: String, now: Long): ShiftEntity {
        val shift = ShiftEntity(
            id = UUID.randomUUID().toString(),
            clientUuid = UUID.randomUUID().toString(),
            pharmacyId = pharmacyId,
            cashierId = cashierId,
            openedAt = now,
            openingCashMinor = 0,
        )
        database.withTransaction {
            staffDao.upsertShift(shift)
            enqueueOpen(shift)
        }
        runCatching { syncScheduler.syncNow() }
            .onFailure { Timber.w(it, "Не удалось запланировать синхронизацию открытия смены") }
        return shift
    }

    suspend fun close(shift: ShiftEntity, closedAt: Long, actualCashMinor: Long): ShiftEntity {
        val closed = shift.copy(
            closedAt = closedAt,
            closingCashActualMinor = actualCashMinor,
        )
        database.withTransaction {
            staffDao.closeShift(shift.id, closedAt, actualCashMinor)
            syncQueueDao.enqueue(
                SyncQueueEntity(
                    clientUuid = UUID.randomUUID().toString(),
                    type = "shift_close",
                    payloadJson = buildJsonObject {
                        put("shift_id", shift.id)
                        put("pharmacy_id", shift.pharmacyId)
                        put("cashier_id", shift.cashierId)
                        put("closed_at", Instant.ofEpochMilli(closedAt).toString())
                        put("closing_cash_actual", Money.format(actualCashMinor))
                    }.toString(),
                    createdAt = closedAt,
                    occurredAt = closedAt,
                    status = SyncStatus.PENDING,
                    nextAttemptAt = 0,
                    ownerStaffId = syncSettings.staffIdValue(),
                ),
            )
        }
        runCatching { syncScheduler.syncNow() }
            .onFailure { Timber.w(it, "Не удалось запланировать синхронизацию закрытия смены") }
        return closed
    }

    /**
     * Compatibility repair for a shift opened by an older APK. It is called
     * inside the checkout transaction, so the repair and sale outbox are ordered
     * and no sale can be sent with a missing server shift.
     */
    suspend fun enqueueOpenIfMissing(shiftId: String) {
        val shift = staffDao.shiftById(shiftId) ?: return
        if (syncQueueDao.byClientUuid(shift.clientUuid) == null) enqueueOpen(shift)
    }

    private suspend fun enqueueOpen(shift: ShiftEntity) {
        if (syncQueueDao.byClientUuid(shift.clientUuid) != null) return
        syncQueueDao.enqueue(
            SyncQueueEntity(
                clientUuid = shift.clientUuid,
                type = "shift_open",
                payloadJson = buildJsonObject {
                    put("shift_id", shift.id)
                    put("pharmacy_id", shift.pharmacyId)
                    put("cashier_id", shift.cashierId)
                    put("opened_at", Instant.ofEpochMilli(shift.openedAt).toString())
                    put("opening_cash", Money.format(shift.openingCashMinor))
                }.toString(),
                createdAt = shift.openedAt,
                occurredAt = shift.openedAt,
                status = SyncStatus.PENDING,
                nextAttemptAt = 0,
                ownerStaffId = syncSettings.staffIdValue(),
            ),
        )
    }
}
