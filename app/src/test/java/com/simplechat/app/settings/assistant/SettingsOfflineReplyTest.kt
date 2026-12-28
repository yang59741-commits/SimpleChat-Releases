package com.simplechat.app.settings.assistant

import com.simplechat.app.R
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingCatalogSearchHit
import com.simplechat.app.settings.catalog.SettingHealthItem
import com.simplechat.app.settings.catalog.SettingHealthSeverity
import com.simplechat.app.settings.catalog.SettingsCatalogRegistry
import com.simplechat.app.settings.catalog.SettingsSearchLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsOfflineReplyTest {
    private val theme = requireNotNull(SettingsCatalogRegistry.descriptor(SettingsCatalogRegistry.Keys.APPEARANCE_THEME_MODE))

    @Test
    fun offlineEnglishUsesEnglishCatalogLabelsAndKeepsNavigationKeys() {
        val current = SettingsSearchLabels(english = true).option(theme.valueSpec, "DARK")
        assertEquals("Dark", current)
        val issue = SettingHealthItem("missing", SettingHealthSeverity.ERROR, "Key missing", "Add a key.",
            AppSettingRoute.API_KEYS, "Configure keys")
        val hit = SettingCatalogSearchHit(theme, current, 1f)
        val reply = settingsOfflineReply("test", listOf(hit, hit), listOf(issue)) { _, en -> en }
        assertTrue(reply.text.contains(theme.titleEn))
        assertTrue(reply.text.contains(theme.summaryEn))
        assertTrue(reply.text.contains("(current: Dark)"))
        assertTrue(reply.text.contains("Key missing: Add a key."))
        assertEquals(listOf(AppSettingRoute.API_KEYS, theme.route), reply.navActions.map { it.route })
        assertEquals(theme.key, reply.navActions.last().highlightKey)
        assertEquals(theme.route.labelEn, reply.navActions.last().label)
        assertFalse((reply.text + reply.navActions.joinToString { it.label }).any { it in '一'..'龥' })
    }

    @Test
    fun chineseUsesExistingLabelsAndUnknownUserValuesRemainIntact() {
        val labels = SettingsSearchLabels(english = false)
        val current = labels.option(theme.valueSpec, "DARK")
        assertEquals("深色夜间", current)
        val hit = SettingCatalogSearchHit(theme, current, 1f)
        val reply = settingsOfflineReply("test", listOf(hit), emptyList()) { zh, _ -> zh }
        assertTrue(reply.text.contains(theme.titleZh + "（当前：深色夜间）"))
        assertTrue(reply.text.contains(theme.summaryZh))
        assertEquals(theme.route.labelZh, reply.navActions.last().label)
        val english = SettingsSearchLabels(english = true) { if (it == R.string.setting_value_on) "On" else "Off" }
        assertEquals("旅行", english.option(theme.valueSpec, "旅行"))
        assertEquals("On", english.bool(true))
        assertEquals("Off", english.bool(false))
    }
}
