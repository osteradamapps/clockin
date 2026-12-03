package com.osteradamapps.clockin.ui

import com.osteradamapps.clockin.model.ScheduleEntry
import com.osteradamapps.clockin.model.WorkLocation
import com.osteradamapps.clockin.ui.schedule.mergeSchedule
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleMergeTest {
    @Test fun `adding replaces the same weekday and keeps Sunday-first order`() {
        val existing = listOf(ScheduleEntry(7, 510, 1080, WorkLocation.OFFICE), ScheduleEntry(2, 510, 1050, WorkLocation.AWAY))
        val merged = mergeSchedule(existing, listOf(ScheduleEntry(2, 540, 1020, WorkLocation.OFFICE), ScheduleEntry(1, 480, 960, WorkLocation.OFFICE)))
        assertEquals(listOf(7, 1, 2), merged.map { it.day })
        assertEquals(540, merged.single { it.day == 2 }.startMinutes)
    }
}
