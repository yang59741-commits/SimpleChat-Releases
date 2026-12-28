package com.simplechat.app.settings

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class AccentColor {
    PERSIMMON, SKY, MOSS, GRAPE;

    companion object {
        val Default = PERSIMMON

        /** 存储值 → 主题色；空、旧版本的值、被改坏的值都回落到 [Default]。 */
        fun fromId(id: String?): AccentColor = entries.firstOrNull { it.name == id } ?: Default
    }
}
