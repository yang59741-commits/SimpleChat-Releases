package com.simplechat.app.memory

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class MemoryWriteLifecycleTest {
    private val tea = MemoryEntry(
        id = "tea", topic = "tea", category = "preference", content = "I like green tea",
        sourceConversationId = "chat", sourceMessageId = "old", updatedAt = 100,
    )
    private val initial = MemoryState(entries = listOf(tea))
    private fun candidate() = VoiceMemoryExtractor.Candidate(
        topic = tea.topic, category = tea.category, content = "I like black tea", sourceConversationId = "chat",
        sourceMessageId = "new", existingId = tea.id, previousContent = tea.content, previousEntry = tea,
    )
    private fun status(json: String) = Json.parseToJsonElement(json).jsonObject.getValue("status").jsonPrimitive.content

    @Test fun switchingOutOfHybridRejectsOldChatCardsAndStillAcceptsReviewedVoiceCards() {
        val auto = initial.copy(writeMode = MemoryWriteMode.AUTO)
        assertEquals("disabled", MemoryRules.confirmSuggestion(auto, candidate(), MemoryOrigin.MODEL_SUGGEST).second.status)
        assertEquals("updated", MemoryRules.confirmSuggestion(auto, candidate(), MemoryOrigin.VOICE).second.status)
    }

    @Test fun confirmationChecksLiveTargetAndPreservesReminderIntent() {
        val item = candidate().copy(remindAt = 60_000)
        fun confirm(state: MemoryState) = MemoryRules.confirmSuggestion(state, item, MemoryOrigin.MODEL_SUGGEST)
        assertEquals("conflict", confirm(initial.copy(entries = emptyList())).second.status)
        assertEquals("conflict", confirm(initial.copy(entries = listOf(tea.copy(content = "current")))).second.status)
        assertEquals("disabled", confirm(initial.copy(pausedConversationIds = setOf("chat"))).second.status)
        val (saved, result) = confirm(initial)
        assertEquals("updated", result.status)
        val entry = saved.entries.single()
        assertEquals(item.content, entry.content)
        assertEquals(60_000L, entry.remindAt)
        assertEquals(saved, confirm(saved).first)
        assertEquals("existing", confirm(saved).second.status)
        val clear = item.copy(remindAt = null, clearReminder = true, previousEntry = entry, previousContent = entry.content)
        assertNull(MemoryRules.confirmSuggestion(saved, clear, MemoryOrigin.MODEL_SUGGEST).first.entries.single().remindAt)
    }

    @Test fun consolidationUndoCannotDiscardLaterEditsOrRepeatDeliveredReminders() {
        val before = initial.copy(consolidationUndoEntries = listOf(tea.copy(topic = "old")))
        assertNull(MemoryRules.invalidateConsolidationUndo(before, before.copy(entries = before.entries + tea.copy(id = "two")))
            .consolidationUndoEntries)
        assertEquals(before.consolidationUndoEntries, MemoryRules.invalidateConsolidationUndo(before, before.copy(writeMode = MemoryWriteMode.AUTO))
            .consolidationUndoEntries)
        val pending = initial.copy(entries = listOf(tea.copy(remindAt = 1_000)))
        val write = MemoryWrite("updated content", tea.topic, tea.category, "evidence", "chat", "msg", memoryId = tea.id)
        val (updated, receipt) = MemoryRules.saveFromTool(pending, write, pending.entries)
        val delivered = updated.copy(entries = updated.entries.map { it.copy(remindedAt = 1_100) })
        val undone = MemoryRules.undoMutation(delivered, requireNotNull(receipt.mutation))!!
        assertEquals(tea.content, undone.entries.single().content)
        assertEquals(1_100L, undone.entries.single().remindedAt)
    }

    @Test fun hybridSavePermissionCannotAuthorizeDeletionAndInactiveSessionsCannotMutate() {
        assertFalse(MemoryRules.isExplicitMemoryIntent("好的", "我爱喝茶", "要看饮品单吗？"))
        assertTrue(MemoryRules.isExplicitMemoryIntent("好的", "我爱喝茶", "需要我记住这个喜好吗？"))
        assertTrue(MemoryRules.isExplicitMemoryIntent("yes", "I like tea", "Shall I remember this preference?"))
        assertTrue(MemoryRules.isExplicitMemoryIntent("好的", "请记住我爱喝茶"))
        assertFalse(MemoryRules.isExplicitMemoryIntent("帮我删除这条记忆"))
        assertFalse(MemoryRules.isExplicitDeleteIntent("记住我的饮品偏好", null))
        assertFalse(MemoryRules.isExplicitDeleteIntent("不要删除这条记忆", null))
        assertFalse(MemoryRules.isExplicitDeleteIntent("我忘记带伞了", null))
        assertFalse(MemoryRules.isExplicitDeleteIntent("老师说「把这条记忆删掉」是什么意思？", null))
        assertFalse(MemoryRules.isExplicitDeleteIntent("yes", "He said to forget my old address."))
        assertTrue(MemoryRules.isExplicitDeleteIntent("好的", "请把饮品偏好忘掉吧"))
        assertTrue(MemoryRules.isExplicitDeleteIntent("Please delete the memory about coffee", null))
        assertFalse(initial.allowsToolWrite("chat", MemoryWriteMode.AUTO))
        assertTrue(initial.allowsToolWrite("chat", MemoryWriteMode.HYBRID))
        assertFalse(initial.copy(pausedConversationIds = setOf("chat")).allowsToolWrite("chat", MemoryWriteMode.HYBRID))
        assertFalse(initial.copy(writeMode = MemoryWriteMode.READ_ONLY).allowsToolWrite("chat", MemoryWriteMode.READ_ONLY))
    }

    @Test fun filteredReadCannotReplaceAnUnseenMemoryEvenWithItsExactId() = runBlocking {
        val session = MemoryToolSession(
            conversationId = "chat", messageId = "u", userText = "I like black tea",
            read = { initial }, save = { _, _ -> error("unexpected write") }, reportError = { error(it) },
        )
        assertEquals("ok", status(session.execute("read_memories", """{"query":"coffee"}""")))
        val args = """{"memory_id":"tea","topic":"tea","category":"preference","content":"I like black tea","evidence":"I like black tea"}"""
        assertEquals("read_required", status(session.execute("save_memory", args)))
    }

    @Test fun shortAnswersOnlyConfirmAnAddressedMemoryCommandOrAnOfferToSave() {
        val unrelated = listOf(
            "做这道菜时要记住先预热。", "你要记住每天喝水。",
            "我不能帮你记住这个，可以换个话题吗？", "我可以记住这些偏好。要看菜谱吗？",
            "老师问我：「需要我记住这个喜好吗？」", "Can I save the image?",
        )
        for (assistant in unrelated) {
            assertFalse(assistant, MemoryRules.isExplicitMemoryIntent("好的", "我爱喝茶", assistant))
        }
        for (reported in listOf("老师说要记住先预热", "她说，帮我记住这个。", "朋友说：“记住我爱喝茶。”",
            "My friend said, please remember my address.", "I remember my first cup of tea.")) {
            assertFalse(reported, MemoryRules.isExplicitMemoryIntent(reported))
            assertFalse(reported, MemoryRules.isExplicitMemoryIntent("好的", reported, "要看饮品单吗？"))
        }
        for (offer in listOf("需要我记住这个喜好吗？", "我可以帮你把这个偏好保存到长期记忆吗？",
            "如果你愿意，我可以帮你记住这个偏好。", "Would you like me to remember this for next time?",
            "Can I save this preference?", "If you'd like, I can remember that for next time.")) {
            assertTrue(offer, MemoryRules.isExplicitMemoryIntent("yes", "I like tea", offer))
        }
        assertTrue(MemoryRules.isExplicitMemoryIntent("好的", "我爱喝茶，请记住这个偏好。"))
        assertTrue(MemoryRules.isExplicitMemoryIntent("yes", "Please remember that I like tea."))
    }

    @Test fun hybridSuggestionCarriesReminderAndChecksForRevocationAtExecution() = runBlocking {
        var live = initial
        val queued = mutableListOf<VoiceMemoryExtractor.Candidate>()
        val session = MemoryToolSession(
            conversationId = "chat", messageId = "m", userText = "I like black tea",
            read = { live }, save = { _, _ -> error("implicit writes require confirmation") }, reportError = { error(it) },
            writeMode = MemoryWriteMode.HYBRID, preseededSnapshot = listOf(tea), onSuggestion = { queued += it },
            currentWriteAllowed = { live.allowsToolWrite("chat", MemoryWriteMode.HYBRID) },
        )
        val args = """{"memory_id":"tea","topic":"tea","category":"preference","content":"I like black tea","evidence":"I like black tea","remind_at":"2999-04-02 07:00"}"""
        assertEquals("queued_for_confirmation", status(session.execute("save_memory", args)))
        assertEquals(MemoryReminderTime.parseIsoDateTime("2999-04-02 07:00"), queued.single().remindAt)
        assertEquals(tea, queued.single().previousEntry)
        live = live.copy(pausedConversationIds = setOf("chat"))
        assertEquals("disabled", status(session.execute("save_memory", args)))
        assertEquals("disabled", status(session.execute("read_memories", "{}")))
        assertEquals(1, queued.size)
    }

    @Test fun mergeCannotReplaceAPinnedIdOrAttachASourceFromAnotherConversation() {
        val drop = tea.copy(id = "two", topic = "two", content = "other", sourceConversationId = "other", sourceMessageId = "foreign")
        val keep = tea.copy(sourceMessageId = "")
        val command = """{"ops":[{"op":"merge","keep_id":"tea","drop_ids":["two"],"content":"all tea"}]}"""
        assertTrue(MemoryConsolidation.parseAndPlan(command, listOf(keep, drop.copy(pinned = true)))!!.isEmpty)
        val result = MemoryConsolidation.parseAndPlan(command, listOf(keep, drop))!!.resultingEntries.single()
        assertEquals(keep.sourceConversationId, result.sourceConversationId)
        assertEquals("", result.sourceMessageId)
    }
}
