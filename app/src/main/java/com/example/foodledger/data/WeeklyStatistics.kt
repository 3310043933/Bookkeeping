package com.example.foodledger.data

import java.util.Calendar
import java.util.TimeZone

data class WeeklyStatistic(
    val number: Int,
    val startMillis: Long,
    val endExclusive: Long,
    val entries: List<LedgerEntry>
) {
    val income: Double get() = entries.filter { it.transactionType == "INCOME" }.sumOf { it.amount }
    val expense: Double get() = entries.filter { it.transactionType == "EXPENSE" }.sumOf { it.amount }
}

/** Monday-Sunday calendar weeks clipped to the selected year, with no gaps or overlap. */
fun weeklyStatistics(entries: List<LedgerEntry>, year: Int, timeZone: TimeZone = TimeZone.getDefault()): List<WeeklyStatistic> {
    val cursor = Calendar.getInstance(timeZone).apply { clear(); set(year, Calendar.JANUARY, 1) }
    val yearEnd = (cursor.clone() as Calendar).apply { add(Calendar.YEAR, 1) }.timeInMillis
    val result = mutableListOf<WeeklyStatistic>()
    while (cursor.timeInMillis < yearEnd) {
        val start = cursor.timeInMillis
        val weekday = (cursor.get(Calendar.DAY_OF_WEEK) + 5) % 7
        cursor.add(Calendar.DAY_OF_MONTH, 7 - weekday)
        val end = minOf(cursor.timeInMillis, yearEnd)
        result += WeeklyStatistic(result.size + 1, start, end, entries.filter { it.deletedAt == 0L && it.transactionDate >= start && it.transactionDate < end })
    }
    return result
}
