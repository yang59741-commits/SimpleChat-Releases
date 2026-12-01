package com.simplechat.app.ui.chat

import com.simplechat.app.net.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationSettingsTest {
    private val settings = ConversationSettings(model = ModelInfo("test-model"))
    private val presets = listOf(
        Preset("first", "First", " Keep the existing tone. "),
        Preset("disabled", "Disabled", "Skip this instruction."),
        Preset("blank", "Blank", "   "),
        Preset("second", "Second", " Provide an example. "),
    )

    @Test
    fun `empty and whitespace defaults preserve the previous prompt`() {
        val conversation = settings.copy(
            systemPrompt = " Use plain text. ",
            enabledPresetIds = listOf("second", "blank", "first"),
        )
        val expected = "Keep the existing tone.\n\nProvide an example.\n\nUse plain text."

        assertEquals("", settings.composedSystemPrompt(presets))
        assertEquals("", settings.copy(defaultPreferences = " \t\n").composedSystemPrompt(presets))
        assertEquals(expected, conversation.composedSystemPrompt(presets))
        assertEquals(expected, conversation.copy(defaultPreferences = " \t\n").composedSystemPrompt(presets))
    }

    @Test
    fun `global persona is shared by new and existing chats and clearing it preserves their instructions`() {
        val savedPersona = "  Speak as a guide.\nAsk one question at a time.  "
        val existing = settings.copy(
            defaultPreferences = "Use metric units.",
            systemPrompt = "Describe the landscape.",
            enabledPresetIds = listOf("first"),
        )
        val previousPrompt = existing.composedSystemPrompt(presets)
        val updated = existing.copy(globalSystemPrompt = savedPersona)

        assertEquals(savedPersona.trim(), settings.copy(globalSystemPrompt = savedPersona).composedSystemPrompt(presets))
        assertEquals(savedPersona.trim() + "\n\n" + previousPrompt, updated.composedSystemPrompt(presets))
        assertEquals(previousPrompt, updated.copy(globalSystemPrompt = " \n ").composedSystemPrompt(presets))
    }

    @Test
    fun `defaults come first with explicit precedence and preserve multiline text`() {
        val conversation = settings.copy(
            defaultPreferences = "  Be concise.\n  Keep list indentation.\n\nUse metric units.  ",
            systemPrompt = " Use plain text. ",
            enabledPresetIds = listOf("second", "first"),
        )

        assertEquals(
            """
            My default preferences
            For response behavior, explicit current-turn instructions take precedence over explicit conversation instructions (including presets), which take precedence over these defaults. These defaults take precedence over conflicting remembered preferences.
            Be concise.
              Keep list indentation.

            Use metric units.

            Keep the existing tone.

            Provide an example.

            Use plain text.
            """.trimIndent(),
            conversation.composedSystemPrompt(presets),
        )
    }
}
