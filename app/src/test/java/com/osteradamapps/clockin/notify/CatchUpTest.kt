package com.osteradamapps.clockin.notify

import com.osteradamapps.clockin.data.Settings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId

class CatchUpTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private fun at(local: String) = Clock.fixed(LocalDateTime.parse(local).atZone(zone).toInstant(), zone)

    @Test fun `missed reminder today is caught up`() {
        assertTrue(EndOfDayScheduler.needsCatchUp(at("2026-12-03T22:10:00"), Settings(), handledDate = "2026-12-02"))
    }

    @Test fun `no catch-up before the reminder time, after it ran, or when disabled`() {
        assertFalse(EndOfDayScheduler.needsCatchUp(at("2026-12-03T20:59:00"), Settings(), "2026-12-02"))
        assertFalse(EndOfDayScheduler.needsCatchUp(at("2026-12-03T22:10:00"), Settings(), "2026-12-03"))
        assertFalse(EndOfDayScheduler.needsCatchUp(at("2026-12-03T22:10:00"), Settings(reminderEnabled = false), null))
    }
}
