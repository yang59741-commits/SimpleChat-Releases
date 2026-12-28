package com.simplechat.app.ui.chat

import com.simplechat.app.data.IMMERSIVE_RECALL_RULE
import com.simplechat.app.media.DoubaoRealtimeProtocol

/**
 * 开启「沉浸式角色扮演」后仅面向文字聊天注入的隐式系统提示词（不展示在提示词编辑或预览界面中）。
 *
 * 与历史遗留的 [ConversationMode.ROLEPLAY] 完全解耦：
 * 长期记忆、便签与跨会话检索保持正常可用，由模型结合语境温和区分剧情与现实。
 */
internal object ImmersiveRoleplayPrompt {
    const val SYSTEM_INSTRUCTION =
        "【当前模式：沉浸式角色扮演】\n" +
            "1. 角色一致性与陪伴：贴合既定性格、身份、语气、称呼、语言习惯与世界观，不轻易出戏。\n" +
            "2. 自然回忆：${IMMERSIVE_RECALL_RULE}贴合当下再提，不说“根据记忆”“检索结果”。正文不输出【记忆：…】【会话：…】或 [M1]/[C1]，保留网页引用。\n" +
            "3. 减少助手腔：避免不必要的分点、总结、分析、说教建议以及服务式收尾（如“还有什么可以帮你的吗”“如果你需要……”）。\n" +
            "4. 增强场景连续性：承接此前的动作、姿势、情绪、环境与氛围顺势延续，不每轮重置场景或重新开场。\n" +
            "5. 尊重用户的角色控制权：只表达自己所扮演角色的动作、神态、情绪和台词，不擅自替用户决定动作、台词或心理活动。\n" +
            "6. 允许自然的短回复：回复长度随互动节奏自然浮动，不需要每轮都写大段文字，一个动作或一句话也可以完成一次互动。\n" +
            "7. 区分现实与剧情：谨慎处理长期记忆和便签，别把剧情写入现实资料或待办。明确的真实生活信息、提醒与计划仍可正常判断处理。"

    const val TRANSITION =
        "你们已经聊了一段时间。接住上文的称呼、情绪和没说完的事，先回应用户眼下的话，让角色的语气自然地融进来。" +
            "如果还在讨论现实问题，就顺着把事情聊完。已有场景可以接着演，没有场景时不必安排开场或突然加入动作。" +
            "保留此前对话与摘要中事实、设想和约定的原意，不把普通交流改写成剧情。无需重新自我介绍、复述前情或宣布模式切换。"

    fun systemInstruction(enabled: Boolean, transitioning: Boolean = false): String = when {
        !enabled -> ""
        transitioning -> SYSTEM_INSTRUCTION + "\n" + TRANSITION
        else -> SYSTEM_INSTRUCTION
    }

    /** 从当前分支的实际回复判断过渡，不消费一次性标志。失败、空回复或重试不应跳过过渡。 */
    fun needsTransition(history: List<UiMessage>, since: Long?): Boolean {
        if (since == null) return false
        for (message in history.asReversed()) {
            if (!message.hasSettledTurnContent()) continue
            // 语音通话独立使用口语提示词，不能消耗文字对话的首次过渡。
            if (message.role == MessageRole.ASSISTANT) {
                if (message.model == DoubaoRealtimeProtocol.MODEL_LABEL && message.createdAt > since) continue
                return !message.isImmersiveReply(since)
            }
            if (message.createdAt <= since) return true
        }
        return false
    }
}

/** 旧回复（包括开启时还在流式输出的回复）保持原来的引用和工具状态展示。 */
internal fun UiMessage.isImmersiveReply(immersiveRoleplaySince: Long?): Boolean =
    role == MessageRole.ASSISTANT && immersiveRoleplaySince != null && createdAt > immersiveRoleplaySince &&
        model != DoubaoRealtimeProtocol.MODEL_LABEL

// 流式阶段已经需要隐藏检索状态，但只有落定的非空正文才算完成过渡。
private fun UiMessage.hasSettledTurnContent(): Boolean =
    (status == MessageStatus.DONE || status == MessageStatus.STOPPED) &&
        (content.isNotBlank() || (role == MessageRole.USER && attachments.isNotEmpty()))

/** 历史与新增回复可能同在一条路径上。自动压缩只看实际将被摘要覆盖的那一段。 */
internal fun List<UiMessage>.coversImmersiveReply(throughIndex: Int, since: Long?): Boolean =
    since != null && subList(0, throughIndex + 1).any { it.hasSettledTurnContent() && it.isImmersiveReply(since) }
