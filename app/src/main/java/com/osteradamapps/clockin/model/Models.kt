package com.osteradamapps.clockin.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalDate

/** Where the work happened. Written to the sheet's "Location" column. */
@Serializable
enum class WorkLocation(val sheetLabel: String) {
    OFFICE("Office"),
    AWAY("Away");

    companion object {
        fun fromSheet(value: String?): WorkLocation? =
            entries.firstOrNull { it.sheetLabel.equals(value?.trim(), ignoreCase = true) }
    }
}

/** Values written to the sheet's "Source" column. */
object Sources {
    const val APP = "App"
    const val SCHEDULE = "Schedule"
    const val APP_AND_SCHEDULE = "App + Schedule"
}

/**
 * One recurring weekly entry, e.g. "Sunday 08:30–18:00 Office".
 * [day] uses ISO numbering (1 = Monday … 7 = Sunday). Times are minutes after midnight.
 */
@Serializable
data class ScheduleEntry(
    val day: Int,
    val startMinutes: Int,
    val endMinutes: Int,
    val location: WorkLocation,
) {
    val dayOfWeek: DayOfWeek get() = DayOfWeek.of(day)
    val durationMinutes: Int get() = (endMinutes - startMinutes).coerceAtLeast(0)
}

/** A work session as the app knows it locally (mirrors one row in the sheet). */
@Serializable
data class Session(
    val date: String,
    val timeIn: Int?,
    val timeOut: Int?,
    val location: WorkLocation,
    val note: String = "",
    val source: String = Sources.APP,
) {
    val isOpen: Boolean get() = timeIn != null && timeOut == null
    val isComplete: Boolean get() = timeIn != null && timeOut != null
    val durationMinutes: Int?
        get() = if (timeIn != null && timeOut != null) Math.floorMod(timeOut - timeIn, MINUTES_PER_DAY) else null
}

/** A change waiting to be written to the sheet. Applied in order by the sync worker. */
@Serializable
sealed class PendingOp {
    abstract val id: String
    abstract val date: String

    /** Start a session: append a row with only "Time in". */
    @Serializable
    @SerialName("clock_in")
    data class ClockIn(
        override val id: String,
        override val date: String,
        val timeIn: Int,
        val location: WorkLocation,
        val note: String,
    ) : PendingOp()

    /** Finish the open session that started at [timeIn]. */
    @Serializable
    @SerialName("clock_out")
    data class ClockOut(
        override val id: String,
        override val date: String,
        val timeIn: Int,
        val timeOut: Int,
        val location: WorkLocation,
        val note: String,
    ) : PendingOp()

    /** Log a full day from the schedule (completing an open session if there is one). */
    @Serializable
    @SerialName("log_day")
    data class LogDay(
        override val id: String,
        override val date: String,
        val timeIn: Int,
        val timeOut: Int,
        val location: WorkLocation,
        val note: String,
        val completesOpenSession: Boolean,
    ) : PendingOp()
}

/** What the end-of-day reminder offers to log. */
@Serializable
data class EndOfDayPlan(
    val date: String,
    val timeIn: Int,
    val timeOut: Int,
    val location: WorkLocation,
    /** True when [timeIn] comes from the user's own clock-in rather than the schedule. */
    val usesClockIn: Boolean,
) {
    val localDate: LocalDate get() = LocalDate.parse(date)
}

const val MINUTES_PER_DAY = 24 * 60

/** Sunday-first week, as used in Israel. */
val WEEK_ORDER: List<DayOfWeek> = listOf(
    DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
    DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY,
)
