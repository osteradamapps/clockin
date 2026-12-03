package com.osteradamapps.clockin.sheets

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class SheetValuesTest {
    @Test fun `serial numbers parse as dates`() {
        val serial = ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 30), LocalDate.of(2026, 12, 3)).toDouble()
        assertEquals(LocalDate.of(2026, 12, 3), SheetValues.parseDate(JsonPrimitive(serial)))
    }

    @Test fun `text dates typed by hand still parse`() {
        assertEquals(LocalDate.of(2026, 12, 3), SheetValues.parseDate(JsonPrimitive("2026-12-03")))
        assertEquals(LocalDate.of(2026, 12, 3), SheetValues.parseDate(JsonPrimitive("3/12/2026")))
        assertNull(SheetValues.parseDate(JsonPrimitive("")))
        assertNull(SheetValues.parseDate(JsonNull))
        assertNull(SheetValues.parseDate(JsonPrimitive("soon")))
    }

    @Test fun `time fractions and text times parse to minutes`() {
        assertEquals(8 * 60 + 30, SheetValues.parseTime(JsonPrimitive(8.5 / 24)))
        assertEquals(17 * 60 + 45, SheetValues.parseTime(JsonPrimitive(46000 + (17.75 / 24)))) // date-time serial
        assertEquals(8 * 60 + 5, SheetValues.parseTime(JsonPrimitive("8:05")))
        assertNull(SheetValues.parseTime(JsonPrimitive("25:00")))
        assertNull(SheetValues.parseTime(JsonPrimitive("")))
    }

    @Test fun `notes are always stored as literal text (CWE-1236, no type coercion)`() {
        assertEquals("'=IMPORTXML(\"http://x\",\"//a\")", SheetValues.textCell("=IMPORTXML(\"http://x\",\"//a\")"))
        assertEquals("'+972 call", SheetValues.textCell("+972 call"))
        assertEquals("'@here", SheetValues.textCell("@here"))
        assertEquals("'0501234567", SheetValues.textCell("0501234567"))
        assertEquals("'1/2", SheetValues.textCell("1/2"))
        assertEquals("'TRUE", SheetValues.textCell("TRUE"))
        assertEquals("'plain note", SheetValues.textCell("  plain note "))
        assertEquals("'a b", SheetValues.textCell("a\nb"))
        assertEquals("", SheetValues.textCell("   "))
    }

    @Test fun `cells written to the sheet use locale-independent forms`() {
        assertEquals("2026-12-03", SheetValues.dateCell(LocalDate.of(2026, 12, 3)))
        assertEquals("08:05", SheetValues.timeCell(485))
    }
}
