package com.osteradamapps.clockin.domain

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.min

/** One monthly period, e.g. 24 Oct – 23 Nov, stored in a tab named after its last month ("Nov 2026"). */
data class Period(val start: LocalDate, val end: LocalDate) {
    val tabTitle: String get() = TAB_NAME.format(end)

    /** Stable tab id (yyyymm), so the tab is found even if the user renames it. */
    val sheetId: Int get() = end.year * 100 + end.monthValue

    companion object {
        private val TAB_NAME: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
    }
}

object Periods {
    /** The day a period starts in [month]; days past the month's end clamp to its last day. */
    fun startIn(month: YearMonth, startDay: Int): LocalDate =
        month.atDay(min(startDay.coerceIn(1, 31), month.lengthOfMonth()))

    fun periodFor(date: LocalDate, startDay: Int): Period {
        val month = YearMonth.from(date)
        val thisMonthStart = startIn(month, startDay)
        val start = if (!date.isBefore(thisMonthStart)) thisMonthStart else startIn(month.minusMonths(1), startDay)
        val nextStart = startIn(YearMonth.from(start).plusMonths(1), startDay)
        return Period(start, nextStart.minusDays(1))
    }
}

/** Which tab a row belongs in. */
sealed interface TabPolicy {
    fun targetFor(date: LocalDate): TabTarget

    /** Everything in one tab (the original "Log"). */
    data object SingleLog : TabPolicy {
        override fun targetFor(date: LocalDate) = TabTarget(LOG_SHEET_ID, "Log")
    }

    /** A new tab per monthly period starting on [startDay]. */
    data class Monthly(val startDay: Int) : TabPolicy {
        override fun targetFor(date: LocalDate): TabTarget = Periods.periodFor(date, startDay).let { TabTarget(it.sheetId, it.tabTitle) }
    }

    companion object {
        const val LOG_SHEET_ID = 0
    }
}

data class TabTarget(val sheetId: Int, val title: String)
