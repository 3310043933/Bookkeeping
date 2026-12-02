package com.example.foodledger.data

import java.util.Calendar
import java.util.TimeZone

data class WeeklyStatistic(
    val number: Int,
    val startMillis: Long,
    val endExclusive: Long,
    val entries: List<LedgerEntry>,
    val ownerYear: Int,
    val ownerMonth: Int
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
        val monday = (cursor.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -weekday) }
        cursor.add(Calendar.DAY_OF_MONTH, 7 - weekday)
        val end = minOf(cursor.timeInMillis, yearEnd)
        result += WeeklyStatistic(
            (monday.get(Calendar.DAY_OF_MONTH) - 1) / 7 + 1,
            start, end, entries.filter { it.deletedAt == 0L && it.transactionDate >= start && it.transactionDate < end },
            monday.get(Calendar.YEAR), monday.get(Calendar.MONTH) + 1
        )
    }
    return result
}

data class MonthlyWeeklyStatistic(val year: Int, val month: Int, val weeks: List<WeeklyStatistic>) {
    val income: Double get() = weeks.sumOf { it.income }
    val expense: Double get() = weeks.sumOf { it.expense }
    val entryCount: Int get() = weeks.sumOf { it.entries.size }
}

/** Each week belongs to its Monday's month. January's carry-in preserves calendar-year totals. */
fun monthlyWeeklyStatistics(entries: List<LedgerEntry>, year: Int, timeZone: TimeZone = TimeZone.getDefault()): List<MonthlyWeeklyStatistic> {
    val groups = weeklyStatistics(entries, year, timeZone).groupBy { it.ownerYear to it.ownerMonth }
    return buildList {
        groups[year - 1 to 12]?.let { add(MonthlyWeeklyStatistic(year - 1, 12, it)) }
        for (month in 1..12) add(MonthlyWeeklyStatistic(year, month, groups[year to month].orEmpty()))
    }
}
