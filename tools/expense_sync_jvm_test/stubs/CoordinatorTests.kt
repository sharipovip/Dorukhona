package checks
import com.darmon.app.data.sync.*
import com.darmon.app.data.local.dao.ExpenseDao
import com.darmon.app.data.local.entity.ExpenseEntity
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.repository.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
class CoordinatorTests {
 private fun row(id:String, branch:String="b", author:String="s") = ExpenseEntity(id,"o",branch,author,"Rent","",100,0,null,null)
 @Test fun onlySelectedBranchAndAuthorSent() = runBlocking {
  val auth=AuthRepository(MutableStateFlow(Session(Staff("s","o"),Pharmacy("b","o"))))
  val dao=ExpenseDao(mutableListOf(row("1"),row("2","b2"),row("3","b","other")))
  val cloud=SupabaseCloudApi(); val result=ExpenseSyncCoordinator(auth,SyncSettings("token","o"),dao,cloud).sendPending("s","b")
  assertEquals(1,result.sent);assertFalse(result.blocked);assertEquals(listOf("1"),cloud.sent.map {it.id});assertEquals("synced",dao.rows[0].syncStatus);assertEquals("pending",dao.rows[1].syncStatus)
 }
 @Test fun changedSessionAfterSendDoesNotMarkSynced() = runBlocking {
  val flow=MutableStateFlow(Session(Staff("s","o"),Pharmacy("b","o"))); val auth=AuthRepository(flow)
  val dao=ExpenseDao(mutableListOf(row("1"))); val cloud=SupabaseCloudApi()
  cloud.onSend={flow.value=Session(Staff("other","o"),Pharmacy("b","o"))}
  val result=ExpenseSyncCoordinator(auth,SyncSettings("token","o"),dao,cloud).sendPending("s","b")
  assertTrue(result.blocked);assertEquals("pending",dao.rows[0].syncStatus)
 }
 @Test fun failureLeavesQueueAndStops() = runBlocking {
  val auth=AuthRepository(MutableStateFlow(Session(Staff("s","o"),Pharmacy("b","o"))))
  val dao=ExpenseDao(mutableListOf(row("1"),row("2")));val cloud=SupabaseCloudApi();var calls=0
  cloud.onSend={calls++; throw IllegalStateException("offline")}
  val result=ExpenseSyncCoordinator(auth,SyncSettings("token","o"),dao,cloud).sendPending("s","b")
  assertEquals(1,calls);assertEquals(1,result.failed);assertTrue(dao.rows.all { it.syncStatus=="pending" })
 }
 @Test fun pullRejectsChangedStaffBeforeFetching() = runBlocking {
  val auth=AuthRepository(MutableStateFlow(Session(Staff("other","o"),Pharmacy("b","o"))))
  val cloud=SupabaseCloudApi();var calls=0;cloud.onPage={calls++}
  val result=ExpensePullCoordinator(auth,SyncSettings("token","o"),ExpenseDao(mutableListOf()),cloud).pullActivePharmacy("s","b")
  assertTrue(result.blocked);assertEquals(0,calls)
 }
}
