package com.simplechat.app.ui.settings

import com.simplechat.app.settings.catalog.SettingsCatalogRegistry.Keys
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourLink

internal fun opensRewardSettings(key: String?): Boolean = when (key) {
    Keys.REWARD_ENABLED, Keys.REWARD_CHARACTER_NOTE, Keys.REWARD_WATERMARK,
    Keys.REWARD_VISUAL_REFS_AND_PLACE -> true
    else -> false
}

internal val SettingsPage.tour: TourChapter
    get() = when (this) {
        SettingsPage.ROOT, SettingsPage.MEMORY -> TourChapter.ROOT
        SettingsPage.CHARACTER_STUDIO -> TourChapter.CHARACTER_STUDIO
        SettingsPage.CONTEXT -> TourChapter.CONTEXT
        SettingsPage.DATA -> TourChapter.DATA
        SettingsPage.API -> TourChapter.API
        SettingsPage.API_KEYS -> TourChapter.KEYS
        SettingsPage.API_MODELS -> TourChapter.MODELS
        SettingsPage.BALANCE -> TourChapter.BALANCE
        SettingsPage.SERVICES -> TourChapter.SERVICES
        SettingsPage.NETWORK -> TourChapter.NETWORK
        SettingsPage.MCP -> TourChapter.MCP
        SettingsPage.PRESETS -> TourChapter.PRESETS
        SettingsPage.FONT -> TourChapter.FONT
        SettingsPage.BIRTHDAY -> TourChapter.BIRTHDAY
        SettingsPage.VOICE -> TourChapter.VOICE
        SettingsPage.ABOUT -> TourChapter.ABOUT
    }

internal fun TourLink.settingsPage(): SettingsPage? = when (this) {
    TourLink.API -> SettingsPage.API
    TourLink.KEYS -> SettingsPage.API_KEYS
    TourLink.MODELS -> SettingsPage.API_MODELS
    TourLink.CONTEXT -> SettingsPage.CONTEXT
    TourLink.FONT -> SettingsPage.FONT
    TourLink.BIRTHDAY -> SettingsPage.BIRTHDAY
    TourLink.DATA -> SettingsPage.DATA
    else -> null
}
