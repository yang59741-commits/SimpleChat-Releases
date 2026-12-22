package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.OriginalFileImport
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ChatUploads
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.util.Base64
import kotlinx.coroutines.flow.toList
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import com.simplechat.app.net.TokenizerFamily
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ChatOriginalFilesTest {
    private val gateway = "https://example.test/v1"
    private val audio = Attachment(Attachment.Kind.ORIGINAL, "clip.mp3", "audio/mpeg", "SUQzBAA=")
    private val video = Attachment(Attachment.Kind.ORIGINAL, "film.mp4", "video/mp4", "AAAAGGZ0eXBpc29t")
    private val pdf = Attachment(Attachment.Kind.ORIGINAL, "paper.pdf", "application/pdf", "JVBERi0xLjc=")
    private val photo = Attachment(Attachment.Kind.IMAGE, "page.png", "image/png", "AQID")
    private val note = Attachment(Attachment.Kind.TEXT, "note.txt", data = "keep this note")
    private val family = TokenizerFamily.DEEPSEEK

    private fun user(files: List<Attachment>) = UiMessage("u", MessageRole.USER, "", model = null, attachments = files)

    private fun compatible(files: List<Attachment>) = buildOpenAiRequestMessages(
        thinkingEnabled = false, turnContext = null, system = "", summary = null,
        recapIntro = "", path = listOf(user(files)), prefix = null,
    )

    private fun claude(files: List<Attachment>) = buildAnthropicRequest(
        model = "claude", systemPrompt = "", path = listOf(user(files)), nativeClaude = true,
        searchEnabled = false, thinkingEnabled = false, requestTitle = false, latestReminder = null,
    )

    private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content

    @get:Rule val temp = TemporaryFolder()

    @Test fun bothProtocolClientsStreamTheSameContentAsInlineAttachments() = runBlocking {
        val json = ChatApi.defaultJson()
        val sent = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val body = requireNotNull(chain.request().body)
            val buffer = Buffer()
            body.writeTo(buffer)
            assertEquals(body.contentLength(), buffer.size)
            sent += buffer.readUtf8()
            val done = if (chain.request().url.encodedPath.endsWith("/messages")) {
                """{"type":"message_stop"}"""
            } else "[DONE]"
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("data: $done\n\n".toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
        fun ChatUploads.registered(item: Attachment): Attachment {
            val file = temp.newFile().apply { writeBytes(Base64.getDecoder().decode(item.data)) }
            return item.copy(data = register(file, file.length()), byteCount = file.length().toInt())
        }

        val mixed = listOf(pdf, note, photo, pdf.copy(name = "second.pdf"))
        val uploads = ChatUploads()
        val prepared = mixed.map { if (it.isOriginal) uploads.registered(it) else it }
        api.streamChat(gateway, "fixture", ModelInfo("fixture"), compatible(prepared), false, uploads = uploads).toList()
        api.streamChat(gateway, "fixture", ModelInfo("fixture"), compatible(mixed), false).toList()
        val documents = ChatUploads()
        api.streamMessage(gateway, "fixture", claude(listOf(photo, documents.registered(pdf))), uploads = documents).toList()
        api.streamMessage(gateway, "fixture", claude(listOf(photo, pdf))).toList()
        assertEquals(4, sent.size)
        assertEquals(sent[1], sent[0])
        assertEquals(sent[3], sent[2])
        assertTrue(sent[0].contains(pdf.data))
        assertTrue(sent[2].contains(pdf.data))
    }

    @Test fun mixedContentPreservesBinaryOrderAndNeverPastesBytesIntoText() {
        val files = listOf(photo, note, pdf)
        val parts = compatible(files).single().content.jsonArray.map { it.jsonObject }
        assertEquals(listOf("text", "image_url", "file"), parts.map { it.value("type") })
        assertTrue(parts.first().value("text").contains(note.data))
        files.filter { it.isBinary }.forEach { assertFalse(parts.first().value("text").contains(it.data)) }
        assertEquals("data:image/png;base64," + photo.data, parts[1].getValue("image_url").jsonObject.value("url"))
        val doc = parts[2].getValue("file").jsonObject
        assertEquals(pdf.name, doc.value("filename"))
        assertEquals("data:application/pdf;base64," + pdf.data, doc.value("file_data"))
    }

    @Test fun filesAloneDoNotRequireInventedTextOrClaimASpecificTokenCost() {
        assertEquals("file", compatible(listOf(pdf)).single().content.jsonArray.single().jsonObject.value("type"))
        val large = pdf.copy(data = "QUJD".repeat(40_000))
        assertEquals(0, user(listOf(large)).historyAttachmentTokens)
        assertEquals(ImageTokenUpperBound, user(listOf(large, photo)).originalInputTokensFor(family))
        assertEquals(compatible(listOf(pdf)).estimatedInputTokens(family), compatible(listOf(large)).estimatedInputTokens(family))
        assertEquals(claude(listOf(pdf)).estimatedInputTokens(family), claude(listOf(large)).estimatedInputTokens(family))
    }

    @Test fun claudeUsesDocumentSourceForPdfAlongsideImages() {
        val parts = claude(listOf(photo, pdf)).messages.single().content.jsonArray.map { it.jsonObject }
        assertEquals(listOf("image", "document"), parts.map { it.value("type") })
        val source = parts.last().getValue("source").jsonObject
        assertEquals("base64", source.value("type"))
        assertEquals("application/pdf", source.value("media_type"))
        assertEquals(pdf.data, source.value("data"))
    }

    @Test fun rejectKnownIncompatibleFormatsAndCombinedSizeBeforeSending() {
        assertNull(originalFileProblem(listOf(pdf, photo, pdf.copy(name = "second.pdf")), gateway))
        for (file in listOf(audio, video, pdf.copy(mime = "text/html"))) {
            for (url in listOf(gateway, "https://api.openai.com/v1", "https://api.deepseek.com")) {
                assertEquals(R.string.chat_original_unsupported, originalFileProblem(listOf(file), url))
            }
            assertThrows(IllegalArgumentException::class.java) { compatible(listOf(file)) }
            assertThrows(IllegalArgumentException::class.java) { claude(listOf(file)) }
        }
        assertEquals(R.string.chat_original_deepseek_pdf, originalFileProblem(listOf(pdf), "https://api.deepseek.com/anthropic"))
        val stored = pdf.copy(data = "", path = "pdf", byteCount = OriginalFileImport.MAX_BYTES)
        assertEquals(R.string.chat_original_too_large, originalFileProblem(listOf(stored, pdf), gateway))
    }

    @Test fun legacyMediaStaysLocalOnHistoryAndCannotBeResentByRetry() {
        for (file in listOf(audio, video)) {
            val old = user(listOf(file, photo))
            val history = runBlocking {
                old.prepareOriginalFiles("next", read = { error("must not open old media") }, historyNote = { "old $it" })
            }
            assertEquals(listOf(photo), history.attachments)
            assertFalse(file.data in history.content)
            assertEquals(file, old.attachments.first())
            val failure = assertThrows(AppTextException::class.java) {
                runBlocking { old.prepareOriginalFiles("u", read = { error("must reject before reading media") }) }
            }
            assertEquals(R.string.chat_original_unsupported, failure.text.resId)
        }
    }

    @Test fun retryRestoresOnlyTheChosenTurnWhileFollowupsAndContinuationUseNames() = runBlocking {
        val stored = pdf.copy(data = "", path = "paper.pdf")
        val message = user(listOf(note, stored, photo))
        val ready = message.prepareOriginalFiles("u", read = {
            assertEquals(listOf(stored), it)
            listOf(pdf)
        })
        assertEquals(listOf(note, pdf, photo), ready.attachments)
        for (current in listOf(null, "next")) {
            val history = message.prepareOriginalFiles(
                current, read = { error("history must not read original files") },
                historyNote = { "Previously attached $it" },
            )
            assertEquals(listOf(note, photo), history.attachments)
            assertEquals("Previously attached paper.pdf", history.content)
        }
        assertEquals(stored, message.attachments[1])
    }

    @Test fun missingOriginalStopsRequestInsteadOfSilentlySendingOnlyThePrompt() {
        val stored = pdf.copy(data = "", path = "missing.pdf")
        val failure = assertThrows(AppTextException::class.java) {
            runBlocking {
                user(listOf(stored)).prepareOriginalFiles("u", read = { it })
            }
        }
        assertEquals(R.string.chat_original_unreadable, failure.text.resId)
    }
}
