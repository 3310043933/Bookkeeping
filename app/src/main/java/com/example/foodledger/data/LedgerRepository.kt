package com.example.foodledger.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class LedgerRepository(context: Context) {
    private val prefs = context.getSharedPreferences("food_ledger", Context.MODE_PRIVATE)

    fun load(): List<LedgerEntry> = runCatching {
        val array = JSONArray(prefs.getString("entries", "[]"))
        List(array.length()) { index ->
            val item = array.getJSONObject(index)
            val photos = item.optJSONArray("imageUris") ?: JSONArray()
            LedgerEntry(
                id = item.getLong("id"),
                createdAt = item.getLong("createdAt"),
                transactionDate = item.optLong("transactionDate", item.getLong("createdAt")),
                meal = item.getString("meal"),
                amount = item.getDouble("amount"),
                category = item.getString("category"),
                primaryCategory = item.optString("primaryCategory", item.getString("category")),
                secondaryCategory = item.optString("secondaryCategory", item.getString("category")),
                transactionType = item.optString("transactionType", "EXPENSE"),
                note = item.optString("note"),
                imageUris = List(photos.length()) { photos.getString(it) },
                deletedAt = item.optLong("deletedAt", 0L),
                sourceTaskId = item.optString("sourceTaskId")
            )
        }
    }.getOrDefault(emptyList())

    fun save(entries: List<LedgerEntry>, durable: Boolean = false) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(JSONObject().apply {
                put("id", entry.id)
                put("createdAt", entry.createdAt)
                put("transactionDate", entry.transactionDate)
                put("meal", entry.meal)
                put("amount", entry.amount)
                put("category", entry.category)
                put("primaryCategory", entry.primaryCategory)
                put("secondaryCategory", entry.secondaryCategory)
                put("transactionType", entry.transactionType)
                put("note", entry.note)
                put("imageUris", JSONArray(entry.imageUris))
                put("deletedAt", entry.deletedAt)
                put("sourceTaskId", entry.sourceTaskId)
            })
        }
        val editor = prefs.edit().putString("entries", array.toString())
        if (durable) check(editor.commit()) { "账目写入失败" } else editor.apply()
    }
}
