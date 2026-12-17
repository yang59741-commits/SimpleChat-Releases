package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.media.VisionDescriptions
import com.simplechat.app.net.TokenizerFamily
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentContextTest {
    private val image = Attachment(Attachment.Kind.IMAGE, "orange.png", "image/png", "private-pixels")

    @Test
    fun openAiUsesFittedHistoryAndActualImagesWithoutSystemOrBackground() {
        val path = listOf(
            UiMessage("u1", MessageRole.USER, "old", listOf(image.copy(name = "drop.png"))),
            UiMessage("a1", MessageRole.ASSISTANT, "old answer"),
            UiMessage("u2", MessageRole.USER, "look", listOf(image, image.copy(data = ""))),
        )
        val turn = TurnContext("u2", "private-background")
        val sized = fitPreparedHistory(path, 1500, null, { history ->
            buildOpenAiRequestMessages(false, turn, "private-system", "recap", "intro", history, null)
        }) { it.estimatedInputTokens(TokenizerFamily.OPENAI) }
        val context = sentContext(
            "reply", "model", "recap", path, sized.droppedMessages,
            sized.request.map { it.role to it.content }, turn,
        )
        assertEquals(2, context.trimmed)
        assertEquals("recap", context.summary)
        assertEquals(listOf(SentMessage(true, "look", listOf(image.name))), context.messages)
        assertEquals(1, context.imageCount)
    }

    @Test
    fun nativeClaudeShowsMergedImagesAndTextDescriptionsButNoInjectedReminderOrReasoning() {
        val path = listOf(
            UiMessage("u1", MessageRole.USER, "draw"),
            UiMessage("a1", MessageRole.ASSISTANT, "drawn", listOf(image), reasoning = "secret"),
            UiMessage("u2", MessageRole.USER, "now", listOf(VisionDescriptions.attachment(0, "orange"))),
        )
        val turn = TurnContext("u2", "private-background")
        val request = buildAnthropicRequest(
            "claude", "private-system", generatedImageContext(path), searchEnabled = false,
            thinkingEnabled = true, requestTitle = false, latestReminder = "private-clock",
            nativeClaude = true, turnContext = turn,
        )
        val context = sentContext(
            "reply", request.model, null, path, 0, request.messages.map { it.role to it.content }, turn, "private-clock",
        )
        assertEquals(3, context.messageCount)
        assertEquals(1, context.descriptionCount)
        assertEquals(1, context.imageCount)
        assertEquals(listOf(image.name), context.messages.last().images)
        assertTrue(context.messages.last().excerpt.contains("now"))
        assertFalse(context.messages.toString().contains("private-"))
        assertFalse(context.messages.toString().contains("secret"))
    }

    @Test
    fun mixedRequestCountsOnlySentOriginalFilesAndNeverRetainsWirePayloads() {
        val audio = Attachment(Attachment.Kind.ORIGINAL, "voice.wav", "audio/wav", "private-audio")
        val video = Attachment(Attachment.Kind.ORIGINAL, "clip.mp4", "video/mp4", "private-video")
        val pdf = Attachment(Attachment.Kind.ORIGINAL, "notes.pdf", "application/pdf", "private-pdf")
        val prepared = listOf(
            UiMessage("old", MessageRole.USER, "drop", listOf(audio.copy(name = "dropped.wav"))),
            UiMessage("user", MessageRole.USER, "check", listOf(
                image, audio.copy(name = "missing.wav", data = ""), audio, video, pdf, pdf.copy(name = "not-sent.pdf"),
            )),
        )
        val request = userContent("check", listOf(
            image, audio, video, pdf.copy(name = "https://private.example/wire-label"),
        ))
        val context = sentContext("reply", "model", null, prepared, 1, listOf("user" to request))
        assertEquals(1, context.imageCount)
        assertEquals(3, context.originalFileCount)
        assertEquals(listOf(SentMessage(true, "check", listOf(image.name), listOf(audio.name, video.name, pdf.name))), context.messages)
        assertFalse(context.messages.toString().contains("private"))
    }

    @Test
    fun nativeDocumentsKeepFileOnlyMessagesWithoutExposingUrlsOrGuessingMissingLabels() {
        val pdf = Attachment(Attachment.Kind.ORIGINAL, "intro.pdf", "application/pdf", "private-pdf")
        val path = listOf(UiMessage("user", MessageRole.USER, "", listOf(
            pdf, pdf.copy(name = "appendix.pdf"), pdf.copy(name = "https://private.example/id"),
        )))
        val document = Json.parseToJsonElement(
            """[{"type":"document","source":{"type":"base64","media_type":"application/pdf","data":"private-data"}}]""",
        )
        val tools = Json.parseToJsonElement(
            """[{"type":"web_fetch_tool_result","content":{"type":"document","title":"private-page"}}]""",
        )
        val messages = listOf("assistant" to tools) + List(4) { "user" to document }
        val context = sentContext("reply", "model", null, path, 0, messages)
        assertEquals(0, context.imageCount)
        assertEquals(4, context.originalFileCount)
        assertEquals(4, context.messageCount)
        assertEquals(listOf("intro.pdf", "appendix.pdf", "", ""), context.messages.flatMap { it.originalFiles })
        assertFalse(context.messages.toString().contains("private"))
    }

    @Test
    fun continuationKeepsVisiblePrefixAndHidesTheAppNoteOnPlainText() {
        val path = listOf(UiMessage("u", MessageRole.USER, "continue"))
        val prefix = UiMessage("a", MessageRole.ASSISTANT, "as I said", reasoning = "secret")
        val turn = TurnContext("u", "private")
        val request = buildOpenAiRequestMessages(true, turn, "", null, "", path, prefix)
        val context = sentContext("a", "model", null, path, 0, request.map { it.role to it.content }, turn)
        assertEquals(listOf("continue", "as I said"), context.messages.map { it.excerpt })
    }

    @Test
    fun nonPrefixContinuationShowsTheAdditionalInstructionAndNeverForwardsReasoning() {
        val prefix = UiMessage("a", MessageRole.ASSISTANT, "partial", reasoning = "internal")
        val request = buildOpenAiRequestMessages(
            true, null, "", null, "", listOf(UiMessage("u", MessageRole.USER, "hello")),
            prefix, continuationInstruction = "resume",
        )
        assertTrue(request.all { it.prefix == null && it.reasoningContent == null })
        val context = sentContext("a", "model", null, emptyList(), 0, request.map { it.role to it.content })
        assertEquals(listOf("hello", "partial", "resume"), context.messages.map { it.excerpt })
        assertEquals(listOf(true, false, true), context.messages.map { it.user })
    }

    @Test
    fun longRequestKeepsTotalAndRecentExcerptsWithoutSplittingSurrogatePairs() {
        val messages = List(350) { "user" to JsonPrimitive(it.toString()) } +
            ("assistant" to JsonPrimitive("x".repeat(239) + "🐾more"))
        val context = sentContext("a", "model", null, emptyList(), 0, messages)
        assertEquals(351, context.messageCount)
        assertTrue(context.messages.size < context.messageCount)
        assertEquals("x".repeat(239) + "…", context.messages.last().excerpt)
    }
}
