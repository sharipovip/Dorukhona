package checks

import com.darmon.app.data.local.dao.ElectricitySettingsDao
import com.darmon.app.data.local.dao.ExpenseCategoryDao
import com.darmon.app.data.local.entity.ElectricitySettingsEntity
import com.darmon.app.data.local.entity.ExpenseCategoryEntity
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.remote.dto.ExpenseCategoryRowDto
import com.darmon.app.data.repository.AuthRepository
import com.darmon.app.data.repository.Pharmacy
import com.darmon.app.data.repository.Session
import com.darmon.app.data.repository.Staff
import com.darmon.app.data.sync.ExpenseCatalogSyncCoordinator
import com.darmon.app.data.sync.SyncSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class CatalogSyncTests {
    private val org = "00000000-0000-0000-0000-0000000000a1"
    private val pharmacy = "00000000-0000-0000-0000-0000000000b1"
    private val staff = "00000000-0000-0000-0000-0000000000d1"
    private fun category(id: String = "00000000-0000-0000-0000-000000001211", name: String = "Delivery") =
        ExpenseCategoryEntity(id, org, pharmacy, name, name.lowercase(), staff, 1000, true, 1100, "pending")
    private fun sync(auth: AuthRepository, c: ExpenseCategoryDao, e: ElectricitySettingsDao, cloud: SupabaseCloudApi) =
        ExpenseCatalogSyncCoordinator(auth, SyncSettings("token", org, staff), c, e, cloud)
    private fun auth() = AuthRepository(MutableStateFlow(Session(Staff(staff, org), Pharmacy(pharmacy, org))))

    @Test fun pendingRowsUploadAndBecomeServerCanonical() = runBlocking {
        val c = ExpenseCategoryDao(listOf(category()))
        val e = ElectricitySettingsDao(listOf(ElectricitySettingsEntity(org, pharmacy, "0.169", staff, 1200)))
        val cloud = SupabaseCloudApi()
        val result = sync(auth(), c, e, cloud).sync(staff, pharmacy)
        assertFalse(result.blocked)
        assertEquals(1, result.categoriesSent)
        assertEquals(1, result.settingsSent)
        assertEquals("synced", c.rows.single().syncStatus)
        assertEquals("synced", e.rows.single().syncStatus)
        assertEquals("0.169", e.rows.single().tariffText)
    }

    @Test fun sameLabelFromAnotherOfflineDeviceAdoptsCanonicalId() = runBlocking {
        val canonicalId = "00000000-0000-0000-0000-000000001222"
        val local = category(name = "delivery")
        val c = ExpenseCategoryDao(listOf(local))
        val e = ElectricitySettingsDao()
        val cloud = SupabaseCloudApi()
        cloud.categories += ExpenseCategoryRowDto(canonicalId, org, pharmacy, "Delivery", "delivery", true,
            staff, staff, Instant.ofEpochMilli(900).toString(), Instant.ofEpochMilli(1000).toString())
        sync(auth(), c, e, cloud).sync(staff, pharmacy)
        assertEquals(1, c.rows.size)
        assertEquals(canonicalId, c.rows.single().id)
        assertEquals("synced", c.rows.single().syncStatus)
    }

    @Test fun offlineFailureKeepsLocalQueuePending() = runBlocking {
        val c = ExpenseCategoryDao(listOf(category()))
        val e = ElectricitySettingsDao()
        val cloud = SupabaseCloudApi().apply { fail = true }
        try {
            sync(auth(), c, e, cloud).sync(staff, pharmacy)
            fail("expected offline error")
        } catch (_: IllegalStateException) { }
        assertEquals("pending", c.rows.single().syncStatus)
    }

    @Test fun wrongSessionIsBlockedBeforeCloudCall() = runBlocking {
        val c = ExpenseCategoryDao(listOf(category()))
        val cloud = SupabaseCloudApi()
        val badAuth = AuthRepository(MutableStateFlow(Session(Staff("other", org), Pharmacy(pharmacy, org))))
        val result = sync(badAuth, c, ElectricitySettingsDao(), cloud).sync(staff, pharmacy)
        assertTrue(result.blocked)
        assertEquals(0, cloud.calls)
        assertEquals("pending", c.rows.single().syncStatus)
    }

    @Test fun accountSwitchDuringRpcDoesNotMarkLocalChangeSynced() = runBlocking {
        val c = ExpenseCategoryDao(listOf(category()))
        val flow = MutableStateFlow(Session(Staff(staff, org), Pharmacy(pharmacy, org)))
        val auth = AuthRepository(flow)
        val cloud = SupabaseCloudApi().apply {
            afterCategoryWrite = { flow.value = Session(Staff("other", org), Pharmacy(pharmacy, org)) }
        }
        val result = sync(auth, c, ElectricitySettingsDao(), cloud).sync(staff, pharmacy)
        assertTrue(result.blocked)
        assertEquals("pending", c.rows.single().syncStatus)
    }
}
