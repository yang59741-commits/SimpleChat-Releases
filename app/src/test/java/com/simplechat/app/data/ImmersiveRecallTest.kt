package com.simplechat.app.data

import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemorySelection
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryToolContract
import com.simplechat.app.memory.MemoryToolResponses
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.net.HistoryToolRunner
import com.simplechat.app.ui.chat.ImmersiveRoleplayPrompt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImmersiveRecallTest {
    @Test
    fun allImmersiveSourcesDistinguishAccountsResponsesAndFiction() {
        val entry = MemoryEntry(content = "用户曾说起一次旅行。")
        fun instruction(raw: String) = Json.parseToJsonElement(raw).jsonObject.getValue("instruction").jsonPrimitive.content
        val guidance = listOf(
            ImmersiveRoleplayPrompt.SYSTEM_INSTRUCTION,
            MemorySelection.contextWithSources(listOf(entry), "旅行", immersive = true).text,
            MemoryToolContract.buildPolicy(false, MemoryWriteMode.AUTO, true),
            MemoryToolContract.buildPolicy(false, MemoryWriteMode.HYBRID, true),
            MemoryToolContract.buildPolicy(true, MemoryWriteMode.READ_ONLY, true),
            instruction(MemoryToolResponses(null, { 0L }, false, true).readResponse(
                MemoryState(entries = listOf(entry)), listOf(entry), false, null, null, false,
            )),
            HistoryToolRunner({ "{}" }, null, immersive = true).policy(),
            instruction(ConversationLookup.fullOverviewJson(emptyList(), "", immersive = true)),
            instruction(ConversationLookup.evidenceJson(null, emptyList(), emptyList(), immersive = true)),
            instruction(ConversationLookup.evidenceJson(null, emptyList(), emptyList(), view = "digest", immersive = true)),
        )
        for (text in guidance) {
            for (distinction in listOf("用户讲述", "助手回应", "共同聊天", "虚构剧情", "推测", "不能据此编造共同经历")) {
                assertTrue("Missing $distinction in $text", distinction in text)
            }
            assertFalse("作为共同经历自然融入" in text)
        }
        assertFalse(IMMERSIVE_RECALL_RULE in MemoryToolContract.buildPolicy(false, MemoryWriteMode.HYBRID, false))
        assertFalse(IMMERSIVE_RECALL_RULE in HistoryToolRunner({ "{}" }, null).policy())
    }
}
