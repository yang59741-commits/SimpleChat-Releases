package com.simplechat.app.memory

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import org.junit.Assert.*
import org.junit.Test

class MemoryRulesTest {
    @Test fun `previous evidence requires a positive confirmation`() {
        val previous = "我下个月搬去上海"
        for (reply in listOf("不要记住", "不是", "好？", "天气呢", "no", "yes, but don't save it")) {
            assertFalse(MemoryRules.isEvidenceGrounded("搬去上海", reply, previous))
        }
        for (reply in listOf("是的，记住吧！", "没错", "Yes, please")) {
            assertTrue(MemoryRules.isEvidenceGrounded("搬去上海", reply, previous))
        }
    }
    @Test fun `memory errors carry resource ids without resolving resources`() {
        fun expect(resource: Int, action: () -> Unit) {
            try { action(); fail("Expected localized memory failure") }
            catch (error: AppTextException) { assertEquals(resource, error.text.resId) }
        }
        expect(R.string.err_memory_entry_length) { MemoryRules.clean(" ") }
    }

    @Test fun `persisted error codes and legacy text map to current language resources without exposing unknown payloads`() {
        assertEquals(R.string.err_memory_context_failed, MemoryErrors.resource(MemoryErrors.CONTEXT_FAILED))
        assertEquals(R.string.err_memory_context_failed, MemoryErrors.resource("长期记忆暂时无法读取，普通聊天不受影响。"))
        assertEquals(R.string.err_memory_learn_failed, MemoryErrors.resource(MemoryErrors.LEARN_FAILED))
        assertEquals(R.string.err_memory_learn_failed, MemoryErrors.resource("长期记忆学习失败，请检查服务配置；已有记忆未删除。"))
        assertEquals(R.string.err_memory_learn_failed, MemoryErrors.resource("unknown server payload with secret"))
    }
    @Test fun `memory normalization handles case and unicode whitespace`() {
        assertEquals(MemoryRules.key("Straße"), MemoryRules.key("STRASSE"))
        assertEquals(MemoryRules.key("prefer chinese"), MemoryRules.key(" PREFER\u00a0CHINESE "))
    }

    @Test fun `context ranks chinese matches ahead of recent unrelated memories and respects budget`() {
        val relevant = MemoryEntry(content = "我喜欢养猫", updatedAt = 1)
        val entries = (1..80).map { MemoryEntry(content = "其他偏好 $it " + "长".repeat(450), updatedAt = it.toLong()) } + relevant
        val context = MemorySelection.context(entries, "养猫需要什么")
        assertTrue(context.startsWith("以下为长期记忆资料"))
        assertTrue(context.indexOf("我喜欢养猫") < context.indexOf("其他偏好"))
        assertTrue(context.length <= 4000)
        assertTrue(context.lines().count { it.startsWith("- ") } <= 12)
        assertEquals("", MemorySelection.context(emptyList(), "query"))
    }

    @Test fun `context sources are exactly the selected entries with stable citation ids`() {
        val entries = (1..20).map { MemoryEntry(id = "memory-$it", content = "偏好 $it " + "长".repeat(450), updatedAt = it.toLong()) }
        val context = MemorySelection.contextWithSources(entries, "偏好")
        assertEquals(MemorySelection.selectedEntries(entries, "偏好"), context.entries)
        assertTrue(context.text.length <= 4000)
        assertTrue(context.entries.size <= 12)
        context.entries.forEach { entry ->
            assertTrue(context.text.contains("${entry.content} 【记忆：${entry.id}】"))
        }
        entries.filter { it !in context.entries }.forEach { entry ->
            assertFalse(context.text.contains("【记忆：${entry.id}】"))
        }
        assertEquals(MemoryContext(), MemorySelection.contextWithSources(emptyList(), "偏好"))
    }

    @Test fun `a moderate library is expanded in full so unrelated wording still sees every memory`() {
        val entries = (1..25).map { MemoryEntry(id = "m$it", topic = "主题$it", content = "条目内容 $it", updatedAt = it.toLong()) }
        val context = MemorySelection.contextWithSources(entries, "周末想出去玩")
        assertEquals(25, context.entries.size)
        assertFalse(context.text.contains("未展开"))
    }

