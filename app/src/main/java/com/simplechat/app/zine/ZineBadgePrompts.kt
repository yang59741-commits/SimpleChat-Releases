package com.simplechat.app.zine

/**
 * 周报徽章 5 个可定制槽位：1 枚满勤主徽章 + 4 枚四季手账徽章。
 */
enum class ZineBadgeSlot(val season: ZineSeasonAnimal?) {
    ATTENDANCE(null),
    SPRING(ZineSeasonAnimal.DOG),
    SUMMER(ZineSeasonAnimal.TIGER),
    AUTUMN(ZineSeasonAnimal.BEAR),
    WINTER(ZineSeasonAnimal.WOLF);

    companion object {
        fun fromAnimal(animal: ZineSeasonAnimal): ZineBadgeSlot = when (animal) {
            ZineSeasonAnimal.DOG -> SPRING
            ZineSeasonAnimal.TIGER -> SUMMER
            ZineSeasonAnimal.BEAR -> AUTUMN
            ZineSeasonAnimal.WOLF -> WINTER
        }
    }
}

/** 无自定义贴纸时周报语音与封底使用的手账中性矢量装饰徽记类型。 */
enum class ZineEmblemKind {
    VOICE,
    QUOTE,
    LETTER,
}

/**
 * 周报徽章制作画风提示词工具（单色暖棕炭色 #4A3C35 粗颗粒蜡笔/橡胶手账印章风格）。
 */
object ZineBadgePrompts {
    const val DEFAULT_STYLE_PROMPT: String =
        "Monochrome dark warm-brown (#4A3C35) coarse-grain crayon and hand-carved rubber ink stamp texture " +
            "with subtle paper grain speckling, bold clean centered silhouette icon, pure white background, " +
            "no text, no letters, no numbers, no frame clutter, high contrast suitable for journal stamping."

    fun slotMotifPrompt(slot: ZineBadgeSlot): String = when (slot) {
        ZineBadgeSlot.ATTENDANCE ->
            "Motif: a centered five-pointed journal honor star seal, bold clean silhouette."
        ZineBadgeSlot.SPRING ->
            "Motif: a tender spring botanical sprout with two rounded leaves and a small five-petal blossom silhouette."
        ZineBadgeSlot.SUMMER ->
            "Motif: a cheerful radiant hand-drawn summer sun with alternating long and short tapered rays."
        ZineBadgeSlot.AUTUMN ->
            "Motif: a crisp stylized five-lobed autumn maple leaf with clear central veins and gently curved stem."
        ZineBadgeSlot.WINTER ->
            "Motif: a crisp six-pointed crystalline winter snowflake star with clean symmetrical geometric tips."
    }

    fun buildGenerationPrompt(
        baseStylePrompt: String,
        slot: ZineBadgeSlot,
        hasReference: Boolean,
    ): String {
        val style = baseStylePrompt.trim().ifBlank { DEFAULT_STYLE_PROMPT }
        val parts = mutableListOf(style, slotMotifPrompt(slot))
        if (hasReference) {
            parts += "Incorporate and reinterpret the key character, subject, or emblem from the provided reference image into this slot motif as a simplified, iconic rubber-stamp silhouette matching this exact monochrome dark warm-brown (#4A3C35) crayon ink stamp style."
        }
        parts += "Centered 1:1 square icon with clean generous pure white margins around the stamp silhouette, zero text, zero watermarks."
        return parts.joinToString(" ")
    }
}
