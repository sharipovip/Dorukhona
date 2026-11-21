package com.darmon.app.data.remote
import com.darmon.app.data.local.entity.ExpenseEntity
import com.darmon.app.data.remote.dto.ExpenseRowDto
class SupabaseCloudApi(val isConfigured:Boolean=true) {
 var sent = mutableListOf<ExpenseEntity>()
 var onSend: suspend ()->Unit = {}
 var onPage: suspend ()->Unit = {}
 var page:List<ExpenseRowDto> = emptyList()
 suspend fun createExpense(token:String,row:ExpenseEntity):String { onSend(); sent.add(row); return "created" }
 suspend fun fetchExpensePage(token:String,orgId:String,pharmacyId:String,staffId:String,afterId:String?,limit:Int):List<ExpenseRowDto> { onPage(); return page }
}