    @Test fun `overflow keeps a topic only index without ids or contents and points to read_memories`() {
        val entries = (1..60).map { MemoryEntry(id = "mem-$it", topic = "话题$it", content = "内容$it " + "长".repeat(150), updatedAt = it.toLong()) }
        val context = MemorySelection.contextWithSources(entries, "你好")
        val index = context.text.substringAfter("另有 ")
        assertTrue(context.text.contains("条记忆未展开，主题："))
        assertTrue(context.text.contains("read_memories"))
        assertTrue(context.text.length <= 4000)
        assertTrue(context.entries.size < entries.size)
        entries.filter { it !in context.entries }.forEach { assertFalse(context.text.contains("【记忆：${it.id}】")) }
        assertFalse(index.contains("内容"))
    }

    @Test fun `context lines carry the topic label and the header encourages proactive use`() {
        val entries = listOf(
            MemoryEntry(id = "m1", content = "用中文回答", topic = "回答\n语言"),
            MemoryEntry(id = "m2", content = "旧条目没有话题"),
        )
        val context = MemorySelection.context(entries, "你好")
        assertTrue(context.contains("- [回答 语言] 用中文回答 【记忆：m1】"))
        assertTrue(context.contains("- 旧条目没有话题 【记忆：m2】"))
        assertTrue(context.contains("主动"))
        assertFalse(context.contains("不要引用"))
    }

    @Test fun `save tool requires current user evidence allowed category and no credentials`() {
        assertNull(MemoryRules.requestRejection("我长期偏好中文", "偏好中文", "长期偏好中文", "preference"))
        assertNotNull(MemoryRules.requestRejection("我长期偏好中文", "偏好中文", "助手猜测", "preference"))
        assertNotNull(MemoryRules.requestRejection("我长期偏好中文", "偏好中文", "", "preference"))
        assertNotNull(MemoryRules.requestRejection("今天帮我查天气", "今天查天气", "查天气", "temporary"))
        assertNotNull(MemoryRules.requestRejection("我的密码是: abc123", "密码: abc123", "密码是: abc123", "profile"))
        assertNotNull(MemoryRules.requestRejection("记住 sk-abcdefghijk123", "sk-abcdefghijk123", "sk-abcdefghijk123", "profile"))
        assertNotNull(MemoryRules.requestRejection("长".repeat(501), "长".repeat(501), "长", "goal"))
    }

    @Test fun `requested save preserves existing entries and duplicate is a no-op`() {
        val manual = MemoryEntry(id = "manual", content = "Prefer Chinese", updatedAt = 1)
        val original = MemoryState(entries = listOf(manual), lastError = "previous")
        val duplicate = MemoryWrite(" prefer   CHINESE ", "回答语言", "preference", "Chinese", "new-conversation", "message")
        val (unchanged, existing) = MemoryRules.saveFromTool(original, duplicate, original.entries)
        assertSame(original, unchanged)
        assertEquals("existing", existing.status)
        assertEquals(manual, existing.entry)
        val (saved, result) = MemoryRules.saveFromTool(original, duplicate.copy(content = "喜欢猫", topic = "动物偏好", conversationId = "current-conversation"), original.entries)
        assertEquals("saved", result.status)
        assertEquals(manual, saved.entries.first())
        assertEquals("current-conversation", saved.entries.last().sourceConversationId)
        assertEquals(saved.entries.last(), result.entry)
        assertEquals("", saved.lastError)
    }

