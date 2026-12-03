package com.osteradamapps.clockin.util

import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * System clock that follows the device's *current* time zone. `Clock.systemDefaultZone()`
 * captures the zone once, which would log wrong times after travelling while the process
 * stays alive.
 */
object SystemZoneClock : Clock() {
    override fun getZone(): ZoneId = ZoneId.systemDefault()
    override fun withZone(zone: ZoneId): Clock = system(zone)
    override fun instant(): Instant = Instant.now()
    override fun millis(): Long = System.currentTimeMillis()
}
