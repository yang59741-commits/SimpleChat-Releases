package com.simplechat.app.checkin

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckInRecordsTest {

    @Test
    fun `records round-trip through the string set`() {
        val records = mapOf(
            LocalDate.of(2026, 11, 16) to CheckInRecord(1_000L, "2026-11-16-1000.jpg"),
            LocalDate.of(2026, 11, 17) to CheckInRecord(2_000L, "2026-11-17-2000.jpg"),
        )
        assertEquals(records, CheckInRecords.decode(CheckInRecords.encode(records)))
    }

    @Test
    fun `entries without a photo do not count as check-ins`() {
        val decoded = CheckInRecords.decode(setOf("2026-11-17=1000", "2026-11-16=1000="))
        assertTrue(decoded.isEmpty())
    }

    @Test
    fun `malformed entries are dropped instead of crashing`() {
        val decoded = CheckInRecords.decode(
            setOf("not-a-date=1000=a.jpg", "2026-11-17=abc=a.jpg", "2026-11-15=5=ok.jpg"),
        )
        assertEquals(mapOf(LocalDate.of(2026, 11, 15) to CheckInRecord(5L, "ok.jpg")), decoded)
    }

    @Test
    fun `reminder time decodes minutes of day and falls back to the default`() {
        assertEquals(LocalTime.of(8, 30), CheckInRecords.decodeTime(8 * 60 + 30))
        assertEquals(LocalTime.of(0, 0), CheckInRecords.decodeTime(0))
        assertEquals(LocalTime.of(23, 59), CheckInRecords.decodeTime(24 * 60 - 1))
        assertEquals(CheckInSchedule.REMINDER_TIME, CheckInRecords.decodeTime(-1))
        assertEquals(CheckInSchedule.REMINDER_TIME, CheckInRecords.decodeTime(24 * 60))
    }

    @Test
    fun `makeup window decodes hours and falls back to twelve`() {
        assertEquals(1, CheckInRecords.decodeGrace(1))
        assertEquals(6, CheckInRecords.decodeGrace(6))
        assertEquals(24, CheckInRecords.decodeGrace(24))
        // 从没设置过（读不到）、被写坏：回到 12 小时，而不是 0 或者无限
        assertEquals(CheckInSchedule.DEFAULT_GRACE_HOURS, CheckInRecords.decodeGrace(-1))
        assertEquals(CheckInSchedule.DEFAULT_GRACE_HOURS, CheckInRecords.decodeGrace(0))
        assertEquals(CheckInSchedule.DEFAULT_GRACE_HOURS, CheckInRecords.decodeGrace(25))
        assertEquals(12, CheckInSchedule.DEFAULT_GRACE_HOURS)
    }
}
