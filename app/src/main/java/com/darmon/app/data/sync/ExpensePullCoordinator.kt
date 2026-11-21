package com.darmon.app.data.sync

import com.darmon.app.core.PermissionMatrix
import com.darmon.app.data.local.dao.ExpenseDao
import com.darmon.app.data.local.entity.ExpenseEntity
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.repository.AuthRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Экспериментальная ручная загрузка, не запускается автоматически. */
@Singleton
class ExpensePullCoordinator @Inject constructor(
    private val auth: AuthRepository,
    private val settings: SyncSettings,
    private val dao: ExpenseDao,
    private val cloud: SupabaseCloudApi,
) {
    private val mutex = Mutex()

    /**
     * Сканирует UUID-страницами выбранный филиал. На каждом новом запуске
     * начинает с начала: новые записи с меньшим UUID будут найдены в следующий раз.
     * Ошибки соединения пробрасываются; загруженные строки остаются на устройстве.
     */
    suspend fun pullActivePharmacy(expectedStaffId: String, expectedPharmacyId: String): ExpensePullResult = mutex.withLock {
        val session = auth.sessionFlow.first()
        val staff = session.staff
        val pharmacy = session.pharmacy
        val token = settings.accessTokenValue()
        if (!cloud.isConfigured || staff == null || !staff.isActive || pharmacy == null ||
            !PermissionMatrix.canViewDirectorDashboard(staff.role) ||
            staff.id != expectedStaffId || pharmacy.id != expectedPharmacyId || staff.orgId != pharmacy.orgId || settings.orgIdValue() != staff.orgId || token.isNullOrBlank()) {
            return@withLock ExpensePullResult(added = 0, same = 0, conflicts = 0, completed = false, blocked = true)
        }
        var cursor: String? = null
        var added = 0
        var same = 0
        var conflicts = 0
        suspend fun sessionMatches(): Boolean {
            val current = auth.sessionFlow.first()
            val currentStaff = current.staff
            return currentStaff != null && currentStaff.id == staff.id && currentStaff.orgId == staff.orgId && currentStaff.isActive &&
                PermissionMatrix.canViewDirectorDashboard(currentStaff.role) && current.pharmacy?.id == pharmacy.id &&
                current.pharmacy?.orgId == pharmacy.orgId && settings.orgIdValue() == staff.orgId &&
                settings.accessTokenValue() == token
        }
        repeat(MAX_PAGES) {
            if (!sessionMatches()) return@withLock ExpensePullResult(added, same, conflicts, completed = false, blocked = true)
            val page = cloud.fetchExpensePage(token, staff.orgId, pharmacy.id, staff.id, cursor, PAGE_SIZE)
            if (page.isEmpty()) return@withLock ExpensePullResult(added, same, conflicts, completed = true, blocked = false)
            var last = cursor
            for (row in page) {
                if (!sessionMatches()) return@withLock ExpensePullResult(added, same, conflicts, completed = false, blocked = true)
                val entity = row.toEntity(staff.orgId, pharmacy.id)
                // Canonical UUID lexical order matches PostgreSQL uuid byte ordering.
                last?.let { previous -> require(entity.id > previous) { "Unordered expense page" } }
                val inserted = dao.insertRemote(entity)
                if (inserted != -1L) {
                    added++
                } else {
                    val existing = dao.byId(entity.id)
                    if (existing != null && sameContent(existing, entity)) same++ else conflicts++
                }
                last = entity.id
            }
            cursor = last
            if (page.size < PAGE_SIZE) return@withLock ExpensePullResult(added, same, conflicts, completed = true, blocked = false)
        }
        ExpensePullResult(added, same, conflicts, completed = false, blocked = false)
    }

    private fun sameContent(a: ExpenseEntity, b: ExpenseEntity): Boolean =
        a.id == b.id && a.orgId == b.orgId && a.pharmacyId == b.pharmacyId && a.createdBy == b.createdBy &&
            a.category == b.category && a.note == b.note && a.amountMinor == b.amountMinor &&
            a.occurredAt == b.occurredAt && a.kwhText == b.kwhText && a.tariffText == b.tariffText &&
            a.cashFlowKind == b.cashFlowKind && a.periodMonth == b.periodMonth

    companion object {
        private const val PAGE_SIZE = 200
        private const val MAX_PAGES = 1000
    }
}

data class ExpensePullResult(val added: Int, val same: Int, val conflicts: Int, val completed: Boolean, val blocked: Boolean)
