package com.example.foodledger.data

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class WeeklyStatisticsTest {
    private val zone = TimeZone.getTimeZone("Asia/Shanghai")
    private fun date(year: Int, month: Int, day: Int, tz: TimeZone = zone): Long = Calendar.getInstance(tz).apply { clear(); set(year, month - 1, day) }.timeInMillis
    private fun entry(timestamp: Long, amount: Double = 5.0, type: String = "EXPENSE", deletedAt: Long = 0L) = LedgerEntry(id = timestamp, transactionDate = timestamp, meal = "记录", amount = amount, category = "其他", note = "", transactionType = type, deletedAt = deletedAt)

    @Test fun weeksCoverEntireYearWithoutGapsIncludingLeapYears() {
        listOf(2012, 2024, 2025, 2026, 2027).forEach { year ->
            val weeks = weeklyStatistics(emptyList(), year, zone)
            assertEquals(date(year, 1, 1), weeks.first().startMillis)
            assertEquals(date(year + 1, 1, 1), weeks.last().endExclusive)
            weeks.zipWithNext().forEach { (a, b) -> assertEquals(a.endExclusive, b.startMillis) }
            weeks.drop(1).forEach { week -> assertEquals(Calendar.MONDAY, Calendar.getInstance(zone).apply { timeInMillis = week.startMillis }.get(Calendar.DAY_OF_WEEK)) }
            val cursor = Calendar.getInstance(zone).apply { timeInMillis = date(year, 1, 1) }
            while (cursor.timeInMillis < date(year + 1, 1, 1)) {
                assertEquals(1, weeks.count { cursor.timeInMillis >= it.startMillis && cursor.timeInMillis < it.endExclusive })
                cursor.add(Calendar.DAY_OF_MONTH, 1)
            }
        }
    }

    @Test fun crossYearRecordsAreExcludedAndMondayStartsNewWeek() {
        val records = listOf(entry(date(2025, 12, 31)), entry(date(2026, 1, 1)), entry(date(2026, 1, 4)), entry(date(2026, 1, 5)), entry(date(2026, 12, 31)), entry(date(2027, 1, 1)))
        val weeks = weeklyStatistics(records, 2026, zone)
        assertEquals(2, weeks.first().entries.size)
        assertEquals(date(2026, 1, 5), weeks[1].startMillis)
        assertEquals(1, weeks[1].entries.size)
        assertEquals(1, weeks.last().entries.size)
        assertEquals(4, weeks.sumOf { it.entries.size })
        assertEquals(20.0, weeks.sumOf { it.expense }, .001)
    }

    @Test fun respectsSelectedIncomeExpenseInputAndIgnoresRecycleBin() {
        val records = listOf(entry(date(2026, 2, 1), 10.0), entry(date(2026, 2, 2), 20.0, "INCOME"), entry(date(2026, 2, 3), 99.0, deletedAt = 1))
        val all = weeklyStatistics(records, 2026, zone)
        assertEquals(10.0, all.sumOf { it.expense }, .001)
        assertEquals(20.0, all.sumOf { it.income }, .001)
        val incomeOnly = weeklyStatistics(records.filter { it.transactionType == "INCOME" }, 2026, zone)
        assertEquals(0.0, incomeOnly.sumOf { it.expense }, .001)
        assertEquals(20.0, incomeOnly.sumOf { it.income }, .001)
    }

    @Test fun daylightSavingDoesNotShiftMondayBoundary() {
        val tz = TimeZone.getTimeZone("America/New_York")
        val sunday = date(2026, 3, 8, tz)
        val monday = date(2026, 3, 9, tz)
        val weeks = weeklyStatistics(listOf(entry(sunday), entry(monday)), 2026, tz)
        assertNotEquals(weeks.indexOfFirst { it.entries.any { e -> e.transactionDate == sunday } }, weeks.indexOfFirst { it.entries.any { e -> e.transactionDate == monday } })
        assertTrue(weeks.any { it.startMillis == monday })
    }

    @Test fun firstMondayStartsMonthWeekOneAndEarlierDaysBelongToPreviousMonth() {
        val records = listOf(
            entry(date(2026, 3, 1), 5.0), entry(date(2026, 3, 2), 10.0),
            entry(date(2026, 3, 30), 20.0), entry(date(2026, 4, 1), 30.0),
            entry(date(2026, 4, 5), 40.0), entry(date(2026, 4, 6), 50.0)
        )
        val weeks = weeklyStatistics(records, 2026, zone)
        val sunday = weeks.single { it.entries.any { e -> e.transactionDate == date(2026, 3, 1) } }
        assertEquals(2, sunday.ownerMonth)
        assertEquals(4, sunday.number)
        val firstMarchWeek = weeks.single { it.startMillis == date(2026, 3, 2) }
        assertEquals(3, firstMarchWeek.ownerMonth)
        assertEquals(1, firstMarchWeek.number)
        val boundaryWeek = weeks.single { it.startMillis == date(2026, 3, 30) }
        assertEquals(3, boundaryWeek.ownerMonth)
        assertEquals(5, boundaryWeek.number)
        assertEquals(90.0, boundaryWeek.expense, .001)
        val groups = monthlyWeeklyStatistics(records, 2026, zone)
        assertEquals(5.0, groups.single { it.year == 2026 && it.month == 2 }.expense, .001)
        assertEquals(100.0, groups.single { it.year == 2026 && it.month == 3 }.expense, .001)
        assertEquals(50.0, groups.single { it.year == 2026 && it.month == 4 }.expense, .001)
        assertEquals(1, weeks.single { it.startMillis == date(2026, 4, 6) }.number)
    }

    @Test fun monthlyWeekTotalsMatchYearAndCarryInDoesNotLoseJanuaryRecords() {
        val records = listOf(
            entry(date(2025, 12, 31), 999.0), entry(date(2026, 1, 1), 5.0),
            entry(date(2026, 1, 4), 7.0), entry(date(2026, 1, 5), 11.0),
            entry(date(2026, 2, 1), 13.0), entry(date(2026, 2, 2), 17.0),
            entry(date(2026, 12, 31), 19.0), entry(date(2027, 1, 1), 999.0),
            entry(date(2026, 1, 1), 100.0, "INCOME"), entry(date(2026, 1, 2), 999.0, deletedAt = 1)
        )
        val groups = monthlyWeeklyStatistics(records, 2026, zone)
        val carry = groups.single { it.year == 2025 && it.month == 12 }
        assertEquals(12.0, carry.expense, .001)
        assertEquals(100.0, carry.income, .001)
        assertEquals(5, carry.weeks.single().number)
        assertEquals(date(2026, 1, 1), carry.weeks.single().startMillis)
        assertEquals(24.0, groups.single { it.year == 2026 && it.month == 1 }.expense, .001)
        assertEquals(72.0, groups.sumOf { it.expense }, .001)
        assertEquals(100.0, groups.sumOf { it.income }, .001)
        assertEquals(7, groups.sumOf { it.entryCount })
        val incomeOnly = monthlyWeeklyStatistics(records.filter { it.transactionType == "INCOME" }, 2026, zone)
        assertEquals(0.0, incomeOnly.sumOf { it.expense }, .001)
        assertEquals(100.0, incomeOnly.sumOf { it.income }, .001)
    }

    @Test fun eachMonthContainsWeeksNumberedFromItsFirstMonday() {
        listOf(2012, 2024, 2026, 2027).forEach { year ->
            val months = monthlyWeeklyStatistics(emptyList(), year, zone).filter { it.year == year }
            assertEquals((1..12).toList(), months.map { it.month })
            months.forEach { month ->
                assertEquals((1..month.weeks.size).toList(), month.weeks.map { it.number })
                month.weeks.forEach { week -> assertEquals(month.month, week.ownerMonth); assertEquals(year, week.ownerYear) }
            }
        }
    }
}
