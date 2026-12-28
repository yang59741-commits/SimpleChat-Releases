package com.simplechat.app.settings.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTriggerParserTest {

    // ── SettingsTriggerParser ──────────────────────────────────

    @Test
    fun `trigger parser matches explicit slash and help setting commands`() {
        val slashBare = SettingsTriggerParser.matchSubmitTrigger("/setting")
        assertNotNull(slashBare)
        assertEquals(SettingsTriggerParser.TriggerKind.SLASH_SETTING, slashBare!!.kind)
        assertNull(slashBare.initialPrompt)

        val slashWithPrompt = SettingsTriggerParser.matchSubmitTrigger("/settings 为什么温度没生效")
        assertNotNull(slashWithPrompt)
        assertEquals(SettingsTriggerParser.TriggerKind.SLASH_SETTING, slashWithPrompt!!.kind)
        assertEquals("为什么温度没生效", slashWithPrompt.initialPrompt)

        val chineseSlash = SettingsTriggerParser.matchSubmitTrigger("/设置 帮我开启联网")
        assertNotNull(chineseSlash)
        assertEquals(SettingsTriggerParser.TriggerKind.SLASH_SETTING, chineseSlash!!.kind)
        assertEquals("帮我开启联网", chineseSlash.initialPrompt)

        val helpBare = SettingsTriggerParser.matchSubmitTrigger("help setting")
        assertNotNull(helpBare)
        assertEquals(SettingsTriggerParser.TriggerKind.HELP_SETTING, helpBare!!.kind)
        assertNull(helpBare.initialPrompt)

        val helpWithPrompt = SettingsTriggerParser.matchSubmitTrigger("Help Settings 怎么调大字体")
        assertNotNull(helpWithPrompt)
        assertEquals(SettingsTriggerParser.TriggerKind.HELP_SETTING, helpWithPrompt!!.kind)
        assertEquals("怎么调大字体", helpWithPrompt.initialPrompt)
    }

    @Test
    fun `trigger parser does not hijack ordinary natural language`() {
        val naturalInputs = listOf(
            "帮我把文章的 setting 改得更温馨一点",
            "请问怎么设置 Android 网络权限？",
            "can you help me understand this setting?",
            "我想了解一下 setting 这个单词的用法",
            "/unknown-command hello",
            "第一行\n/setting",
        )
        naturalInputs.forEach { text ->
            assertNull("Should not trigger submit for: $text", SettingsTriggerParser.matchSubmitTrigger(text))
            assertFalse("Should not show slash banner for: $text", SettingsTriggerParser.shouldShowSlashBanner(text))
        }

        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("/"))
        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("/set"))
        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("/setting"))
        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("/设置"))
        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("help setting"))
        assertTrue(SettingsTriggerParser.shouldShowSlashBanner("help setting 温度"))
    }
}
