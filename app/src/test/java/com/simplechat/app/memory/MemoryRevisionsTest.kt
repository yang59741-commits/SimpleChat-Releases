package com.simplechat.app.memory

import com.simplechat.app.data.BackupMessage
import com.simplechat.app.data.toBackup
import com.simplechat.app.data.toEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class MemoryRevisionsTest {
    private val first = MemoryEntry("one", "住在甲地", 100, topic = "住址")
    private val second = MemoryEntry("two", "已搬到乙地", 200, topic = "住址", evidence = "我搬到乙地了")

    @Test fun correctionsAffectAutomaticContextWithoutLosingTheOldRecordOrItsId() {
        val entries = listOf(first, second)
        val latest = MemorySelection.contextWithSources(entries, "住在哪")
        assertEquals(listOf(second), latest.entries)
        assertFalse("甲地" in latest.text)
        assertTrue("乙地" in latest.text)
        assertFalse("甲地" in MemorySelection.voiceContext(entries))
        val response = MemoryToolResponses(null, { 300L }, true, false).readResponse(
            MemoryState(entries = entries), entries, false, null, null, false,
        )
        assertTrue(response.contains("historical"))
        assertTrue(response.contains("住在甲地"))
        assertEquals(listOf(first), MemoryRevisions(listOf(first)).current(listOf(first)))
    }

    @Test fun unrelatedFactsTiesPinsAndStoryEventsAreNotSilentlyLost() {
        val all = listOf(first.copy(pinned = true), second, first.copy(id = "third", updatedAt = 200),
            first.copy(id = "story", origin = MemoryOrigin.ADVENTURE), first.copy(id = "other", topic = "家乡"))
        assertEquals(all, MemoryRevisions(all).current(all))
        val additional = second.copy(evidence = "", content = "在乙地有过短期出差")
        assertFalse(MemoryRevisions(listOf(first, additional)).historical(first))
    }

    @Test fun queriesOnlyUseAnEligibleDirectFollowup() {
        val previous = "今天正在测试表情键盘"
        assertEquals("还是不行啊\n$previous", RecallQuery.forTurn("还是不行啊", previous, 800))
        assertEquals("换个话题", RecallQuery.forTurn("换个话题", previous, 800))
        assertEquals("明天天气", RecallQuery.forTurn("明天天气", previous, 800))
        assertEquals("后来呢", RecallQuery.forTurn("后来呢", previous, 3_600_000))
        assertEquals("后来呢", RecallQuery.forTurn("后来呢", "别查其他会话", 800))
        assertEquals("继续", RecallQuery.forTurn("继续", "不要记住这段聊天", 800))
    }

    @Test fun legacyMessagesStayUnassignedAndFullBackupsRetainKnownActors() {
        val legacy = Json.decodeFromString<BackupMessage>(
            """{"id":"a","role":"assistant","content":"原消息","createdAt":8}""",
        )
        val row = legacy.toEntity("old")
        assertNull(row.companionScope)
        assertEquals("原消息", row.content)
        val scope = CompanionIdentity.scope("甲", "温柔", emptyList(), "")
        val roundTrip = Json.decodeFromString<BackupMessage>(Json.encodeToString(row.copy(companionScope = scope).toBackup()))
        assertEquals(scope, roundTrip.toEntity("new").companionScope)
        assertNull(roundTrip.copy(role = "user").toEntity("new").companionScope)
    }
}
