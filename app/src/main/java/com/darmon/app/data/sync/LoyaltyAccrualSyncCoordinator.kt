package com.darmon.app.data.sync

import com.darmon.app.data.local.dao.LoyaltyAccrualDao
import com.darmon.app.data.remote.SupabaseCloudApi
import timber.log.Timber
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

data class LoyaltyAccrualSyncResult(val sent: Int, val pending: Int)

@Singleton
class LoyaltyAccrualSyncCoordinator @Inject constructor(
    private val dao: LoyaltyAccrualDao,
    private val settings: SyncSettings,
    private val api: SupabaseCloudApi,
) {
    private val mutex = Mutex()

    suspend fun sync(pharmacyId: String): LoyaltyAccrualSyncResult = mutex.withLock {
        syncLocked(pharmacyId)
    }

    private suspend fun syncLocked(pharmacyId: String): LoyaltyAccrualSyncResult {
        if (!api.isConfigured) return LoyaltyAccrualSyncResult(0, dao.pendingCount(pharmacyId))
        val staffId = settings.staffIdValue()?.takeIf { it.isNotBlank() }
            ?: return LoyaltyAccrualSyncResult(0, dao.pendingCount(pharmacyId))
        val token = settings.accessTokenValue()?.takeIf { it.isNotBlank() }
            ?: return LoyaltyAccrualSyncResult(0, dao.pendingCount(pharmacyId))
        dao.resetInFlight()
        var sent = 0
        repeat(4) {
            val batch = dao.pending(pharmacyId, System.currentTimeMillis(), 25)
            if (batch.isEmpty()) return LoyaltyAccrualSyncResult(sent, dao.pendingCount(pharmacyId))
            for (row in batch) {
                dao.markInFlight(row.operationId)
                runCatching {
                    api.recordLoyaltyMonthlyAccrual(
                        accessToken = token,
                        staffId = staffId,
                        pharmacyId = row.pharmacyId,
                        operationId = row.operationId,
                        customerId = row.customerId,
                        occurredAt = java.time.Instant.ofEpochMilli(row.occurredAt).toString(),
                        amountMinor = row.amountMinor,
                    )
                }.onSuccess {
                    dao.markSynced(row.operationId)
                    sent++
                }.onFailure { error ->
                    dao.markError(row.operationId, error.message.orEmpty().take(200), System.currentTimeMillis() + 60_000L)
                    Timber.w(error, "Loyalty monthly aggregate deferred")
                }
            }
        }
        return LoyaltyAccrualSyncResult(sent, dao.pendingCount(pharmacyId))
    }
}
