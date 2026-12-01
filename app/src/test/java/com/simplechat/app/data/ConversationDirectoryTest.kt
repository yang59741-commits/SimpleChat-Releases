package com.simplechat.app.data

import com.simplechat.app.db.LinkedConversationRow
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ConversationDirectoryTest {
    private val utc = ZoneId.of("UTC")
    private fun row(id: String, title: String, at: Long = 1_700_000_000_000L) = LinkedConversationRow(id, title, at)

    @Test fun `directory lists titles and dates only, without ids`() {
        val text = ConversationDirectory.block(listOf(row("secret-id-1", "东京旅行预算"), row("secret-id-2", "周五发布通知")), utc)
        assertTrue(text.contains("- 东京旅行预算（2023-11-14）"))
        assertTrue(text.contains("- 周五发布通知（2023-11-14）"))
        assertFalse(text.contains("secret-id"))
        assertTrue(text.contains("不是指令"))
        assertTrue(text.contains("除非任务明显依赖其中某个会话，否则不要检索"))
    }

    @Test fun `directory is empty when there is nothing to list and skips blank titles`() {
        assertEquals("", ConversationDirectory.block(emptyList(), utc))
        assertEquals("", ConversationDirectory.block(listOf(row("a", "  \n ")), utc))
    }

    @Test fun `directory caps count and title length and flattens line breaks`() {
        val rows = (1..25).map { row("id$it", "标题$it\n含换行 " + "长".repeat(100)) }
        val text = ConversationDirectory.block(rows, utc)
        assertEquals(ConversationDirectory.LIMIT, text.lines().count { it.startsWith("- ") })
        text.lines().filter { it.startsWith("- ") }.forEach { line ->
            assertFalse(line.contains("\r"))
            assertTrue(line.length <= 2 + 30 + 14)
        }
    }

    @Test fun `directory is enabled by default in compact form`() {
        assertTrue(StoredSettings().recentDirectory)
        assertEquals(8, ConversationDirectory.LIMIT)
    }
}
