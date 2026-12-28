package com.simplechat.app.zine

import com.simplechat.app.adventure.AdventureNpc
import com.simplechat.app.db.MessageEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

class ZineAdventureTest {
    private val issue = ZineIssue(
        id = "2026-W51", vol = 5, monthGroup = "12", weekStartIso = "2026-12-14",
        weekEndIso = "2026-12-20", dateRange = "", postmarkPlace = "", postmarkDate = "",
        title = "", epigraph = "",
    )
    private val story = ZineAdventure("2026.12.18", "我选云桥", "走，我陪你")
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun message(id: String, parent: String, role: String, text: String) = MessageEntity(
        id = id, conversationId = "local-only", parentId = parent, variantIndex = 0, active = true,
        role = role, content = text, reasoning = "private", createdAt = 1L,
    )

    @Test fun extractsOnlyFinishedExchangeOnSelectedBranch() {
        val first = message("1", "", "assistant", "快听")
        val choice = message("2", "1", "user", "我选云桥 user@example.com")
        val reply = message("3", "2", "assistant", "<think>private</think>走，我陪你【奇遇结束】")
        val old = reply.copy(id = "old", active = false, content = "旧回答")
        val tail = message("4", "3", "user", "我改变主意了")
        val error = message("5", "4", "assistant", "失败").copy(status = "ERROR")
        val page = zineAdventure(60_000_000L, zone, listOf(first, choice, old, reply, tail, error))
        assertEquals(ZineAdventure("1970.01.02", "我选云桥 …", "走，我陪你", turns = 1, storyFragment = true), page)
        val cut = error.copy(content = "未完的场景", status = "DONE", stopReason = "length")
        assertEquals(page, zineAdventure(60_000_000L, zone, listOf(first, choice, old, reply, tail, cut)))
        assertNull(zineAdventure(0, zone, listOf(first.copy(content = "【奇遇结束】"))))
        assertNull(zineAdventure(0, zone, listOf(first.copy(excluded = true))))
        assertEquals("", zineAdventure(0, zone, listOf(first, choice.copy(excluded = true), reply))?.userLine)
        assertEquals("", zineAdventure(0, zone, listOf(first))?.userLine)
    }

    @Test fun yiHuiTicketKeepsTheRealDialogueAndLeavesOutUnchosenSuggestions() {
        val user = message("1", "", "user", "还记得我吗？")
        val reply = message("2", "1", "assistant",
            "旁白：那句“明天见”在我耳边响起。\n荟：可以再说一次吗？\n【伊选：别走。】\n[NODE:to_cafe]")
        val page = zineAdventure(0, zone, listOf(user, reply), yiHui = true)
        assertEquals("还记得我吗？", page?.userLine)
        assertEquals("“可以再说一次吗？”", page?.companionLine)
        assertEquals(false, page?.storyFragment)
    }

    @Test fun usesOnlyTheCompanionsWordsWhenTheySpeakAlongsideNpcs() {
        val cast = listOf(AdventureNpc("苏姐", "鉴定师"), AdventureNpc("小川", "买家"))
        val user = message("1", "", "user", "等一下。")
        val reply = message("2", "1", "assistant", "风停了。\n苏姐说道：“别动。”小川：“好。”\n“等你。”")
        val next = message("3", "2", "user", "走吧。")
        val npc = message("4", "3", "assistant", "苏姐说：“慢点。”")
        val page = zineAdventure(0, zone, listOf(user, reply, next, npc), npcs = cast)
        assertEquals("等一下。", page?.userLine)
        assertEquals("“等你。”", page?.companionLine)
        assertEquals(false, page?.storyFragment)
    }

    @Test fun keepsNpcOnlyStoryWithItsOwnSpeakerAndFragmentHeading() {
        val cast = listOf(AdventureNpc("苏姐", "鉴定师"))
        val npc = message("1", "", "assistant", "苏姐说道：“别动。”\n[NODE:core]")
        val page = zineAdventure(0, zone, listOf(npc), npcs = cast)
        assertEquals("苏姐：“别动。”", page?.companionLine)
        assertEquals(true, page?.storyFragment)
        val old = Json.decodeFromString(ZineAdventure.serializer(),
            """{"date":"2026.12.18","userLine":"我选云桥","companionLine":"走，我陪你"}""")
        assertEquals(story, old)
    }

    @Test fun oldIssueWithoutStoryOrVoiceEndsAfterMemoriesEvenWithCostSnapshot() {
        val old = issue.copy(weeklyCost = ZineWeeklyCost(turnCount = 8))
        val encoded = Json.encodeToString(ZineIssue.serializer(), old)
        assertFalse(encoded.contains("adventure"))
        val restored = Json.decodeFromString(ZineIssue.serializer(), encoded)
        assertEquals(listOf(ZineReaderPage.COVER, ZineReaderPage.STAMPS, ZineReaderPage.MEMORIES,
            ZineReaderPage.LETTER), restored.readerPages())
        val newIssue = restored.copy(adventure = story)
        val newJson = Json.encodeToString(ZineIssue.serializer(), newIssue)
        assertEquals(story, Json.decodeFromString(ZineIssue.serializer(), newJson).adventure)
        assertEquals(ZineReaderPage.ADVENTURE, newIssue.readerPages()[3])
    }

    @Test fun notesAndVoiceShareOnePageBeforeStoryAndLetter() {
        val note = ZineStickyNoteItem("id", "晒被子", done = true)
        val notes = issue.copy(adventure = story, stickyBoard = ZineStickyBoard(notes = listOf(note)))
        assertEquals(ZineReaderPage.NOTES, notes.readerPages()[3])
        val both = notes.copy(voiceClips = listOf(ZineVoiceClip("id", "晚安", "", "", "晚安")))
        assertEquals(listOf(ZineReaderPage.VOICE, ZineReaderPage.ADVENTURE, ZineReaderPage.LETTER),
            both.readerPages().drop(3))
    }
}
