package com.simplechat.app.ui.guide

import androidx.annotation.StringRes
import com.simplechat.app.R
import com.simplechat.app.ui.guide.TourChapter.*

internal enum class TourSection(@StringRes val label: Int, vararg val chapters: TourChapter) {
    START(R.string.tour_section_start, CORE, QUICK, CHAT_TOOLS, NAVIGATION, PLACES, SHORTCUTS),
    CHAT(R.string.tour_section_chat, READING, BRANCHES, FILES, FORMATS, WEB, THINKING, STATS, CONVERSATION),
    COMPANION(R.string.tour_section_companion, CARD, IDENTITY, CHARACTER_STUDIO, TRAVEL, STORY, YIHUI),
    TOOLS(R.string.tour_section_tools, STICKERS, MAKE_STICKER, SPEAK, CALLS, VOICE, STUDIO, CANVAS, ARTWORK),
    MEMORY(R.string.tour_section_memory, LIBRARY, BRAIN, ARCHIVE, NOTES, REMINDERS, DAILY, REWARD),
    JOURNALING(R.string.tour_section_journal, JOURNAL, READER, SCRAPS, ZINE),
    CONFIG(R.string.tour_section_config, ROOT, ASSISTANT, API, KEYS, MODELS, SERVICES, NETWORK, MCP,
        BALANCE, PRESETS, CONTEXT, FONT, BIRTHDAY, DATA, ABOUT),
}

internal enum class TourFilter(@StringRes val label: Int) {
    ALL(R.string.tour_all), UPDATED(R.string.tour_updated), GESTURES(R.string.tour_gestures),
}

internal val chatTours = setOf(CORE, CHAT_TOOLS, NAVIGATION, PLACES)

// 集中列出这次补齐的主题。既有用户无需重置每页的阅读进度。
internal val updatedTours = setOf(
    CHAT_TOOLS, NAVIGATION, PLACES, SHORTCUTS, READING, BRANCHES, FILES, FORMATS, WEB, THINKING, STATS,
    CARD, TRAVEL, STORY, YIHUI, STICKERS, MAKE_STICKER, SPEAK, CALLS, ARTWORK, BRAIN, ARCHIVE,
    NOTES, REMINDERS, LIBRARY, REWARD, JOURNAL, READER, SCRAPS, SERVICES, STUDIO,
)

private val gestureSteps = setOf(
    R.string.tour_text_hold, R.string.tour_text_history, R.string.tour_text_tools, R.string.tour_text_chat_tab,
    R.string.tour_text_tap_more, R.string.tour_text_private_flame, R.string.tour_text_quick_assistant,
    R.string.tour_text_read_paw, R.string.tour_text_read_flow, R.string.tour_text_read_actions,
    R.string.tour_text_file_shelf, R.string.tour_text_text_table, R.string.tour_text_text_math,
    R.string.tour_text_text_board, R.string.tour_text_trip_turn, R.string.tour_text_trip_tree,
    R.string.tour_text_yihui_choice, R.string.tour_text_sticker_pick, R.string.tour_text_sticker_group,
    R.string.tour_text_sticker_suggest, R.string.tour_text_speak_start, R.string.tour_text_speak_resume,
    R.string.tour_text_call_talk, R.string.tour_text_offline, R.string.tour_text_studio_ref,
    R.string.tour_text_studio_variants, R.string.tour_text_art_versions, R.string.tour_text_art_actions,
    R.string.tour_text_reason, R.string.tour_text_brain_zones, R.string.tour_text_brain_undo,
    R.string.tour_text_archive_draw, R.string.tour_text_note_board, R.string.tour_text_note_cross,
    R.string.tour_text_journal_clip, R.string.tour_text_issue_shelf, R.string.tour_text_issue_flip,
    R.string.tour_text_issue_clipboard, R.string.tour_text_issue_bottle, R.string.tour_text_switch,
)

@StringRes
internal fun TourStep.visibleTitle(protect: Boolean): Int =
    if (protect && body == R.string.tour_text_private_flame) R.string.tour_title_private_status else title

@StringRes
internal fun TourStep.visibleBody(protect: Boolean): Int = when {
    protect && target == GuideTarget.CheckIn -> R.string.guide_private_check_body
    protect && body == R.string.tour_text_private_flame -> R.string.tour_text_private_status
    else -> body
}

internal data class TourResult(
    val chapter: TourChapter,
    val position: Int,
    val heading: String,
    val detail: String,
)

internal fun tourResults(
    query: String,
    filter: TourFilter,
    protect: Boolean,
    text: (Int) -> String,
): Map<TourSection, List<TourResult>> {
    val terms = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
    val results = linkedMapOf<TourSection, MutableList<TourResult>>()
    for (section in TourSection.entries) {
        for (chapter in section.chapters) {
            if (filter == TourFilter.UPDATED && chapter !in updatedTours) continue
            val heading = text(chapter.heading)
            if (terms.isEmpty() && filter != TourFilter.GESTURES) {
                val detail = chapter.steps.joinToString(" · ") { text(it.visibleTitle(protect)) }
                results.getOrPut(section) { mutableListOf() }.add(TourResult(chapter, 0, heading, detail))
                continue
            }
            chapter.steps.forEachIndexed { index, step ->
                if (filter == TourFilter.GESTURES && step.body !in gestureSteps) return@forEachIndexed
                if (protect && step.body == R.string.tour_text_private_flame) return@forEachIndexed
                val title = text(step.visibleTitle(protect))
                val body = text(step.visibleBody(protect))
                val searchable = "$heading $title $body"
                if (terms.all { searchable.contains(it, ignoreCase = true) }) {
                    results.getOrPut(section) { mutableListOf() }.add(TourResult(chapter, index, title, heading))
                }
            }
        }
    }
    return results
}
