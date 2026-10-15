package com.example.foodledger.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class RecurringRuleRepository(context: Context) {
    private val prefs = context.getSharedPreferences("recurring_rules", Context.MODE_PRIVATE)

    fun load(): List<RecurringRule> = runCatching {
        val array = JSONArray(prefs.getString("rules", "[]"))
        List(array.length()) { index ->
            val item = array.getJSONObject(index)
            RecurringRule(
                id = item.getLong("id"), title = item.getString("title"), amount = item.getDouble("amount"),
                transactionType = item.optString("transactionType", "EXPENSE"),
                primaryCategory = item.getString("primaryCategory"), secondaryCategory = item.getString("secondaryCategory"),
                schedule = item.getString("schedule"), dayOfMonth = item.optInt("dayOfMonth", 1),
                enabled = item.optBoolean("enabled", true), lastProcessedDate = item.getString("lastProcessedDate")
            )
        }
    }.getOrDefault(emptyList())

    fun save(rules: List<RecurringRule>) {
        val array = JSONArray()
        rules.forEach { rule -> array.put(JSONObject().apply {
            put("id", rule.id); put("title", rule.title); put("amount", rule.amount); put("transactionType", rule.transactionType)
            put("primaryCategory", rule.primaryCategory); put("secondaryCategory", rule.secondaryCategory)
            put("schedule", rule.schedule); put("dayOfMonth", rule.dayOfMonth); put("enabled", rule.enabled); put("lastProcessedDate", rule.lastProcessedDate)
        }) }
        prefs.edit().putString("rules", array.toString()).apply()
    }
}
