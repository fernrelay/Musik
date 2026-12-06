package com.qingyin.a306player.automation

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Calendar days, not 24-hour intervals: handles zone changes and DST gaps/overlaps. */
internal object AutomationTiming {
    fun nextDaily(now: Long, hour: Int, minute: Int, zone: ZoneId = ZoneId.systemDefault()): Long {
        val local = Instant.ofEpochMilli(now).atZone(zone)
        val time = LocalTime.of(hour, minute)
        var next = local.toLocalDate().atTime(time).atZone(zone)
        if (next.toInstant().toEpochMilli() <= now) next = local.toLocalDate().plusDays(1).atTime(time).atZone(zone)
        return next.toInstant().toEpochMilli()
    }

    fun day(now: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()

    // Retain a high-water date even after failures, time changes and opt-out/re-enable.
    fun mayAttempt(day: String, lastAttemptDay: String?): Boolean =
        lastAttemptDay == null || LocalDate.parse(day) > LocalDate.parse(lastAttemptDay)

    fun sleepRemaining(deadline: Long?, now: Long): Long? = deadline?.let { (it - now).coerceAtLeast(0) }
}
