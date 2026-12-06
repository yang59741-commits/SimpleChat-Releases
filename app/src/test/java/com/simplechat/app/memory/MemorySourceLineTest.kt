package com.simplechat.app.memory

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemorySourceLineTest {
    @Test fun `memory context names the source conversation and update date so it can be read directly`() {
        val nov30 = LocalDate.of(2026, 11, 30).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val text = MemorySelection.context(
            listOf(
                MemoryEntry(id = "m1", content = "喜欢喝茶", updatedAt = nov30, sourceConversationId = "conv-9"),
                MemoryEntry(id = "m2", content = "住在杭州", updatedAt = 1L),
            ),
            "茶",
            zone = ZoneOffset.UTC,
        )
        assertTrue("【记忆：m1】（更新：2026-11-30；来源会话：conv-9）" in text)
        assertTrue("【记忆：m2】\n" in text)
        assertFalse("【记忆：m2】（来源会话" in text)
        assertTrue("不要在回答中输出" in text)
        assertTrue("按照约定" in text)
        assertTrue("引用标记本身已表明出处" in text)
        assertFalse("【记忆：M1】" in text || "【记忆：M2】" in text)
    }
}
