package com.simplechat.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 昼夜默认头像切换时段（本地 22:00 ~ 次日 06:00，前闭后开）及下次切换等待时长测试。
 */
class AssistantAvatarScheduleTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    @Test
    fun `22点到次日6点前为夜晚时段`() {
        assertTrue(isNightAvatarTime(LocalTime.of(22, 0)))
        assertTrue(isNightAvatarTime(LocalTime.of(22, 30)))
        assertTrue(isNightAvatarTime(LocalTime.of(23, 59, 59)))
        assertTrue(isNightAvatarTime(LocalTime.of(0, 0)))
        assertTrue(isNightAvatarTime(LocalTime.of(3, 15)))
        assertTrue(isNightAvatarTime(LocalTime.of(5, 59, 59)))
    }

    @Test
    fun `6点到22点前为白天时段`() {
        assertFalse(isNightAvatarTime(LocalTime.of(6, 0)))
        assertFalse(isNightAvatarTime(LocalTime.of(6, 0, 1)))
        assertFalse(isNightAvatarTime(LocalTime.of(12, 0)))
        assertFalse(isNightAvatarTime(LocalTime.of(20, 15)))
        assertFalse(isNightAvatarTime(LocalTime.of(21, 59, 59)))
    }

    @Test
    fun `计算距离下一次昼夜切换的等待毫秒数`() {
        // 白天 21:59:30 -> 30 秒后切 22:00
        val beforeNight = ZonedDateTime.of(2026, 11, 28, 21, 59, 30, 0, zone)
        assertEquals(30_000L, millisUntilNextAvatarBoundary(beforeNight))

        // 刚进夜晚 22:00:00 -> 8 小时后切次日 06:00
        val atNightStart = ZonedDateTime.of(2026, 11, 28, 22, 0, 0, 0, zone)
        assertEquals(8 * 3_600_000L, millisUntilNextAvatarBoundary(atNightStart))

        // 凌晨 05:58:00 -> 2 分钟后切 06:00
        val beforeMorning = ZonedDateTime.of(2026, 11, 29, 5, 58, 0, 0, zone)
        assertEquals(120_000L, millisUntilNextAvatarBoundary(beforeMorning))

        // 刚进白天 06:00:00 -> 16 小时后切 22:00
        val atMorningStart = ZonedDateTime.of(2026, 11, 29, 6, 0, 0, 0, zone)
        assertEquals(16 * 3_600_000L, millisUntilNextAvatarBoundary(atMorningStart))
    }

    @Test
    fun `距离边界不足一秒时至少等待一秒`() {
        val almostNight = ZonedDateTime.of(2026, 11, 28, 21, 59, 59, 800_000_000, zone)
        assertEquals(1_000L, millisUntilNextAvatarBoundary(almostNight))
    }

    @Test
    fun `侧边栏头像分配在头像池容量内互不重复且结果稳定`() {
        val ids = (1..30).map { "conv-uuid-$it" }
        val poolSize = 18
        val assigned = assignConversationAvatarIndices(ids, poolSize)
        assertEquals(ids.size, assigned.size)
        // 任意连续 poolSize 条会话的头像互不重复
        for (start in 0..(ids.size - poolSize)) {
            val window = ids.subList(start, start + poolSize).map { assigned.getValue(it) }
            assertEquals("Window starting at $start had duplicates: $window", poolSize, window.toSet().size)
        }
        // 重复调用保持稳定一致
        assertEquals(assigned, assignConversationAvatarIndices(ids, poolSize))
    }
}
