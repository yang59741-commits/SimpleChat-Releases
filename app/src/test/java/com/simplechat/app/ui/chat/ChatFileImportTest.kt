package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentImport.DocumentImport
import com.simplechat.app.data.AttachmentImport.PdfRangeRequired
import com.simplechat.app.system.ExternalShareParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFileImportTest {
    private fun file(name: String) = Attachment(Attachment.Kind.ORIGINAL, name, "application/pdf", "JVBERi0=")

    @Test fun batchChecksExistingAndAcceptedFilesInOrderAndCommitsOnce() = runBlocking {
        val composer = ChatComposer("chat")
        val existing = listOf(file("old"))
        composer.pending.value = existing
        val progress = mutableListOf<Pair<Int, Int>>()
        val result = composer.importChatFiles(listOf("b", "bad", "a"), { _, _ -> null }) { name, selected, _ ->
            progress += requireNotNull(composer.fileImportProgress)
            assertEquals(existing, composer.pending.value)
            assertEquals(if (name == "b") existing else existing + file("b"), selected)
            if (name == "bad") Result.failure(IllegalArgumentException("broken"))
            else Result.success(DocumentImport(listOf(file(name)), if (name == "a") "warning" else null))
        }
        assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), progress)
        assertEquals(existing + file("b") + file("a"), composer.pending.value)
        assertEquals(mapOf(2 to "broken", 3 to "warning"), result?.notes)
        assertFalse(composer.importingOriginal)
    }

    @Test fun eachLongPdfGetsItsOwnRangeAndSkippingOneContinues() = runBlocking {
        val composer = ChatComposer("chat")
        val prompts = mutableListOf<String>()
        val result = composer.importChatFiles(listOf("a", "b", "c", "last"), { item, total ->
            assertTrue(composer.importingOriginal)
            assertEquals(200, total)
            prompts += item
            when (item) {
                "a" -> 5..6
                "b" -> null
                else -> 7..8
            }
        }) { name, _, pages ->
            if (name != "last" && pages == null) Result.failure(PdfRangeRequired(200))
            else Result.success(DocumentImport(listOf(file("$name:$pages"))))
        }
        assertEquals(listOf("a", "b", "c"), prompts)
        assertEquals(listOf("a:5..6", "c:7..8", "last:null"), composer.pending.value.map { it.name })
        assertEquals(3, result?.added)
    }

    @Test fun cancellingEditDiscardsEntireBatch() = runBlocking {
        val composer = ChatComposer("chat")
        composer.editing.value = UiMessage("m", MessageRole.USER, "previous")
        val result = composer.importChatFiles(listOf("a", "b"), { _, _ -> null }) { name, _, _ ->
            if (name == "b") composer.editing.value = null
            Result.success(DocumentImport(listOf(file(name))))
        }
        assertNull(result)
        assertTrue(composer.pending.value.isEmpty())
        assertFalse(composer.importingOriginal)
    }

    @Test fun cancellationPropagatesAndUnlocksDraft() = runBlocking {
        val composer = ChatComposer("chat")
        val failure = runCatching {
            composer.importChatFiles(listOf("a", "b"), { _, _ -> null }) { name, _, _ ->
                if (name == "b") Result.failure(CancellationException())
                else Result.success(DocumentImport(listOf(file(name))))
            }
        }
        assertTrue(failure.exceptionOrNull() is CancellationException)
        assertTrue(composer.pending.value.isEmpty())
        assertFalse(composer.importingOriginal)
    }

    @Test fun overflowIsReportedAndNeverRead() = runBlocking {
        val composer = ChatComposer("chat")
        val limit = ExternalShareParser.MAX_SHARED_STREAMS
        val result = composer.importChatFiles((1..limit + 1).toList(), { _, _ -> null }) { index, _, _ ->
            assertTrue(index <= limit)
            Result.success(DocumentImport(listOf(file(index.toString()))))
        }
        assertEquals(limit, result?.added)
        assertTrue(result?.truncated == true)
    }
}
