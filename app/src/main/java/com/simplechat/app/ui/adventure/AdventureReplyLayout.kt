package com.simplechat.app.ui.adventure

import com.simplechat.app.adventure.AdventureNpc
import com.simplechat.app.adventure.AdventureParsedReply
import com.simplechat.app.adventure.AdventureSegmentKind

internal data class AdventurePassage(val text: String, val narration: Boolean, val npc: AdventureNpc? = null)

// 兼容旧回复及偶尔沿用旧格式的模型。只处理动作、心声里的句首单数主语。
private val firstPerson = Regex("""(^|[，。！？；…]\s*)我(?!们|俩|方|国)""")

internal fun AdventureParsedReply.passages(
    characterName: String,
    separateRoles: Boolean = false,
    yiThought: String? = null,
): List<AdventurePassage> = buildList {
    val bubble = StringBuilder()
    var speaker: AdventureNpc? = null
    fun flush() {
        if (bubble.isEmpty()) return
        add(AdventurePassage(bubble.toString(), narration = false, npc = speaker))
        bubble.clear()
    }
    for ((kind, text, npc) in segments) {
        if (kind == AdventureSegmentKind.NARRATION) {
            flush()
            add(AdventurePassage(text, narration = true))
            continue
        }
        if (separateRoles || speaker != npc) {
            flush()
            speaker = npc
        }
        if (bubble.isNotEmpty()) bubble.append("\n\n")
        if (kind == AdventureSegmentKind.DIALOGUE) {
            if (text.startsWith("[[sticker:") && text.endsWith("]]")) bubble.append(text)
            else bubble.append('“').append(text).append('”')
        } else {
            val action = kind == AdventureSegmentKind.ACTION
            val name = npc?.name ?: characterName
            val description = if (name.isBlank() || '我' !in text) text else
                firstPerson.replace(text) { it.groupValues[1] + name }
            bubble.append(if (action) '[' else '(')
                .append(description)
                .append(if (action) ']' else ')')
        }
    }
    flush()
    if (yiThought != null) add(AdventurePassage(yiThought, narration = true))
}
