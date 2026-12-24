package com.simplechat.app.ui.chat

import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.MessageEntity
import com.simplechat.app.media.ImageComposerDraft
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioBackNavigationTest {

    private fun conversation(id: String, imageChat: Boolean?): ConversationEntity = ConversationEntity(
        id = id,
        title = "Chat $id",
        mode = "CREATIVE",
        provider = "DEEPSEEK",
        model = "deepseek-chat",
        createdAt = 1_000L,
        updatedAt = 2_000L,
        imageChat = imageChat,
    )

    // ── Studio exit & attach decision helpers ─────────────

    @Test
    fun `resolveStudioConversationIsImageChat returns false for empty or null conversation id`() {
        val conversations = listOf(conversation("img-1", imageChat = true))
        assertFalse(resolveStudioConversationIsImageChat(trackedImageChat = false, currentConversationId = null, conversations = conversations))
        assertFalse(resolveStudioConversationIsImageChat(trackedImageChat = true, currentConversationId = null, conversations = conversations))
        assertFalse(resolveStudioConversationIsImageChat(trackedImageChat = true, currentConversationId = "", conversations = conversations))
    }

    @Test
    fun `resolveStudioConversationIsImageChat honors immediate tracker state before Room list updates`() {
        val staleList = listOf(conversation("img-new", imageChat = null))
        assertTrue(resolveStudioConversationIsImageChat(trackedImageChat = true, currentConversationId = "img-new", conversations = emptyList()))
        assertTrue(resolveStudioConversationIsImageChat(trackedImageChat = true, currentConversationId = "img-new", conversations = staleList))
    }

    @Test
    fun `resolveStudioConversationIsImageChat falls back to conversations list when tracker is false`() {
        val conversations = listOf(
            conversation("text-1", imageChat = false),
            conversation("img-1", imageChat = true),
            conversation("legacy-1", imageChat = null),
        )
        assertTrue(resolveStudioConversationIsImageChat(trackedImageChat = false, currentConversationId = "img-1", conversations = conversations))
        assertFalse(resolveStudioConversationIsImageChat(trackedImageChat = false, currentConversationId = "text-1", conversations = conversations))
        assertFalse(resolveStudioConversationIsImageChat(trackedImageChat = false, currentConversationId = "legacy-1", conversations = conversations))
    }

    @Test
    fun `studioCloseAction starts a fresh chat only for image chats`() {
        assertEquals(StudioCloseAction.START_NEW_CHAT, studioCloseAction(isImageChat = true))
        assertEquals(StudioCloseAction.KEEP_CURRENT_CHAT, studioCloseAction(isImageChat = false))
    }

    @Test
    fun `studioAttachImageAction routes image chats into a new chat and preserves regular or empty chats`() {
        assertEquals(StudioAttachImageAction.ATTACH_TO_NEW_CHAT, studioAttachImageAction(isImageChat = true))
        assertEquals(StudioAttachImageAction.ATTACH_TO_CURRENT_CHAT, studioAttachImageAction(isImageChat = false))
    }

    @Test
    fun `shouldResetImageChatOnStudioExit guards tab transition, pending navigation, and explicit opens`() {
        assertTrue(
            shouldResetImageChatOnStudioExit(
                leavingImageStudio = true,
                isImageChat = true,
                hasPendingNavigation = false,
                willOpenExplicitConversation = false,
            ),
        )
        assertFalse(
            shouldResetImageChatOnStudioExit(
                leavingImageStudio = false,
                isImageChat = true,
                hasPendingNavigation = false,
            ),
        )
        assertFalse(
            shouldResetImageChatOnStudioExit(
                leavingImageStudio = true,
                isImageChat = false,
                hasPendingNavigation = false,
            ),
        )
        assertFalse(
            shouldResetImageChatOnStudioExit(
                leavingImageStudio = true,
                isImageChat = true,
                hasPendingNavigation = true,
            ),
        )
        assertFalse(
            shouldResetImageChatOnStudioExit(
                leavingImageStudio = true,
                isImageChat = true,
                hasPendingNavigation = false,
                willOpenExplicitConversation = true,
            ),
        )
    }

    @Test
    fun `leaving during first submission schedules a reset unless another destination takes priority`() {
        fun reset(pending: Boolean = false, explicit: Boolean = false) = shouldResetImageChatOnStudioExit(
            leavingImageStudio = true,
            isImageChat = false,
            startingStudioConversation = true,
            hasPendingNavigation = pending,
            willOpenExplicitConversation = explicit,
        )
        assertTrue(reset())
        assertFalse(reset(pending = true))
        assertFalse(reset(explicit = true))
    }

    @Test
    fun `an old image callback cannot target a replacement draft or another conversation`() {
        val drafts = ChatImageDrafts()
        val first = ImageComposerDraft()
        drafts.imageDrafts[""] = first
        assertTrue(drafts.isCurrent("", first, null))
        val replacement = ImageComposerDraft()
        drafts.imageDrafts[""] = replacement
        assertFalse(drafts.isCurrent("", first, null))

        drafts.imageDrafts.remove("")
        drafts.imageDrafts["created"] = replacement
        assertFalse(drafts.isCurrent("", replacement, "created"))
        assertTrue(drafts.isCurrent("created", replacement, "created"))
        assertFalse(drafts.isCurrent("created", replacement, "other"))
    }

    // ── CurrentImageChatTracker state transitions ─────────

    @Test
    fun `tracker handles opening image chat, regular chat, legacy chat, and starting new chat`() {
        val tracker = CurrentImageChatTracker()
        assertNull(tracker.currentConversationId)
        assertFalse(tracker.isImageChat)

        tracker.select("img-1", imageChat = true)
        assertEquals("img-1", tracker.currentConversationId)
        assertTrue(tracker.isImageChat)

        tracker.select("text-1", imageChat = false)
        assertEquals("text-1", tracker.currentConversationId)
        assertFalse(tracker.isImageChat)

        tracker.select("legacy-1", imageChat = null)
        assertEquals("legacy-1", tracker.currentConversationId)
        assertFalse(tracker.isImageChat)

        tracker.select("img-2", imageChat = true)
        assertTrue(tracker.isImageChat)

        tracker.startNew()
        assertNull(tracker.currentConversationId)
        assertFalse(tracker.isImageChat)
    }

    @Test
    fun `stale pre-classification Room snapshot does not clear optimistic image chat mark`() {
        val tracker = CurrentImageChatTracker()

        // 1. User creates a new conversation from Studio and submits the first image prompt.
        tracker.materialize("img-fresh")
        assertEquals("img-fresh", tracker.currentConversationId)
        assertFalse(tracker.isImageChat)

        // 2. appendUserMessage(..., fromImagePanel = true) succeeds and marks the conversation immediately.
        tracker.markImageChat("img-fresh")
        assertTrue(tracker.isImageChat)

        // 3. Stale first Room emission (queried before classifyFirstMessage committed) arrives with imageChat = null.
        tracker.onObserved("img-fresh", conversation("img-fresh", imageChat = null))
        assertTrue(tracker.isImageChat)

        // 4. Subsequent Room emission confirms imageChat = true.
        tracker.onObserved("img-fresh", conversation("img-fresh", imageChat = true))
        assertTrue(tracker.isImageChat)
    }

    @Test
    fun `tracker ignores stale mark and observer events for non-current conversations`() {
        val tracker = CurrentImageChatTracker()
        tracker.select("text-1", imageChat = false)

        tracker.markImageChat("img-other")
        assertFalse(tracker.isImageChat)

        tracker.onObserved("img-other", conversation("img-other", imageChat = true))
        assertFalse(tracker.isImageChat)

        tracker.startNew()
        tracker.markImageChat("img-other")
        tracker.onObserved("img-other", conversation("img-other", imageChat = true))
        assertNull(tracker.currentConversationId)
        assertFalse(tracker.isImageChat)
    }

    @Test
    fun `tracker resets when active conversation is deleted or reclassified, and updates on legacy sync`() {
        val tracker = CurrentImageChatTracker()

        // Legacy unclassified conversation later classified by ChatImageSync.
        tracker.select("legacy-img", imageChat = null)
        assertFalse(tracker.isImageChat)
        tracker.onObserved("legacy-img", conversation("legacy-img", imageChat = true))
        assertTrue(tracker.isImageChat)

        // Active conversation deleted while open.
        tracker.onObserved("legacy-img", null)
        assertFalse(tracker.isImageChat)

        // Deleted painting chat replaced by materializeDraft for a brand-new conversation.
        tracker.select("img-deleted", imageChat = true)
        assertTrue(tracker.isImageChat)
        tracker.materialize("fresh-after-delete")
        assertEquals("fresh-after-delete", tracker.currentConversationId)
        assertFalse(tracker.isImageChat)

        // Definitive false from DB overrides optimistic mark.
        tracker.markImageChat("fresh-after-delete")
        assertTrue(tracker.isImageChat)
        tracker.onObserved("fresh-after-delete", conversation("fresh-after-delete", imageChat = false))
        assertFalse(tracker.isImageChat)
    }

    @Test
    fun `user journey from regular chat to new Studio session and back lands on a fresh chat`() {
        val tracker = CurrentImageChatTracker()

        // Start in an existing regular text chat.
        tracker.select("text-1", imageChat = false)
        assertEquals(StudioCloseAction.KEEP_CURRENT_CHAT, studioCloseAction(tracker.isImageChat))

        // Inside Studio, tap '+' to start a fresh Studio session and draw an image.
        tracker.startNew()
        tracker.materialize("img-from-plus")
        tracker.markImageChat("img-from-plus")
        assertTrue(tracker.isImageChat)

        // Tapping Back while image is running or finished must start a new Chat.
        assertEquals(StudioCloseAction.START_NEW_CHAT, studioCloseAction(tracker.isImageChat))
        tracker.startNew()
        assertNull(tracker.currentConversationId)
        assertFalse(tracker.isImageChat)
    }

    // ── ChatImageController first-message classification ──

    @Test
    fun `shouldMarkGeneratedConversationAsImageChat marks brand-new root turn without DB roundtrip`() = runBlocking {
        var queriedDb = false
        val result = shouldMarkGeneratedConversationAsImageChat(
            userParentId = MessageEntity.ROOT_PARENT,
            sourceConversationId = null,
            conversationImageChat = {
                queriedDb = true
                false
            },
        )
        assertTrue(result)
        assertFalse(queriedDb)
    }

    @Test
    fun `shouldMarkGeneratedConversationAsImageChat ignores non-root follow-up turns without DB roundtrip`() = runBlocking {
        var queriedDb = false
        val result = shouldMarkGeneratedConversationAsImageChat(
            userParentId = "parent-msg-1",
            sourceConversationId = "text-1",
            conversationImageChat = {
                queriedDb = true
                true
            },
        )
        assertFalse(result)
        assertFalse(queriedDb)
    }

    @Test
    fun `shouldMarkGeneratedConversationAsImageChat verifies DB classification for pre-existing empty conversation`() = runBlocking {
        assertTrue(
            shouldMarkGeneratedConversationAsImageChat(
                userParentId = MessageEntity.ROOT_PARENT,
                sourceConversationId = "previously-failed-studio-conv",
                conversationImageChat = { true },
            ),
        )
        assertFalse(
            shouldMarkGeneratedConversationAsImageChat(
                userParentId = MessageEntity.ROOT_PARENT,
                sourceConversationId = "emptied-regular-chat",
                conversationImageChat = { false },
            ),
        )
        assertFalse(
            shouldMarkGeneratedConversationAsImageChat(
                userParentId = MessageEntity.ROOT_PARENT,
                sourceConversationId = "unclassified-conv",
                conversationImageChat = { null },
            ),
        )
    }
}
