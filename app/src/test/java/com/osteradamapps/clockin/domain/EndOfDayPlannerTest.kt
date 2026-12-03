package com.osteradamapps.clockin.domain

import com.osteradamapps.clockin.model.ScheduleEntry
import com.osteradamapps.clockin.model.Session
import com.osteradamapps.clockin.model.WorkLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class EndOfDayPlannerTest {
    private val sunday = LocalDate.of(2026, 12, 6)
    private val tuesday = LocalDate.of(2026, 12, 8)
    private val schedule = listOf(
        ScheduleEntry(DayOfWeek.SUNDAY.value, 8 * 60 + 30, 18 * 60, WorkLocation.OFFICE),
        ScheduleEntry(DayOfWeek.TUESDAY.value, 8 * 60 + 30, 17 * 60 + 30, WorkLocation.AWAY),
    )

    @Test fun `no schedule entry for the weekday means no reminder`() {
        assertNull(EndOfDayPlanner.plan(LocalDate.of(2026, 12, 7), schedule, emptyList())) // Monday
    }

    @Test fun `scheduled day without sessions offers the scheduled hours`() {
        val plan = EndOfDayPlanner.plan(tuesday, schedule, emptyList())!!
        assertEquals(510, plan.timeIn)
        assertEquals(1050, plan.timeOut)
        assertEquals(WorkLocation.AWAY, plan.location)
        assertFalse(plan.usesClockIn)
    }

    @Test fun `clocked in and out means no reminder`() {
        val sessions = listOf(Session(sunday.toString(), 540, 1000, WorkLocation.OFFICE))
        assertNull(EndOfDayPlanner.plan(sunday, schedule, sessions))
    }

    @Test fun `clocked in only uses the clock-in time and location over the schedule`() {
        val sessions = listOf(Session(sunday.toString(), 9 * 60 + 12, null, WorkLocation.AWAY))
        val plan = EndOfDayPlanner.plan(sunday, schedule, sessions)!!
        assertEquals(9 * 60 + 12, plan.timeIn)
        assertEquals(18 * 60, plan.timeOut)
        assertEquals(WorkLocation.AWAY, plan.location)
        assertTrue(plan.usesClockIn)
    }

    @Test fun `open session after an earlier complete one is still offered for closing`() {
        val sessions = listOf(
            Session(sunday.toString(), 480, 720, WorkLocation.OFFICE),
            Session(sunday.toString(), 780, null, WorkLocation.OFFICE),
        )
        val plan = EndOfDayPlanner.plan(sunday, schedule, sessions)!!
        assertEquals(780, plan.timeIn)
        assertEquals(18 * 60, plan.timeOut)
        assertTrue(plan.usesClockIn)
    }

    @Test fun `clock-in after the scheduled end offers nothing`() {
        val sessions = listOf(Session(sunday.toString(), 19 * 60, null, WorkLocation.OFFICE))
        assertNull(EndOfDayPlanner.plan(sunday, schedule, sessions))
    }
}
