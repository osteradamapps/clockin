package com.osteradamapps.clockin.notify

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class EndOfDaySchedulerTest {
    private val zone = ZoneId.of("Asia/Jerusalem")

    private fun clockAt(local: String) = Clock.fixed(LocalDateTime.parse(local).atZone(zone).toInstant(), zone)

    @Test fun `before 21 00 the reminder is today`() {
        val t = EndOfDayScheduler.nextTrigger(clockAt("2026-12-03T12:00:00"), 21 * 60)
        assertEquals(LocalDateTime.parse("2026-12-03T21:00:00"), t.toLocalDateTime())
    }

    @Test fun `at or after 21 00 the reminder is tomorrow`() {
        assertEquals(
            LocalDateTime.parse("2026-12-04T21:00:00"),
            EndOfDayScheduler.nextTrigger(clockAt("2026-12-03T21:00:00"), 21 * 60).toLocalDateTime(),
        )
        assertEquals(
            LocalDateTime.parse("2026-12-04T21:00:00"),
            EndOfDayScheduler.nextTrigger(clockAt("2026-12-03T22:30:00"), 21 * 60).toLocalDateTime(),
        )
    }

    @Test fun `custom reminder time is honoured`() {
        val t = EndOfDayScheduler.nextTrigger(Clock.fixed(Instant.parse("2026-12-03T05:00:00Z"), zone), 19 * 60 + 15)
        assertEquals(LocalDateTime.parse("2026-12-03T19:15:00"), t.toLocalDateTime())
    }
}
