package com.example.foodledger.data

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class RecurringRuleEngine(private val context: Context) {
    private val rules = RecurringRuleRepository(context)
    private val ledger = LedgerRepository(context)
    private val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).apply { isLenient = false }

    fun applyDueRules(): Int = synchronized(BackupManager.dataLock) {
        BackupManager(context).recoverInterruptedRestore()
        val currentRules = rules.load()
        if (currentRules.isEmpty()) return@synchronized 0
        val today = dayStart(Calendar.getInstance())
        val todayText = formatter.format(today.time)
        val entries = ledger.load().toMutableList()
        var created = 0
        val updatedRules = currentRules.map { rule ->
            val cursor = runCatching { Calendar.getInstance().apply { time = formatter.parse(rule.lastProcessedDate)!! } }.getOrElse { (today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -1) } }
            cursor.add(Calendar.DAY_OF_MONTH, 1)
            while (!cursor.after(today)) {
                if (rule.enabled && matches(rule, cursor)) {
                    val time = cursor.timeInMillis
                    entries.add(0, LedgerEntry(
                        id = System.currentTimeMillis() + created, createdAt = System.currentTimeMillis() + created,
                        transactionDate = time, meal = rule.title, amount = rule.amount,
                        category = rule.secondaryCategory, primaryCategory = rule.primaryCategory,
                        secondaryCategory = rule.secondaryCategory, transactionType = rule.transactionType,
                        note = "自动记账", imageUris = emptyList()
                    ))
                    created++
                }
                cursor.add(Calendar.DAY_OF_MONTH, 1)
            }
            rule.copy(lastProcessedDate = todayText)
        }
        if (created > 0) ledger.save(entries)
        rules.save(updatedRules)
        created
    }

    private fun matches(rule: RecurringRule, day: Calendar): Boolean = when (rule.schedule) {
        "DAILY" -> true
        "WEEKDAYS" -> day.get(Calendar.DAY_OF_WEEK) !in setOf(Calendar.SATURDAY, Calendar.SUNDAY)
        else -> day.get(Calendar.DAY_OF_MONTH) == rule.dayOfMonth.coerceAtMost(day.getActualMaximum(Calendar.DAY_OF_MONTH))
    }

    private fun dayStart(value: Calendar) = value.apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
}
