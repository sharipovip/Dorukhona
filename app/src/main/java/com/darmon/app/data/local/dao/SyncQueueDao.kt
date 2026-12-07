package com.darmon.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.darmon.app.data.local.entity.SyncQueueEntity
import kotlinx.coroutines.flow.Flow

/**
 * Очередь исходящих операций (outbox). Пока операция здесь — она не потеряна,
 * даже если приложение убили или телефон разрядился.
 *
 * Статусы в SQL написаны строками ('pending' и т.д.) намеренно: Room не умеет
 * подставлять Kotlin-константы в @Query, а значения совпадают с SyncStatus
 * и с ENUM на сервере.
 */
@Dao
interface SyncQueueDao {

    @Insert
    suspend fun enqueue(item: SyncQueueEntity): Long

    /** Взять пачку на отправку: сначала самые старые, только созревшие по времени. */
    @Query(
        """
        SELECT * FROM sync_queue
        WHERE status IN ('pending', 'error')
          AND next_attempt_at <= :now
          -- Rows written by a newer APK cannot be sent under another account.
          -- NULL keeps pre-v15 rows recoverable for backward compatibility.
          AND (owner_staff_id IS NULL OR owner_staff_id = :ownerStaffId)
        ORDER BY created_at ASC, local_id ASC
        LIMIT :limit
        """
    )
    suspend fun takeBatch(now: Long, limit: Int, ownerStaffId: String): List<SyncQueueEntity>

    @Query("UPDATE sync_queue SET status = 'in_flight', attempts = attempts + 1 WHERE local_id IN (:ids)")
    suspend fun markInFlight(ids: List<Long>)

    @Query("UPDATE sync_queue SET status = 'synced', last_error = NULL WHERE local_id IN (:ids)")
    suspend fun markDone(ids: List<Long>)

    /** Временная ошибка (сеть, 5xx): повторим позже, с растущей задержкой. */
    @Query("UPDATE sync_queue SET status = 'error', last_error = :error, next_attempt_at = :nextAttemptAt WHERE local_id = :id")
    suspend fun markError(id: Long, error: String, nextAttemptAt: Long)

    /** Сервер отказал по существу: повторять бессмысленно, нужен разбор человеком. */
    @Query("UPDATE sync_queue SET status = 'conflict', last_error = :error, next_attempt_at = :neverAt WHERE local_id = :id")
    suspend fun markConflict(id: Long, error: String, neverAt: Long)

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status IN ('pending', 'in_flight', 'error') AND (owner_staff_id IS NULL OR owner_staff_id = :ownerStaffId)")
    suspend fun countUnsent(ownerStaffId: String): Int

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status IN ('pending', 'in_flight', 'error')")
    fun observeUnsentCount(): Flow<Int>

    /** Permanent server rejections are not retried, but must remain visible for review. */
    @Query("SELECT COUNT(*) FROM sync_queue WHERE status = 'conflict'")
    fun observeConflictCount(): Flow<Int>

    /** Список «застрявших» операций — что именно сервер не принял и почему. */
    @Query("SELECT * FROM sync_queue WHERE status = 'conflict' ORDER BY created_at DESC LIMIT 50")
    fun observeConflicts(): Flow<List<SyncQueueEntity>>

    /**
     * Повторить отклонённые операции: возвращаем их в очередь.
     * Нужно после того, как причина устранена (например, подняли RLS на сервере).
     */
    @Query(
        "UPDATE sync_queue SET status = 'pending', attempts = 0, last_error = NULL, " +
            "next_attempt_at = 0 WHERE status = 'conflict'"
    )
    suspend fun retryConflicts(): Int

    /** Удалить операцию из очереди окончательно (данные при этом не трогаются). */
    @Query("DELETE FROM sync_queue WHERE local_id = :localId AND status = 'conflict'")
    suspend fun dropConflict(localId: Long): Int

    @Query("SELECT * FROM sync_queue WHERE client_uuid = :clientUuid LIMIT 1")
    suspend fun byClientUuid(clientUuid: String): SyncQueueEntity?

    /** Pending stock rows used to backfill the medicine operation on old APKs. */
    @Query(
        """
        SELECT * FROM sync_queue
        WHERE type IN ('stock_receipt', 'write_off', 'stocktake')
          AND status IN ('pending', 'error', 'in_flight', 'conflict')
          AND (owner_staff_id IS NULL OR owner_staff_id = :ownerStaffId)
        ORDER BY created_at ASC, local_id ASC
        """
    )
    suspend fun unsentStockOperations(ownerStaffId: String): List<SyncQueueEntity>

    /** Existing medicine operations prevent duplicate backfill entries. */
    @Query("SELECT payload_json FROM sync_queue WHERE type = 'medicine_upsert'")
    suspend fun allMedicineUpsertPayloads(): List<String>

    /** Сброс «зависших» IN_FLIGHT (например, процесс убили во время отправки). */
    @Query("UPDATE sync_queue SET status = 'pending', next_attempt_at = 0 WHERE status = 'in_flight'")
    suspend fun resetStuck()
}
