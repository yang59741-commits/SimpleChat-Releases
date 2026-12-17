package com.simplechat.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class StoredSettingsAssistantNameTest {

    @Test
    fun resolvedAssistantName_returnsCustomNameWhenNonBlank() {
        val settings = StoredSettings(assistantName = "星河")
        assertEquals("星河", settings.resolvedAssistantName("阿烈"))
        assertEquals("星河", settings.resolvedAssistantName("Alie"))
    }

    @Test
    fun resolvedAssistantName_trimsLeadingAndTrailingWhitespace() {
        val settings = StoredSettings(assistantName = "  林雾 \t ")
        assertEquals("林雾", settings.resolvedAssistantName("阿烈"))
    }

    @Test
    fun resolvedAssistantName_fallsBackToDefaultWhenEmptyOrBlank() {
        assertEquals("阿烈", StoredSettings(assistantName = "").resolvedAssistantName("阿烈"))
        assertEquals("Alie", StoredSettings(assistantName = "").resolvedAssistantName("Alie"))
        assertEquals("阿烈", StoredSettings(assistantName = "   \n\t ").resolvedAssistantName("阿烈"))
        assertEquals("Alie", StoredSettings(assistantName = "   ").resolvedAssistantName("Alie"))
    }
}
