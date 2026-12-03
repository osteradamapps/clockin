package com.osteradamapps.clockin.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class PeriodsTest {
    private fun p(date: String, start: Int) = Periods.periodFor(LocalDate.parse(date), start)

    @Test fun `starting on the 24th, 24 Oct to 23 Nov is the Nov sheet`() {
        assertEquals("Nov 2026", p("2026-10-24", 24).tabTitle)
        assertEquals("Nov 2026", p("2026-11-23", 24).tabTitle)
        assertEquals("Dec 2026", p("2026-11-24", 24).tabTitle)
        assertEquals(LocalDate.parse("2026-10-24"), p("2026-11-01", 24).start)
        assertEquals(LocalDate.parse("2026-11-23"), p("2026-11-01", 24).end)
    }

    @Test fun `periods roll over the year`() {
        assertEquals("Jan 2027", p("2026-12-24", 24).tabTitle)
        assertEquals("Jan 2027", p("2027-01-10", 24).tabTitle)
        assertEquals(202701, p("2027-01-10", 24).sheetId)
    }

    @Test fun `starting on the 1st gives calendar months`() {
        val period = p("2026-11-15", 1)
        assertEquals(LocalDate.parse("2026-11-01"), period.start)
        assertEquals(LocalDate.parse("2026-11-30"), period.end)
        assertEquals("Nov 2026", period.tabTitle)
    }

    @Test fun `days past a short month's end clamp to its last day`() {
        // Start day 31: Jan 31 – Feb 27 is "Feb", Feb 28 – Mar 30 is "Mar"
        assertEquals(LocalDate.parse("2026-01-31"), p("2026-02-27", 31).start)
        assertEquals("Feb 2026", p("2026-02-27", 31).tabTitle)
        assertEquals(LocalDate.parse("2026-02-28"), p("2026-02-28", 31).start)
        assertEquals("Mar 2026", p("2026-03-30", 31).tabTitle)
        assertEquals("Apr 2026", p("2026-03-31", 31).tabTitle)
    }

    @Test fun `every day belongs to exactly one contiguous period`() {
        for (startDay in listOf(1, 15, 24, 29, 30, 31)) {
            var d = LocalDate.parse("2026-01-01")
            var prev = Periods.periodFor(d, startDay)
            while (d.isBefore(LocalDate.parse("2028-01-01"))) {
                val cur = Periods.periodFor(d, startDay)
                assert(!d.isBefore(cur.start) && !d.isAfter(cur.end)) { "$d not in $cur (start $startDay)" }
                if (cur != prev) assertEquals("gap/overlap at $d start $startDay", prev.end.plusDays(1), cur.start)
                prev = cur
                d = d.plusDays(1)
            }
        }
    }
}
