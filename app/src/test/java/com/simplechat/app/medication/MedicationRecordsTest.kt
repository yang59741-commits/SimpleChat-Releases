package com.simplechat.app.medication

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicationRecordsTest {

    @Test
    fun `records round-trip through the string set`() {
        val records = mapOf(
            LocalDate.of(2026, 11, 16) to MedicationRecord(1_000L, "2026-11-16-1000.jpg"),
            LocalDate.of(2026, 11, 17) to MedicationRecord(2_000L, "2026-11-17-2000.jpg"),
        )
        assertEquals(records, MedicationRecords.decode(MedicationRecords.encode(records)))
    }

    @Test
    fun `entries without a photo do not count as check-ins`() {
        val decoded = MedicationRecords.decode(setOf("2026-11-17=1000", "2026-11-16=1000="))
        assertTrue(decoded.isEmpty())
    }

    @Test
    fun `malformed entries are dropped instead of crashing`() {
        val decoded = MedicationRecords.decode(
            setOf("not-a-date=1000=a.jpg", "2026-11-17=abc=a.jpg", "2026-11-15=5=ok.jpg"),
        )
        assertEquals(mapOf(LocalDate.of(2026, 11, 15) to MedicationRecord(5L, "ok.jpg")), decoded)
    }

    @Test
    fun `reminder time decodes minutes of day and falls back to the default`() {
        assertEquals(LocalTime.of(8, 30), MedicationRecords.decodeTime(8 * 60 + 30))
        assertEquals(LocalTime.of(0, 0), MedicationRecords.decodeTime(0))
        assertEquals(LocalTime.of(23, 59), MedicationRecords.decodeTime(24 * 60 - 1))
        assertEquals(MedicationSchedule.REMINDER_TIME, MedicationRecords.decodeTime(-1))
        assertEquals(MedicationSchedule.REMINDER_TIME, MedicationRecords.decodeTime(24 * 60))
    }

    @Test
    fun `makeup window decodes hours and falls back to twelve`() {
        for (hours in 1..12) assertEquals(hours, MedicationRecords.decodeGrace(hours))
        // 旧版允许较长时限，恢复设置时沿用新上限。
        for (hours in listOf(13, 16, 20, 24)) assertEquals(12, MedicationRecords.decodeGrace(hours))
        // 从没设置过（读不到）、被写坏：回到 12 小时，而不是 0 或者无限
        assertEquals(MedicationSchedule.DEFAULT_GRACE_HOURS, MedicationRecords.decodeGrace(-1))
        assertEquals(MedicationSchedule.DEFAULT_GRACE_HOURS, MedicationRecords.decodeGrace(0))
        assertEquals(MedicationSchedule.DEFAULT_GRACE_HOURS, MedicationRecords.decodeGrace(25))
        assertEquals(12, MedicationSchedule.DEFAULT_GRACE_HOURS)
    }
}
