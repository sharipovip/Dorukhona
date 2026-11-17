package com.darmon.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Medicine(
    val id: String,
    val name: String,
    val category: String,
    val price: Long,
    val stock: Int,
)

data class SaleReceipt(
    val id: String,
    val itemSummary: String,
    val quantities: Map<String, Int>,
    val total: Long,
    val paymentMethod: String,
    val createdAt: Long,
    val refunded: Boolean = false,
)

data class OfflinePharmacyData(
    val medicines: List<Medicine>,
    val receipts: List<SaleReceipt>,
)

fun cartTotal(cart: Map<String, Int>, medicines: List<Medicine>): Long =
    medicines.sumOf { medicine ->
        medicine.price * (cart[medicine.id] ?: 0)
    }

class OfflinePharmacyStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "dorukhona_offline",
        Context.MODE_PRIVATE,
    )

    fun load(): OfflinePharmacyData {
        val medicines = preferences.getString(KEY_MEDICINES, null)
            ?.let(::decodeMedicines)
            ?: demoMedicines
        val receipts = preferences.getString(KEY_RECEIPTS, null)
            ?.let(::decodeReceipts)
            ?: emptyList()

        if (!preferences.contains(KEY_MEDICINES)) saveMedicines(medicines)
        if (!preferences.contains(KEY_RECEIPTS)) saveReceipts(receipts)
        return OfflinePharmacyData(medicines, receipts)
    }

    fun saveMedicines(medicines: List<Medicine>) {
        val json = JSONArray()
        medicines.forEach { medicine ->
            json.put(
                JSONObject()
                    .put("id", medicine.id)
                    .put("name", medicine.name)
                    .put("category", medicine.category)
                    .put("price", medicine.price)
                    .put("stock", medicine.stock),
            )
        }
        preferences.edit().putString(KEY_MEDICINES, json.toString()).apply()
    }

    fun saveReceipts(receipts: List<SaleReceipt>) {
        val json = JSONArray()
        receipts.forEach { receipt ->
            json.put(
                JSONObject()
                    .put("id", receipt.id)
                    .put("items", receipt.itemSummary)
                    .put("quantities", JSONObject(receipt.quantities))
                    .put("total", receipt.total)
                    .put("payment", receipt.paymentMethod)
                    .put("createdAt", receipt.createdAt)
                    .put("refunded", receipt.refunded),
            )
        }
        preferences.edit().putString(KEY_RECEIPTS, json.toString()).apply()
    }

    fun reset(): Boolean = preferences.edit().clear().commit()

    private fun decodeMedicines(raw: String): List<Medicine> {
        val json = JSONArray(raw)
        return List(json.length()) { index ->
            val item = json.getJSONObject(index)
            Medicine(
                id = item.getString("id"),
                name = item.getString("name"),
                category = item.getString("category"),
                price = item.getLong("price").also { require(it >= 0) },
                stock = item.getInt("stock").also { require(it >= 0) },
            )
        }
    }

    private fun decodeReceipts(raw: String): List<SaleReceipt> {
        val json = JSONArray(raw)
        return List(json.length()) { index ->
            val item = json.getJSONObject(index)
            SaleReceipt(
                id = item.getString("id"),
                itemSummary = item.getString("items"),
                quantities = item.getJSONObject("quantities").let { quantities ->
                    val keys = quantities.keys()
                    buildMap {
                        while (keys.hasNext()) {
                            val key = keys.next()
                            put(key, quantities.getInt(key).also { require(it > 0) })
                        }
                    }
                },
                total = item.getLong("total").also { require(it >= 0) },
                paymentMethod = item.getString("payment"),
                createdAt = item.getLong("createdAt"),
                refunded = item.getBoolean("refunded"),
            )
        }
    }

    companion object {
        private const val KEY_MEDICINES = "medicines"
        private const val KEY_RECEIPTS = "receipts"

        val demoMedicines = listOf(
            Medicine("m1", "Парацетамол 500 мг", "Обезболивающее", 8, 42),
            Medicine("m2", "Ибупрофен 200 мг", "Обезболивающее", 12, 28),
            Medicine("m3", "Аспирин", "Обезболивающее", 7, 19),
            Medicine("m4", "Витамин C", "Витамины", 15, 8),
            Medicine("m5", "Пластырь набор", "Первая помощь", 10, 31),
            Medicine("m6", "Термометр", "Медтехника", 65, 5),
            Medicine("m7", "Спрей для горла", "Простуда", 32, 12),
            Medicine("m8", "Маска медицинская", "Защита", 2, 0),
        )
    }
}
