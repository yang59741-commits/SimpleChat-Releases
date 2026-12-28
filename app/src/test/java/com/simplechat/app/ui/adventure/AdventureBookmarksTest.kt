package com.simplechat.app.ui.adventure

import com.simplechat.app.adventure.AdventureBookProgress
import com.simplechat.app.adventure.AdventureBookStatus
import com.simplechat.app.db.ConversationEntity
import org.junit.Assert.*
import org.junit.Test

class AdventureBookmarksTest {
    private fun run(id: String, state: String, time: Long) = ConversationEntity(
        id, "书", "ROLEPLAY", "test", "test", createdAt = 1L, updatedAt = time,
        fictionalChat = true, adventureState = state, adventureEndedAt = time.takeIf { state != "active" },
    )

    @Test fun newestLiveRunSurvivesCompletionDeletionAndReverseImportOrder() {
        val old = run("a", "active", 10L)
        val recent = run("b", "active", 40L)
        val finished = run("c", "returned", 50L)
        val imported = AdventureBookProgress(
            storyId = "book", activeConversationId = null, latestConversationId = "c",
            conversationIds = listOf("c", "b", "a"), unlockedEndingIds = setOf("ending_a"),
        )
        val progress = imported.forShelf(listOf(old, recent, finished).associateBy { it.id }, mapOf("c" to "ending_a"))
        assertEquals("b", progress.activeConversationId)
        assertEquals("c", progress.latestConversationId)
        assertEquals(AdventureBookStatus.IN_PROGRESS, progress.status(true))
        val deleted = imported.forShelf(mapOf("a" to old), emptyMap())
        assertEquals("a", deleted.activeConversationId)
        assertNull(deleted.latestConversationId)
    }

    @Test fun earlyExitOffersReviewWithoutCompletionStamp() {
        val progress = AdventureBookProgress("story", activeConversationId = "a", conversationIds = listOf("a"))
            .forShelf(mapOf("a" to run("a", "ended", 12L)), emptyMap())
        assertNull(progress.activeConversationId)
        assertEquals("a", progress.latestConversationId)
        assertEquals(AdventureBookStatus.ARCHIVED, progress.status(false))
    }

    @Test fun viewEndingPrefersARealEndingOverALaterEarlyExit() {
        val rows = listOf(run("won", "returned", 12L), run("left", "ended", 18L)).associateBy { it.id }
        val progress = AdventureBookProgress("book", conversationIds = rows.keys.toList(), unlockedEndingIds = setOf("a"))
        assertEquals("won", progress.forShelf(rows, mapOf("won" to "a")).latestConversationId)
    }
}
