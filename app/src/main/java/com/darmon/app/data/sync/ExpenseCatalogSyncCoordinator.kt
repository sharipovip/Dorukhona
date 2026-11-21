package com.darmon.app.data.sync

import com.darmon.app.core.PermissionMatrix
import com.darmon.app.data.local.dao.ElectricitySettingsDao
import com.darmon.app.data.local.dao.ExpenseCategoryDao
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.repository.AuthRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Branch-specific catalog sync. Local edits are retained as pending until the
 * server acknowledges them; each authorized director sees only their active branch.
 */
@Singleton
class ExpenseCatalogSyncCoordinator @Inject constructor(
    private val auth: AuthRepository,
    private val settings: SyncSettings,
    private val categories: ExpenseCategoryDao,
    private val electricity: ElectricitySettingsDao,
    private val cloud: SupabaseCloudApi,
) {
    private val mutex = Mutex()

    suspend fun sync(expectedStaffId: String, expectedPharmacyId: String): ExpenseCatalogSyncResult = mutex.withLock {
        val start = auth.sessionFlow.first()
        val staff = start.staff
        val pharmacy = start.pharmacy
        val token = settings.accessTokenValue()
        if (!cloud.isConfigured || staff == null || !staff.isActive ||
            !PermissionMatrix.canViewDirectorDashboard(staff.role) || pharmacy == null ||
            staff.id != expectedStaffId || pharmacy.id != expectedPharmacyId || pharmacy.orgId != staff.orgId ||
            settings.orgIdValue() != staff.orgId || settings.staffIdValue() != staff.id || token.isNullOrBlank()) {
            return@withLock ExpenseCatalogSyncResult(0, 0, 0, 0, blocked = true)
        }

        suspend fun sessionMatches(): Boolean {
            val current = auth.sessionFlow.first()
            val currentStaff = current.staff
            return currentStaff != null && currentStaff.id == staff.id && currentStaff.orgId == staff.orgId &&
                currentStaff.isActive && PermissionMatrix.canViewDirectorDashboard(currentStaff.role) &&
                current.pharmacy?.id == pharmacy.id && current.pharmacy?.orgId == pharmacy.orgId &&
                settings.orgIdValue() == staff.orgId && settings.staffIdValue() == staff.id &&
                settings.accessTokenValue() == token
        }

        var categorySent = 0
        var settingsSent = 0
        var categoriesReceived = 0
        var settingsReceived = 0

        for (local in categories.pending(staff.orgId, pharmacy.id)) {
            if (!sessionMatches()) return@withLock ExpenseCatalogSyncResult(categorySent, settingsSent, categoriesReceived, settingsReceived, blocked = true)
            val remoteDto = cloud.upsertExpenseCategory(token, staff.id, pharmacy.id, local)
            if (!sessionMatches()) return@withLock ExpenseCatalogSyncResult(categorySent, settingsSent, categoriesReceived, settingsReceived, blocked = true)
            val remote = remoteDto.toEntity(staff.orgId, pharmacy.id)
            val marked = categories.markSynced(local.id, staff.orgId, pharmacy.id, local.updatedAt)
            if (marked == 1) {
                categories.upsertRemote(remote)
                categorySent++
            }
        }

        val localSettings = electricity.pending(staff.orgId, pharmacy.id)
        if (localSettings != null) {
            if (!sessionMatches()) return@withLock ExpenseCatalogSyncResult(categorySent, settingsSent, categoriesReceived, settingsReceived, blocked = true)
            val remoteDto = cloud.upsertElectricitySettings(
                token, staff.id, staff.orgId, pharmacy.id, localSettings.tariffText,
            )
            if (!sessionMatches()) return@withLock ExpenseCatalogSyncResult(categorySent, settingsSent, categoriesReceived, settingsReceived, blocked = true)
            val remote = remoteDto.toEntity(staff.orgId, pharmacy.id)
            if (electricity.markSynced(staff.orgId, pharmacy.id, localSettings.updatedAt) == 1) {
                electricity.upsertRemote(remote)
                settingsSent++
            }
        }

        if (!sessionMatches()) return@withLock ExpenseCatalogSyncResult(categorySent, settingsSent, categoriesReceived, settingsReceived, blocked = true)
        cloud.fetchExpenseCategories(token, staff.id, pharmacy.id).forEach { row ->
            if (!sessionMatches()) return@withLock ExpenseCatalogSyncResult(categorySent, settingsSent, categoriesReceived, settingsReceived, blocked = true)
            val remote = row.toEntity(staff.orgId, pharmacy.id)
            val inserted = categories.insertPulledIfMissing(remote)
            if (inserted != -1L) categoriesReceived++
            else categoriesReceived += categories.updatePulledIfAlreadySynced(
                remote.id, remote.orgId, remote.pharmacyId, remote.name, remote.normalizedName,
                remote.isActive, remote.createdBy, remote.createdAt, remote.updatedAt,
            )
        }

        if (!sessionMatches()) return@withLock ExpenseCatalogSyncResult(categorySent, settingsSent, categoriesReceived, settingsReceived, blocked = true)
        cloud.fetchElectricitySettings(token, staff.id, pharmacy.id).forEach { row ->
            if (!sessionMatches()) return@withLock ExpenseCatalogSyncResult(categorySent, settingsSent, categoriesReceived, settingsReceived, blocked = true)
            val remote = row.toEntity(staff.orgId, pharmacy.id)
            if (electricity.insertPulledIfMissing(remote) != -1L) settingsReceived++
            else settingsReceived += electricity.updatePulledIfAlreadySynced(
                remote.orgId, remote.pharmacyId, remote.tariffText, remote.updatedBy, remote.updatedAt,
            )
        }

        ExpenseCatalogSyncResult(categorySent, settingsSent, categoriesReceived, settingsReceived, blocked = false)
    }
}

data class ExpenseCatalogSyncResult(
    val categoriesSent: Int,
    val settingsSent: Int,
    val categoriesPulled: Int,
    val settingsPulled: Int,
    val blocked: Boolean,
)
