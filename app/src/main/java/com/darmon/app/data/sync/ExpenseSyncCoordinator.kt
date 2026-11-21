package com.darmon.app.data.sync

import com.darmon.app.core.PermissionMatrix
import com.darmon.app.data.local.dao.ExpenseDao
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.repository.AuthRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Экспериментальная ручная отправка через прямой Supabase RPC. Не подключена к worker.
 * Доступна в debug до интеграционных тестов и проверки развёрнутого сервера.
 * Повтор после потери сети безопасен благодаря UUID и проверке данных на сервере.
 */
@Singleton
class ExpenseSyncCoordinator @Inject constructor(
    private val auth: AuthRepository,
    private val settings: SyncSettings,
    private val dao: ExpenseDao,
    private val cloud: SupabaseCloudApi,
) {
    private val mutex = Mutex()

    suspend fun sendPending(expectedStaffId: String, expectedPharmacyId: String): ExpenseSyncResult = mutex.withLock {
        val session = auth.sessionFlow.first()
        val staff = session.staff
        val pharmacy = session.pharmacy
        val token = settings.accessTokenValue()
        val currentOrg = settings.orgIdValue()
        if (!cloud.isConfigured || staff == null || !staff.isActive ||
            !PermissionMatrix.canViewDirectorDashboard(staff.role) ||
            pharmacy == null || staff.id != expectedStaffId || pharmacy.id != expectedPharmacyId ||
            pharmacy.orgId != staff.orgId || token.isNullOrBlank() || currentOrg != staff.orgId) {
            return@withLock ExpenseSyncResult(sent = 0, failed = 0, blocked = true)
        }
        val rows = dao.pending(staff.orgId, pharmacy.id, staff.id, 100)
        var sent = 0
        var failed = 0
        for (row in rows) {
            // Прекратить отправку при смене/отзыве сессии, не подставлять нового автора.
            val currentSession = auth.sessionFlow.first()
            val currentStaff = currentSession.staff
            if (currentStaff == null || currentStaff.id != staff.id || currentStaff.orgId != staff.orgId ||
                !currentStaff.isActive || !PermissionMatrix.canViewDirectorDashboard(currentStaff.role) ||
                currentSession.pharmacy?.id != pharmacy.id || settings.orgIdValue() != currentOrg || settings.accessTokenValue() != token) {
                return@withLock ExpenseSyncResult(sent, failed, blocked = true)
            }
            try {
                // Только авторизованный ответ RPC позволяет отметить запись отправленной.
                cloud.createExpense(token, row)
                val afterSession = auth.sessionFlow.first()
                val after = afterSession.staff
                if (after == null || after.id != staff.id || after.orgId != staff.orgId || !after.isActive ||
                    !PermissionMatrix.canViewDirectorDashboard(after.role) ||
                    afterSession.pharmacy?.id != pharmacy.id || settings.orgIdValue() != currentOrg || settings.accessTokenValue() != token) {
                    // Сохраняем pending: повтор после возврата прежнего пользователя идемпотентен.
                    return@withLock ExpenseSyncResult(sent, failed, blocked = true)
                }
                if (dao.markSynced(row.id, staff.orgId, staff.id) == 1) sent++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Ошибка не превращает запись в успех; её можно повторить позже.
                failed++
                break // не тратить таймаут на всю очередь при отсутствии сети
            }
        }
        ExpenseSyncResult(sent = sent, failed = failed, blocked = false)
    }
}

data class ExpenseSyncResult(val sent: Int, val failed: Int, val blocked: Boolean)
