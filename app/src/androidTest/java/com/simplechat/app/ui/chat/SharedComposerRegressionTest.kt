package com.simplechat.app.ui.chat

import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ChatDraft
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.DraftEntity
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SharedComposerRegressionTest {
    @Test
    fun shareArrivingDuringRoomRestoreAppendsToThePersistedDraft() = withFixture { vm, repo ->
        val key = DraftEntity.NewConversation
        val original = "x".repeat(100_000) + "END "
        repo.saveDraft(key, original)
        assertEquals(original, repo.findDraft(key))
        val composer = vm.composerFor(key)
        assertFalse(composer.loaded)
        vm.insertSharedContent(composer, "shared paragraph", emptyList())

        val expected = original + "\n\nshared paragraph"
        await { repo.findDraft(key) == expected }
        assertEquals(expected, composer.input.value)
    }

    @Test
    fun insertingIntoALongOpenDraftPreservesItsEntireTailAndTheShare() = withFixture { vm, _ ->
        val composer = vm.composerFor(DraftEntity.NewConversation)
        await { composer.loaded }
        val draft = "x".repeat(100_001) + " end of original draft  "
        composer.input.value = draft
        vm.insertSharedContent(composer, "new content", emptyList())

        await { composer.input.value.endsWith("new content") }
        assertEquals(draft + "\n\nnew content", composer.input.value)
    }

    @Test
    fun sharingDuringAnEditKeepsBothAttachmentListsAndTheEditedTextSeparate() = withFixture { vm, repo ->
        val key = DraftEntity.NewConversation
        repo.saveDraft(key, "original unsent draft")
        val composer = vm.composerFor(key)
        await { composer.loaded }
        fun file(name: String) = Attachment(Attachment.Kind.TEXT, name, "text/plain", "fixture")
        val draftFile = file("draft.txt")
        val editFile = file("edit.txt")
        val sharedFile = file("shared.txt")
        val oldMessage = UiMessage("older", MessageRole.USER, "old content", listOf(editFile))
        composer.beforeEdit.value = composer.input.value
        composer.beforeEditAttachments.value = listOf(draftFile)
        composer.editing.value = oldMessage
        composer.input.value = "unsaved edits to the old message"
        composer.pending.value = listOf(editFile)

        vm.insertSharedContent(composer, "from outside", listOf(sharedFile))

        val expected = "original unsent draft\n\nfrom outside"
        await { repo.findDraft(key) == expected }
        assertEquals(expected, composer.beforeEdit.value)
        assertEquals(listOf(draftFile, sharedFile), composer.beforeEditAttachments.value)
        assertEquals(ChatDraft(expected, listOf(draftFile, sharedFile)), repo.draftStore.load(key))
        assertEquals(oldMessage, composer.editing.value)
        assertEquals("unsaved edits to the old message", composer.input.value)
        assertEquals(listOf(editFile), composer.pending.value)
    }

    @Test
    fun replyingToAReminderKeepsCurrentEditAndAppendsToTheNewChatDraft() = withFixture { vm, repo ->
        val id = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "fixture", title = "Fixture")
        repo.saveDraft(DraftEntity.NewConversation, "new conversation draft")
        vm.openConversation(id)
        await { vm.currentConversationId == id && !vm.switching }
        val old = vm.composerFor(id)
        await { old.loaded }
        val file = Attachment(Attachment.Kind.TEXT, "edit.txt", "text/plain", "fixture")
        val edited = UiMessage("old-message", MessageRole.USER, "stored text")
        old.editing.value = edited
        old.input.value = "unfinished edits"
        old.beforeEdit.value = "previous conversation draft"
        old.pending.value = listOf(file)

        vm.insertSharedContentIntoNewChat("reply to reminder", emptyList())

        val expected = "new conversation draft\n\nreply to reminder"
        await { repo.findDraft(DraftEntity.NewConversation) == expected }
        assertNull(vm.currentConversationId)
        assertEquals(expected, vm.composerFor(DraftEntity.NewConversation).input.value)
        assertEquals(edited, old.editing.value)
        assertEquals("unfinished edits", old.input.value)
        assertEquals("previous conversation draft", old.beforeEdit.value)
        assertEquals(listOf(file), old.pending.value)
    }

    @Test
    fun onlyAttachmentsSurviveTitleChangesTextSavesAndAColdComposer() = withFixture { vm, repo ->
        val key = DraftEntity.NewConversation
        val files = listOf(
            Attachment(Attachment.Kind.IMAGE, "test.png", "image/png", "AQID".repeat(530_000)),
            Attachment(Attachment.Kind.TEXT, "notes.txt", "text/plain", "中文🌱"),
        )
        repo.draftStore.save(key, "", files)
        repo.saveDraftTitle(key, "Temporary title")
        repo.saveDraftTitle(key, null)
        val composer = vm.composerFor(key)
        await { composer.loaded }
        assertEquals(files, composer.pending.value)
        composer.input.value = "new text"
        vm.flushComposer(composer)
        await { repo.findDraft(key) == "new text" }
        assertEquals(files, repo.draftStore.load(key).attachments)
        composer.input.value = ""
        composer.pending.value = emptyList()
        vm.flushComposer(composer)
        await { repo.draftCount() == 0 }
        assertEquals(ChatDraft(), repo.draftStore.load(key))
    }

    @Test
    fun movingThenDeletingAnAttachmentOnlyDraftUpdatesTheHistoryAndRemovesItsPayload() = withFixture { _, repo ->
        val key = DraftEntity.NewConversation
        val id = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "fixture", title = "Fixture")
        val file = Attachment(Attachment.Kind.TEXT, "notes.txt", data = "note")
        repo.draftStore.save(key, "", listOf(file))
        repo.draftStore.save(id, "", listOf(file), moveFrom = key)
        assertEquals(ChatDraft(), repo.draftStore.load(key))
        assertEquals(listOf(id), repo.observeDraftConversationIds().first())
        assertEquals(listOf(file), repo.draftStore.load(id).attachments)
        repo.deleteConversations(listOf(id))
        assertEquals(0, repo.draftCount())
        repo.saveDraft(id, "new")
        assertEquals(ChatDraft("new"), repo.draftStore.load(id))
    }

    private fun withFixture(check: suspend (ChatViewModel, ChatRepository) -> Unit) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
        val name = "shared-composer-${UUID.randomUUID()}.db"
        val db = AppDatabase.build(app, name)
        val repo = ChatRepository(db, app)
        try {
            withContext(Dispatchers.Main) {
                val container = app.container
                val vm = ChatViewModel(container.chatApi, container.settingsStore, repo, "fixture",
                    container.mediaConfigStore, container.memoryEngine, container.imageGenerationController,
                    container.medicationStore)
                try {
                    check(vm, repo)
                } finally {
                    vm.viewModelScope.coroutineContext.job.cancelAndJoin()
                }
            }
        } finally {
            db.close()
            app.deleteDatabase(name)
        }
    }

    private suspend fun await(condition: suspend () -> Boolean) = withTimeout(10_000) {
        while (!condition()) {
            // This test runs the ViewModel without a Compose window to dispatch snapshot changes.
            Snapshot.sendApplyNotifications()
            delay(16)
        }
    }
}
