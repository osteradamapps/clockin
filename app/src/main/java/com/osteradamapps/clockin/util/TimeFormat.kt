package com.osteradamapps.clockin.util

import com.osteradamapps.clockin.model.MINUTES_PER_DAY
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

object TimeFormat {
    /** "08:05" — always 24h; this is also the form written to the sheet. */
    fun hhmm(minutes: Int): String {
        val m = Math.floorMod(minutes, MINUTES_PER_DAY)
        return "%02d:%02d".format(Locale.ROOT, m / 60, m % 60)
    }

    fun minutesOf(time: LocalTime): Int = time.hour * 60 + time.minute

    private fun localTime(minutes: Int): LocalTime = Math.floorMod(minutes, MINUTES_PER_DAY).let { LocalTime.of(it / 60, it % 60) }

    /** For display: "08:05" on 24-hour devices, "8:05 AM" on 12-hour ones (the sheet always uses 24h). */
    fun display(minutes: Int, is24Hour: Boolean, locale: Locale = Locale.getDefault()): String =
        if (is24Hour) hhmm(minutes) else DateTimeFormatter.ofPattern("h:mm a", locale).format(localTime(minutes))

    /** Big-clock parts: ("8:05", "AM") or ("08:05", null). */
    fun clockParts(minutes: Int, is24Hour: Boolean, locale: Locale = Locale.getDefault()): Pair<String, String?> =
        if (is24Hour) hhmm(minutes) to null
        else DateTimeFormatter.ofPattern("h:mm", locale).format(localTime(minutes)) to DateTimeFormatter.ofPattern("a", locale).format(localTime(minutes))

    /** "8.5 h" / "9 h" */
    fun hours(minutes: Int): String {
        val h = minutes / 60.0
        return if (minutes % 60 == 0) "${minutes / 60} h" else "%.2f".format(Locale.ROOT, h).trimEnd('0').trimEnd('.') + " h"
    }

    /** "3h 12m" */
    fun duration(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> "${m}m"
            m == 0 -> "${h}h"
            else -> "${h}h ${m}m"
        }
    }

    fun dayName(day: DayOfWeek, locale: Locale = Locale.getDefault()): String =
        day.getDisplayName(TextStyle.FULL, locale)

    fun shortDayName(day: DayOfWeek, locale: Locale = Locale.getDefault()): String =
        day.getDisplayName(TextStyle.SHORT, locale)

    /** "Thursday, 3 December" style, localized. */
    fun longDate(date: LocalDate, locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofPattern("EEEE, d MMMM", locale).format(date)

    /** "24 Oct" */
    fun dayMonth(date: LocalDate, locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofPattern("d MMM", locale).format(date)

    /** "Thu, 3 Dec" */
    fun shortDate(date: LocalDate, locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofPattern("EEE, d MMM", locale).format(date)

    fun mediumDate(date: LocalDate, locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(date)
}
