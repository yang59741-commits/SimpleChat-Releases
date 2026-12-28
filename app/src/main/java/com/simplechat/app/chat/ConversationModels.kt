package com.simplechat.app.chat

import androidx.compose.runtime.Immutable

enum class ConversationMode { CREATIVE, ROLEPLAY }

enum class MessageRole { USER, ASSISTANT }

/** 消息状态。真实流式需要区分「正常结束 / 用户中断 / 出错」三种终态。 */
enum class MessageStatus { DONE, STREAMING, STOPPED, ERROR }

enum class ReasoningLevel(val apiValue: String?) {
    OFF(null), LOW("low"), MEDIUM("medium"), HIGH("high"), MAX("max");

    val enabled: Boolean get() = this != OFF

    companion object {
        /** 滑块档位顺序，索引即滑块位置。 */
        val sliderOrder: List<ReasoningLevel> = entries.toList()

        fun fromSliderPosition(position: Int): ReasoningLevel =
            sliderOrder[position.coerceIn(0, sliderOrder.lastIndex)]

        fun sliderPositionOf(level: ReasoningLevel): Int =
            sliderOrder.indexOf(level).coerceAtLeast(0)
    }
}

/**
 * 预设：**一段可命名的系统提示词**。
 *
 * 刻意不做结构化字段、不兼容外部角色卡格式 —— 保持泛用性（设计文档 §9.1.1①）。
 * M4 会迁移到 Room 的 `presets` 表。
 */
@Immutable
data class Preset(
    val id: String,
    val name: String,
    val content: String,
)
