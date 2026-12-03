package com.osteradamapps.clockin.domain

import com.osteradamapps.clockin.FakeSheet
import com.osteradamapps.clockin.model.PendingOp
import com.osteradamapps.clockin.model.Sources
import com.osteradamapps.clockin.model.WorkLocation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class OpApplierTest {
    private val day = "2026-12-03"
    private val sheet = FakeSheet()

    @Test fun `clock in then out produces one complete row`() = runTest {
        OpApplier.apply(PendingOp.ClockIn("1", day, 510, WorkLocation.OFFICE, "standup"), sheet)
        OpApplier.apply(PendingOp.ClockOut("2", day, 510, 1080, WorkLocation.OFFICE, ""), sheet)
        assertEquals(1, sheet.rows.size)
        with(sheet.rows[0]) {
            assertEquals(LocalDate.parse(day), date)
            assertEquals(510, timeIn); assertEquals(1080, timeOut)
            assertEquals("standup", note) // blank note at clock-out keeps the clock-in note
            assertEquals(Sources.APP, source)
        }
    }

    @Test fun `re-applying operations after a retry does not duplicate rows`() = runTest {
        val clockIn = PendingOp.ClockIn("1", day, 510, WorkLocation.OFFICE, "")
        val clockOut = PendingOp.ClockOut("2", day, 510, 1080, WorkLocation.AWAY, "late")
        repeat(2) { OpApplier.apply(clockIn, sheet) }
        repeat(2) { OpApplier.apply(clockOut, sheet) }
        assertEquals(1, sheet.rows.size)
        assertEquals(WorkLocation.AWAY, sheet.rows[0].location)
        assertEquals("late", sheet.rows[0].note)
    }

    @Test fun `clock out still records the session if the open row was deleted by hand`() = runTest {
        OpApplier.apply(PendingOp.ClockIn("1", day, 510, WorkLocation.OFFICE, ""), sheet)
        sheet.rows.clear()
        OpApplier.apply(PendingOp.ClockOut("2", day, 510, 1080, WorkLocation.OFFICE, ""), sheet)
        assertEquals(1, sheet.rows.size)
        assertEquals(510, sheet.rows[0].timeIn); assertEquals(1080, sheet.rows[0].timeOut)
    }

    @Test fun `rows are matched by date and time even after manual edits elsewhere`() = runTest {
        sheet.rows += FakeSheet.Row(LocalDate.parse("2026-12-01"), 480, 960, WorkLocation.OFFICE, "manual", "")
        OpApplier.apply(PendingOp.ClockIn("1", day, 510, WorkLocation.OFFICE, ""), sheet)
        sheet.rows.add(0, FakeSheet.Row(LocalDate.parse("2026-11-30"), 480, 960, WorkLocation.OFFICE, "inserted", ""))
        OpApplier.apply(PendingOp.ClockOut("2", day, 510, 1000, WorkLocation.OFFICE, ""), sheet)
        assertEquals(1000, sheet.rows.single { it.date == LocalDate.parse(day) }.timeOut)
        assertEquals(960, sheet.rows[0].timeOut)
    }

    @Test fun `scheduled day completes an open clock-in`() = runTest {
        OpApplier.apply(PendingOp.ClockIn("1", day, 545, WorkLocation.AWAY, ""), sheet)
        OpApplier.apply(PendingOp.LogDay("2", day, 545, 1080, WorkLocation.AWAY, "", completesOpenSession = true), sheet)
        assertEquals(1, sheet.rows.size)
        assertEquals(1080, sheet.rows[0].timeOut)
        assertEquals(Sources.APP_AND_SCHEDULE, sheet.rows[0].source)
    }

    @Test fun `scheduled day without clock-in appends a schedule row once`() = runTest {
        val op = PendingOp.LogDay("1", day, 510, 1080, WorkLocation.OFFICE, "", completesOpenSession = false)
        OpApplier.apply(op, sheet)
        OpApplier.apply(op, sheet)
        assertEquals(1, sheet.rows.size)
        assertEquals(Sources.SCHEDULE, sheet.rows[0].source)
    }
}
