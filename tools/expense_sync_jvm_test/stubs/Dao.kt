package com.darmon.app.data.local.dao
import com.darmon.app.data.local.entity.ExpenseEntity
class ExpenseDao(val rows:MutableList<ExpenseEntity>) {
 suspend fun pending(orgId:String,pharmacyId:String,staffId:String,limit:Int)=rows.filter { it.orgId==orgId && it.pharmacyId==pharmacyId && it.createdBy==staffId && it.syncStatus=="pending" }.take(limit)
 suspend fun markSynced(id:String,orgId:String,staffId:String):Int { val i=rows.indexOfFirst { it.id==id && it.orgId==orgId && it.createdBy==staffId && it.syncStatus=="pending" }; if(i<0)return 0; rows[i]=rows[i].copy(syncStatus="synced");return 1 }
 suspend fun insertRemote(item:ExpenseEntity):Long { if(rows.any {it.id==item.id})return -1; rows.add(item);return 1 }
 suspend fun byId(id:String)=rows.find {it.id==id}
}