    @Test fun `disabled and full memories behave safely with 160 capacity eviction and hard protection`() {
        val disabled = MemoryState(enabled = false)
        val request = MemoryWrite("偏好中文", "回答语言", "preference", "中文", "source", "message")
        assertSame(disabled, MemoryRules.saveFromTool(disabled, request, disabled.entries).first)
        assertEquals("disabled", MemoryRules.saveFromTool(disabled, request, disabled.entries).second.status)

        // 160 unpinned entries triggers capacity eviction instead of failing with "full".
        val fullUnpinned = MemoryState(
            entries = (1..MemoryRules.MAX_ENTRIES).map { i ->
                MemoryEntry(id = "u-$i", content = "memory $i", updatedAt = i.toLong(), category = "goal")
            },
        )
        val (evictedState, evictedResult) = MemoryRules.saveFromTool(fullUnpinned, request, fullUnpinned.entries)
        assertEquals("saved", evictedResult.status)
        assertNotNull(evictedResult.evictedEntry)
        assertEquals("u-1", evictedResult.evictedEntry!!.id)
        assertEquals(MemoryRules.MAX_ENTRIES, evictedState.entries.size)
        assertFalse(evictedState.entries.any { it.id == "u-1" })
        assertTrue(evictedState.entries.any { it.content == "偏好中文" })

        // 160 pinned entries are hard-protected and still return "full".
        val fullPinned = MemoryState(
            entries = (1..MemoryRules.MAX_ENTRIES).map { i ->
                MemoryEntry(id = "p-$i", content = "memory $i", pinned = true)
            },
        )
        assertSame(fullPinned, MemoryRules.saveFromTool(fullPinned, request, fullPinned.entries).first)
        assertEquals("full", MemoryRules.saveFromTool(fullPinned, request, fullPinned.entries).second.status)
        assertEquals("existing", MemoryRules.saveFromTool(fullPinned, request.copy(content = "memory 1"), fullPinned.entries).second.status)
    }

    @Test fun `topic match outranks content match and pinned memories stay in core slots`() {
        val pinnedOld = MemoryEntry(id = "pin", topic = "称呼", content = "叫我阿明", updatedAt = 1, pinned = true)
        val topicMatch = MemoryEntry(id = "topic", topic = "技术栈", content = "Kotlin 和 Compose", updatedAt = 2)
        val contentStop = MemoryEntry(id = "stop", topic = "日常", content = "我的计划是下周去爬山", updatedAt = 100)
        val fillers = (1..40).map { MemoryEntry(id = "f$it", topic = "目标$it", content = "临时任务 $it " + "字".repeat(120), updatedAt = 200L + it, category = "goal") }
        val selected = MemorySelection.selectedEntries(listOf(pinnedOld, topicMatch, contentStop) + fillers, "我的技术栈是什么")
        assertEquals("pin", selected[0].id)
        assertEquals("topic", selected[1].id)
        assertTrue(selected.indexOfFirst { it.id == "topic" } < selected.indexOfFirst { it.id == "stop" }.let { if (it < 0) Int.MAX_VALUE else it })
    }

    @Test fun `core profile and preference entries reserve slots over transient goals when overflowing`() {
        val profile = MemoryEntry(id = "p1", topic = "身份", content = "安卓工程师", updatedAt = 5, category = "profile")
        val goals = (1..50).map { MemoryEntry(id = "g$it", topic = "目标$it", content = "阶段目标 $it " + "长".repeat(150), updatedAt = 100L + it, category = "goal") }
        val selected = MemorySelection.selectedEntries(listOf(profile) + goals, "你好")
        assertTrue(selected.any { it.id == "p1" })
    }

    @Test fun `evidence grounding normalizes punctuation and allows short confirmation from previous user turn`() {
        assertNull(MemoryRules.requestRejection("我长期偏好：中文，谢谢！", "偏好中文", "长期偏好: 中文, 谢谢!", "preference"))
        assertNull(MemoryRules.requestRejection("是的，记住吧", "下个月搬去上海", "下个月搬去上海", "profile", previousUserText = "我下个月搬去上海长期工作"))
        assertNotNull(
            MemoryRules.requestRejection(
                "这是一段很长的新任务消息，超过了短确认字数上限，不应该去引用上一轮内容",
                "下个月搬去上海",
                "下个月搬去上海",
                "profile",
                previousUserText = "我下个月搬去上海长期工作",
            ),
        )
    }

}
