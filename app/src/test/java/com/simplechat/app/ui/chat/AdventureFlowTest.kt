package com.simplechat.app.ui.chat

import com.simplechat.app.adventure.AdventureCatalog
import com.simplechat.app.adventure.AdventureStore
import com.simplechat.app.db.ConversationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdventureFlowTest {
    @get:Rule val folder = TemporaryFolder()
    private val story = requireNotNull(AdventureCatalog.builtInById("builtin_zombie_normal"))
    private val opening = UiMessage("opening-message", MessageRole.ASSISTANT, "“小声一点。”")
    private val choice = UiMessage("choice", MessageRole.USER, "[NODE:ending_hidden]")
    private val ending = UiMessage("end", MessageRole.ASSISTANT, "“到家了！”\n[NODE:ending_a]\n【奇遇结束】")

    @Test
    fun interruptedOrEmptyRepliesDoNotAdvanceTheStoryEvenWithAnEndingTag() {
        assertTrue(ending.canAdvanceAdventure())
        for (reply in listOf(
            ending.copy(status = MessageStatus.STOPPED),
            ending.copy(status = MessageStatus.ERROR),
            ending.copy(status = MessageStatus.STREAMING),
            ending.copy(stopReason = "length"),
            ending.copy(stopReason = "max_tokens"),
            ending.copy(content = "[NODE:ending_a]\n【奇遇结束】"),
        )) {
            assertFalse(reply.canAdvanceAdventure())
            val visits = replayAdventure(story, listOf(opening, choice, reply)).visitsFor(completed = true)
            assertEquals(listOf("opening"), visits.map { it.nodeId })
        }
    }

    @Test
    fun recoversOnlyCompletedAssistantAnchorsOnTheSelectedPath() {
        val branch = UiMessage("fork", MessageRole.ASSISTANT, "“走这边。”\n[NODE:branch_a]")
        val path = listOf(opening, choice, branch, choice.copy(id = "again"), ending)
        val visits = replayAdventure(story, path).visitsFor(completed = true)
        assertEquals(listOf("opening", "explore", "branch_a", "ending_a"), visits.map { it.nodeId })
        assertEquals(listOf("opening-message", "fork", "fork", "end"), visits.map { it.anchorMessageId })
        assertEquals(visits.dropLast(1), replayAdventure(story, path).visitsFor(completed = false))
    }

    @Test fun onlyAnUnambiguousEndingOnACompletedPathUnlocks() {
        val previous = setOf("opening", "explore", "branch_a", "core_event")
        val quoted = ending.copy(content = "“[NODE:ending_hidden]是什么意思？”")
        val markerOnly = ending.copy(content = "“听，外面有声音。”\n[NODE:ending_hidden]")
        for (message in listOf(quoted, markerOnly)) {
            val step = resolveAdventureStep(story, message, 4, previous)
            assertFalse(step.finished)
            assertNull(step.ending)
        }
        val ambiguous = ending.copy(content = "回来啦\n[NODE:ending_a]\n[NODE:ending_b]\n【奇遇结束】")
        assertNull(resolveAdventureStep(story, ambiguous, 14, previous).ending)
        val early = resolveAdventureStep(story, ending, 1, setOf("opening"))
        assertTrue(early.finished)
        assertNull(early.ending)
        assertEquals("ending_a", resolveAdventureStep(story, ending, 12, previous).ending?.id)
        val capped = resolveAdventureStep(story, quoted, story.turns, previous)
        assertTrue(capped.finished)
        assertNull(capped.ending)
    }

    @Test fun interruptionsAndControlOnlyMessagesDoNotSpendExtraRounds() {
        val path = listOf(opening, choice, ending.copy(status = MessageStatus.ERROR),
            choice, ending.copy(status = MessageStatus.STOPPED), choice, ending.copy(stopReason = "length"),
            choice, ending.copy(content = "[NODE:ending_hidden]"), choice)
        assertEquals(0, completedAdventureTurns(path))
        assertNull(replayAdventure(story, path).terminalReply)
        assertEquals(1, completedAdventureTurns(path + ending))
    }

    @Test fun legacyCloudTrainResumesAndEndsWithoutInventingAnEndingNode() {
        val store = AdventureStore(folder.newFolder())
        val row = ConversationEntity("old", "云端城堡的最后一班列车", "ROLEPLAY", "test", "test",
            createdAt = 1L, updatedAt = 3L, fictionalChat = true, adventureState = "active")
        val book = store.storyForConversation(row.id, row.title)
        assertEquals(AdventureCatalog.legacyCloudStory(), book)
        store.repairAdventureProgress(row, book, replayAdventure(book, listOf(opening)))
        val progress = store.progressFor(book.id)
        assertEquals(row.id, progress.activeConversationId)
        assertEquals(opening.id, progress.visitsFor(row.id).single().anchorMessageId)

        val last = ending.copy(content = "我们回到了便利店。\n【奇遇结束】", createdAt = 5L)
        val replay = replayAdventure(book, listOf(opening, choice.copy(content = "回家吧。"), last))
        assertEquals(last, replay.pendingEnding(row, progress.visitsFor(row.id)))
        store.repairAdventureProgress(row.copy(adventureState = "ended", adventureEndedAt = 5L), book, replay)
        val restored = store.progressFor(book.id)
        assertNull(restored.activeConversationId)
        assertEquals(row.id, restored.latestConversationId)
        assertTrue(restored.unlockedEndingIds.isEmpty())
        assertNull(store.endingIdForConversation(row.id))
    }

    @Test fun partialShelfWriteIsRepairedEvenWithAnOpeningAndAnotherRun() {
        val store = AdventureStore(folder.newFolder())
        store.registerNewRun(story, "original", opening.id, 2L)
        val branch = opening.copy(id = "branch", content = "出发。\n[NODE:branch_a]", createdAt = 3L)
        val path = listOf(opening, choice, branch, choice.copy(id = "again"), ending)
        val replay = replayAdventure(story, path)
        assertEquals(ending.id, replay.terminalReply?.id)
        val row = ConversationEntity("original", story.title, "ROLEPLAY", "test", "test",
            createdAt = 1L, updatedAt = 5L, fictionalChat = true, adventureState = "ended", adventureEndedAt = 5L)
        store.registerNewRun(story, "later", "other", 7L)
        store.repairAdventureProgress(row, story, replay)
        val saved = store.read()
        val progress = store.progressFor(story.id)
        assertEquals("later", progress.activeConversationId)
        assertEquals("ending_a", store.endingIdForConversation("original"))
        assertEquals(listOf("opening", "explore", "branch_a", "ending_a"),
            progress.visitsFor("original").map { it.nodeId })
        store.repairAdventureProgress(row, story, replay)
        assertSame(saved, store.read())
    }

    @Test fun interruptedFinalReplyIsRecoveredButAnInheritedFinalSceneDoesNotEndANewBranch() {
        val tail = ending.copy(createdAt = 9L)
        val replay = replayAdventure(story, listOf(opening, choice, tail))
        val original = ConversationEntity("first", story.title, "ROLEPLAY", "test", "test",
            createdAt = 1L, updatedAt = 10L, fictionalChat = true, adventureState = "active")
        assertEquals(tail, replay.pendingEnding(original, emptyList()))
        assertNull(replay.pendingEnding(original.copy(adventureState = "returned"), emptyList()))
        assertNull(replay.pendingEnding(original.copy(id = "fork", createdAt = 10L), emptyList()))
        assertNull(replay.pendingEnding(original, replay.visits))
    }
}
