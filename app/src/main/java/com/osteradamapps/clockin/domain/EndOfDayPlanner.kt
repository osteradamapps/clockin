package com.osteradamapps.clockin.domain

import com.osteradamapps.clockin.model.EndOfDayPlan
import com.osteradamapps.clockin.model.ScheduleEntry
import com.osteradamapps.clockin.model.Session
import java.time.LocalDate

object EndOfDayPlanner {
    /**
     * Decides what the end-of-day reminder should offer for [date]:
     * - nothing if there's no schedule entry for that weekday;
     * - if the user is still clocked in (even after an earlier complete session that day),
     *   closing that session at the scheduled end, keeping their clock-in time and location;
     * - nothing if the user already clocked both in and out that day;
     * - otherwise the scheduled hours.
     */
    fun plan(date: LocalDate, schedule: List<ScheduleEntry>, sessionsThatDay: List<Session>): EndOfDayPlan? {
        val entry = schedule.firstOrNull { it.day == date.dayOfWeek.value } ?: return null
        val open = sessionsThatDay.lastOrNull { it.isOpen }
        if (open == null && sessionsThatDay.any { it.isComplete }) return null
        val timeIn = open?.timeIn ?: entry.startMinutes
        if (timeIn >= entry.endMinutes) return null // clocked in after the scheduled end — nothing sensible to offer
        return EndOfDayPlan(
            date = date.toString(),
            timeIn = timeIn,
            timeOut = entry.endMinutes,
            location = open?.location ?: entry.location,
            usesClockIn = open != null,
        )
    }
}
