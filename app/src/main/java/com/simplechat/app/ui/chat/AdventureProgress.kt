package com.simplechat.app.ui.chat

import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureBubbleParser
import com.simplechat.app.adventure.AdventureNodeDef
import com.simplechat.app.adventure.AdventureNodeKind
import com.simplechat.app.adventure.AdventureNodeVisit
import com.simplechat.app.adventure.AdventureStore
import com.simplechat.app.adventure.isYiHui
import com.simplechat.app.db.ConversationEntity

internal fun UiMessage.canAdvanceAdventure(): Boolean =
    role == MessageRole.ASSISTANT && status == MessageStatus.DONE &&
        !canContinueReply(this, isLastOnPath = true) && AdventureBubbleParser.hasVisibleContent(content)

// 开场不计轮次。失败、停止、截断后即使玩家另发一句，也只消耗实际完成的回合。
internal inline fun List<UiMessage>.forEachExchange(visit: (index: Int, user: UiMessage, reply: UiMessage) -> Unit): Int {
    var player: UiMessage? = null
    var turns = 0
    for ((index, message) in withIndex()) {
        if (message.role == MessageRole.USER) player = message
        else if (player != null && message.canAdvanceAdventure()) {
            visit(index, player, message)
            turns++
            player = null
        }
    }
    return turns
}

internal fun completedAdventureTurns(path: List<UiMessage>) = path.forEachExchange { _, _, _ -> }

internal fun AdventureNodeDef.visitAt(message: UiMessage) =
    AdventureNodeVisit(id, title, kind, message.id, message.createdAt, isHidden)

internal data class AdventureStep(
    val finished: Boolean,
    val ending: AdventureNodeDef?,
    val visits: List<AdventureNodeVisit>,
)

// 实时结算与重开恢复共用。单独出现的结局 ID 不能让一局提前结束。
internal fun resolveAdventureStep(
    story: AdventureBlueprint,
    reply: UiMessage,
    round: Int,
    visited: Set<String>,
): AdventureStep {
    val controls = AdventureBubbleParser.controls(reply.content)
    val finished = AdventureStory.finished(round, reply, story.turns, controls)
    val matches = controls.nodes.mapNotNull { id ->
        story.nodes.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }.distinctBy { it.id }
    val nodes = mutableListOf<AdventureNodeDef>()
    story.exploreNode()?.takeUnless { it.id in visited }?.let(nodes::add)
    nodes += matches.filter { it.kind == AdventureNodeKind.BRANCH || it.kind == AdventureNodeKind.CORE_EVENT }

    // 模型偶尔漏写汇合点，保留已有分支或已到收尾阶段的明确结果。
    // 开场直接枚举结局、同轮列出多个候选均不颁发结局。
    val ending = matches.singleOrNull { it.kind == AdventureNodeKind.ENDING }?.takeIf { candidate ->
        val core = story.coreEventNode()
        val missedCore = core != null && core.id in candidate.parentIds && core.parentIds.any { it in visited }
        finished && (candidate.parentIds.any { it in visited } || missedCore || round > (story.turns * 0.78f).toInt())
    }
    if (ending != null) nodes += ending
    return AdventureStep(finished, ending, nodes.map { it.visitAt(reply) })
}

internal data class AdventureReplay(
    val visits: List<AdventureNodeVisit>,
    val terminalReply: UiMessage?,
    val lastCompletedReply: UiMessage?,
) {
    fun visitsFor(completed: Boolean) = if (completed) visits else visits.filterNot { it.kind == AdventureNodeKind.ENDING }

    // 分叉复制保留消息原时间。即使完整备份恢复时没有锚点，也不能把继承的旧终幕结算为新局。
    fun pendingEnding(row: ConversationEntity, existing: List<AdventureNodeVisit>): UiMessage? =
        terminalReply?.takeIf { tail ->
            row.adventureState == "active" && tail.createdAt >= row.createdAt &&
                existing.none { it.anchorMessageId == tail.id }
        }
}

internal fun replayAdventure(story: AdventureBlueprint, path: List<UiMessage>): AdventureReplay {
    if (story.isYiHui) return readYiHui(path).history
    val visits = linkedMapOf<String, AdventureNodeVisit>()
    path.firstOrNull()?.takeIf { it.canAdvanceAdventure() }?.let { first ->
        story.openingNode()?.let { visits[it.id] = it.visitAt(first) }
    }
    var round = 0
    var terminal: UiMessage? = null
    var lastCompleted: UiMessage? = null
    path.forEachExchange { _, _, message ->
        lastCompleted = message
        val step = resolveAdventureStep(story, message, ++round, visits.keys)
        if (step.finished && message === path.last()) terminal = message
        for (visit in step.visits) {
            if (visit.kind != AdventureNodeKind.ENDING || terminal != null) visits[visit.nodeId] = visit
        }
    }
    return AdventureReplay(visits.values.toList(), terminal, lastCompleted)
}

// 已有开场也可能缺最后一个节点。仅补缺，保留已有时间戳、其他周目的书签和已导入的结局。
internal fun AdventureStore.repairAdventureProgress(
    row: ConversationEntity,
    story: AdventureBlueprint,
    replay: AdventureReplay,
) {
    val progress = progressFor(story.id)
    val existing = progress.visitsFor(row.id)
    val completed = row.adventureState == "ended" || row.adventureState == "returned"
    val savedEnding = endingIdForConversation(row.id)
    val missing = replay.visitsFor(completed).filter { visit ->
        (visit.kind != AdventureNodeKind.ENDING || savedEnding == null || savedEnding == visit.nodeId) &&
            existing.none { it.nodeId == visit.nodeId && it.anchorMessageId == visit.anchorMessageId }
    }
    val consumeHint = pendingBranchHintFor(row.id) != null &&
        replay.lastCompletedReply?.let { it.createdAt >= row.createdAt } == true
    val ending = replay.visits.lastOrNull { it.kind == AdventureNodeKind.ENDING }
    val needsCompletion = completed && (progress.activeConversationId == row.id ||
        (savedEnding == null && ending != null) || row.id !in progress.conversationIds)
    val time = row.adventureEndedAt ?: row.updatedAt
    when {
        needsCompletion -> markRunCompleted(
            story.id, row.id, (savedEnding ?: ending?.nodeId)?.let(story::nodeById), null, time, missing,
        )
        !completed && row.id !in progress.conversationIds ->
            registerSilentBranch(story.id, row.id, missing, pendingBranchHintFor(row.id), time)
        missing.isNotEmpty() || consumeHint -> recordNodeVisits(story.id, row.id, missing, time, consumeHint)
    }
}
