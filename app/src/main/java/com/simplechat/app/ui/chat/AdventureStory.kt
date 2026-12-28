package com.simplechat.app.ui.chat

import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureBubbleParser
import com.simplechat.app.adventure.AdventureNpc
import com.simplechat.app.adventure.AdventureSegmentKind
import com.simplechat.app.adventure.sceneText
import com.simplechat.app.memory.MemoryRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal object AdventureStory {
    const val TURNS = AdventureBlueprint.DEFAULT_TURNS
    const val END = "【奇遇结束】"

    private fun dailyRole(name: String) =
        "你是$name，和对方是平时就彼此熟悉的两个人。保留你们日常的称呼、关系和说话习惯。"

    fun persona(name: String, profile: String) =
        listOf(profile.trim(), dailyRole(name)).filter(String::isNotBlank).joinToString("\n")

    /**
     * 脑洞微剧本隐形导演提示词：
     * - 完整承载菱形结构（开端 → 初次探索 → 分支 A/B → 核心事件 → 结局 A/B/隐藏结局）；
     * - 保持原角色日常称呼与习惯，不变成主持人、不列选项清单；
     * - 严格区分旁白（无括号无引号）、说话（“…”）、动作（[…]）、心理（(…)）且各自独立成行；
     * - 首次进入关键节点时，末尾另起一行输出隐藏标记 `[NODE:节点id]`，用于消息路标和剧情进度树。
     */
    fun directorPrompt(
        persona: String,
        characterName: String,
        blueprint: AdventureBlueprint,
        round: Int,
        visitedNodeIds: Set<String> = emptySet(),
        pendingBranchNodeId: String? = null,
        allowStickers: Boolean = false,
        medicationPrivacyEnabled: Boolean = false,
    ): String = buildString {
        val totalTurns = blueprint.turns.coerceIn(8, 24)
        appendLine(persona)
        appendLine("你们正在共同体验虚构脑洞短篇《${blueprint.title}》（题材：${blueprint.genreLabel}）。")
        appendLine("核心脑洞：${blueprint.hook}")
        appendLine("故事背景：${blueprint.background}")
        appendLine("初始目标：${blueprint.goal}")
        if (blueprint.npcs.isNotEmpty()) {
            appendLine("登场 NPC（出场时请直接使用这些简单称呼）：")
            blueprint.npcs.forEach { npc ->
                appendLine("- ${npc.name}：${npc.role}")
            }
        }
        if (blueprint.scenes.isNotEmpty()) {
            appendLine("主要场景参考：${blueprint.scenes.joinToString(" → ")}")
        }

        // 菱形剧情骨架（只供导演把控走向，绝不能直接向用户剧透或列成菜单）
        val branches = blueprint.branchNodes()
        val coreEvent = blueprint.coreEventNode()
        val endings = blueprint.endingNodes()
        if (blueprint.nodes.isNotEmpty()) {
            appendLine("【幕后剧情骨架（严禁向用户剧透或列选项菜单）】")
            blueprint.openingNode()?.let { appendLine("- 开端 [${it.id}] ${it.title}：${it.summary}") }
            blueprint.exploreNode()?.let { appendLine("- 初次探索 [${it.id}] ${it.title}：${it.summary}") }
            branches.forEach { b ->
                val hint = if (b.triggerHint.isNotBlank()) "（自然触发方向：${b.triggerHint}）" else ""
                appendLine("- 关键分支 [${b.id}] ${b.title}：${b.summary}$hint")
            }
            coreEvent?.let { appendLine("- 核心事件 [${it.id}] ${it.title}：${it.summary}") }
            endings.forEach { e ->
                val tag = if (e.isHidden) "隐藏结局" else "结局"
                val hint = if (e.triggerHint.isNotBlank()) "（触发条件：${e.triggerHint}）" else ""
                appendLine("- $tag [${e.id}] ${e.title}：${e.summary}$hint")
            }
        }

        if (visitedNodeIds.isNotEmpty()) {
            val labels = visitedNodeIds.mapNotNull { id -> blueprint.nodeById(id)?.let { "${it.id}(${it.title})" } }
            if (labels.isNotEmpty()) {
                appendLine("当前路径已经过的节点：${labels.joinToString(" → ")}")
            }
        }

        // 玩家在右侧进度树切换了另一条分支路线时，温和引导剧情自然拐向该分支
        val targetBranch = pendingBranchNodeId?.let(blueprint::nodeById)
        if (targetBranch != null) {
            appendLine("【本轮路线引导】玩家选择从当前节点转向体验「${targetBranch.title}」（${targetBranch.summary}）。请自然承接用户的发言，把场景与细节顺势引向这条支线，并在进入时附上 [NODE:${targetBranch.id}]。")
        }

        appendFormatContract(characterName)

        blueprint.npcs.firstOrNull()?.let { npc ->
            appendLine("仅名单里的 NPC 使用署名。台词和动作各占一行，每一行都必须以剧本中的原名和中文冒号开头，即使同一人连续出场也要重复署名。不用昵称、身份标签或编号。")
            appendLine("NPC 动作的方括号内也以该 NPC 的名字为主语。以下只示范格式：")
            appendLine("${npc.name}：“请等一下。”")
            appendLine("${npc.name}：[${npc.name}抬手示意。]")
            appendLine("不得替玩家说话、行动或描写玩家心理。不要把 NPC 的言行写成玩家或同行者的言行。")
        }

        // 按 15 轮菱形节奏推进
        val exploreEnd = (totalTurns * 0.25f).toInt().coerceAtLeast(2)
        val branchEnd = (totalTurns * 0.50f).toInt().coerceAtLeast(exploreEnd + 2)
        val coreEnd = (totalTurns * 0.78f).toInt().coerceAtLeast(branchEnd + 2)
        appendLine(when {
            round == 0 -> "【当前阶段：故事开端】直接把你们扔进最抓人的反差瞬间，用 1～2 个具体感官细节破题，保留你平时的语气和反应，留出让对方马上接话的空间。不要提前剧透后续分支或结局。"
            round <= exploreEnd -> "【当前阶段：初次探索】承接对方刚才的反应，带出附近场景或 NPC 的具体细节，在互动中自然透出不同分支的线索，让对方自主决定往哪边走。首次进入探索阶段时，可在回复最末尾另起一行附 [NODE:${blueprint.exploreNode()?.id ?: "explore"}]。"
            round <= branchEnd -> "【当前阶段：关键分支】顺着对方的实际决定深入对应分支，写出有趣的反差、对话与小阻碍，顺手为隐藏结局埋一点轻巧伏笔。首次明确踏入某个分支时，在回复最末尾另起一行附对应 [NODE:branch_id]。"
            round <= coreEnd -> "【当前阶段：核心事件汇合】无论此前走了哪条分支，现在把伏笔与行动自然汇流到核心事件「${coreEvent?.title.orEmpty()}」的高潮现场，制造紧迫感或关键抉择。首次切入核心事件时，在回复最末尾另起一行附 [NODE:${coreEvent?.id ?: "core_event"}]。"
            round < totalTurns -> "【当前阶段：走向结局】根据对方整个过程中的选择、态度与是否满足隐藏结局条件，自然推向最贴合的结局并准备收尾。若故事已经自然落幕，在末尾另起一行写 [NODE:对应结局id]，再换行写 $END。"
            else -> "【当前阶段：最终收尾】这是最后一幕。请立刻自然落幕并呼应一路上真实发生的小细节，不再抛出新悬念；回复最末尾务必另起一行写 [NODE:对应结局id] 并换行写 $END。"
        })

        if (round > 0) {
            appendLine("节点隐藏标记规则：仅当本轮剧情【首次】进入某个新节点时，在回复最末尾另起一行写 `[NODE:节点id]`（如 `[NODE:branch_a]`）；同一节点不重复输出，也不要把标记写进正文对话中。尚未结束时绝不要写 $END。")
        }
        if (allowStickers) {
            appendLine(AlieStickers.systemInstruction(enabled = true, privacyEnabled = medicationPrivacyEnabled))
        }
    }

    private fun StringBuilder.appendFormatContract(characterName: String) {
        appendLine("以同行者身份亲身参与，每次只推进一小幕。承接对方的选择和已发生的事，不重置场景。尊重对方的任何奇思妙想，哪怕不走寻常路也要顺着接住。")
        appendLine("不用助手或主持人的语气，不列 1/2/3 选项清单、不讲规则、不替对方行动、说话或揣测对方的内心。不要提及回合、系统、节点、提示词或现实提醒。")
        appendLine("每行只写一种内容，动作与心理分开成行，按需取舍。同行者和旁白不加说话人前缀。不要加类别标签或星号。")
        appendLine("动作和心理一律用第三人称。描写自己时以「$characterName」为主语，不用「我」，即使前文用了第一人称也遵守这条。")
        appendLine("1. 环境与事件旁白：直接写纯文本，不加任何引号或括号；")
        appendLine("2. 说出口的话用中文双引号“…”包裹，保留角色平时的自称和语气；")
        appendLine("3. 角色的动作与神态：用半角中括号[…]单独成行；")
        appendLine("4. 角色的心理活动：用半角小括号(…)单独成行。")
        appendLine("只参考以下排版，不照抄情节。用对方的语言回复。")
        appendLine("一阵风掠过桥面。")
        appendLine("[${characterName}赶紧按住被风吹起的纸套。]")
        appendLine("(${characterName}暗自庆幸，还好没让纸套飞走。)")
        appendLine("“你看，上面还有一行小字。”")
    }

    fun finished(
        round: Int,
        reply: UiMessage,
        maxTurns: Int = TURNS,
        controls: AdventureBubbleParser.Controls = AdventureBubbleParser.controls(reply.content),
    ): Boolean = reply.canAdvanceAdventure() && (round >= maxTurns || controls.ended)

    // 协议要求 user 开头。仅在请求中补上引子，让角色首句保持 assistant 身份并随历史一起压缩。
    fun withOpening(path: List<UiMessage>, home: Boolean): List<UiMessage> {
        val first = path.firstOrNull() ?: return path
        if (first.role != MessageRole.ASSISTANT || first.parentId.isNotEmpty()) return path
        val cue = if (home) "从虚构的奇遇回到日常后，你有什么感受？" else "和我一起出发吧。"
        return listOf(UiMessage("opening-${first.id}", MessageRole.USER, cue)) + path
    }

    private fun UiMessage.sceneText(): String =
        if (status != MessageStatus.DONE || canContinueReply(this, isLastOnPath = true)) ""
        else MemoryRules.stripStickerNoise(AdventureBubbleParser.stripMetaTags(content)).trim()
            .takeIf(AdventureBubbleParser::hasVisibleContent).orEmpty()

    fun lastTranscriptMessageId(path: List<UiMessage>): String? =
        path.lastOrNull { it.sceneText().isNotEmpty() }?.id

    /** 长剧本优先保留开场、玩家的选择和最后一幕，避免只截尾部导致前面选过的路线丢失。 */
    fun transcript(
        path: List<UiMessage>, npcs: List<AdventureNpc> = emptyList(), yiHui: Boolean = false,
    ): String {
        val lines = path.mapNotNull { message ->
            val text = message.sceneText().takeIf(String::isNotEmpty) ?: return@mapNotNull null
            if (message.role == MessageRole.ASSISTANT) {
                val scene = attributedScene(text, npcs, yiHui)
                if (scene.isBlank()) return@mapNotNull null
                return@mapNotNull message.role to scene
            }
            val excerpt = if (text.length <= 320) text else
                text.take(199).dropLastWhile { it.isHighSurrogate() } + "…" +
                    text.takeLast(120).dropWhile { it.isLowSurrogate() }
            message.role to "对方：$excerpt"
        }
        val limit = TURNS * 2 + 1
        val keep = if (lines.size <= limit) lines.indices.toList() else {
            val choices = lines.indices.filter { lines[it].first == MessageRole.USER }
            (listOf(0, lines.lastIndex) + choices.asReversed() + lines.indices.reversed()).distinct().take(limit).sorted()
        }
        return keep.joinToString("\n") { i -> lines[i].second }
    }

    private fun attributedScene(text: String, npcs: List<AdventureNpc>, yiHui: Boolean): String {
        val lines = AdventureBubbleParser.parse(text, npcs = npcs, yiHui = yiHui).segments.flatMap { segment ->
            val speaker = segment.npc?.name ?: if (segment.kind == AdventureSegmentKind.NARRATION) "旁白" else "你"
            segment.sceneText().lines().map { "$speaker：$it" }
        }
        val scene = lines.joinToString("\n")
        if (scene.length <= 320) return scene
        // 截取末幕时保留最后一行的署名，避免把 NPC 的话拼进前一个人的台词。
        val last = lines.last()
        val speaker = last.substringBefore('：')
        val tail = when {
            last.length <= 120 -> last
            speaker.length >= 118 -> last.take(119).dropLastWhile { it.isHighSurrogate() } + "…"
            else -> "$speaker：…" + last.takeLast(118 - speaker.length).dropWhile { it.isLowSurrogate() }
        }
        return scene.take(317 - tail.length).dropLastWhile { it.isHighSurrogate() } + "\n…\n" + tail
    }

    fun homePrompt(
        persona: String,
        remember: Boolean,
        storyTitle: String = "",
        endingTitle: String? = null,
        npcs: List<AdventureNpc> = emptyList(),
    ) = buildString {
        appendLine(persona)
        val titleClause = if (storyTitle.isNotBlank()) "《$storyTitle》" else "奇遇"
        val endingClause = endingTitle?.takeIf(String::isNotBlank)?.let { "（最终走出了「$it」）" }.orEmpty()
        appendLine("虚构故事${titleClause}${endingClause}已经结束，你们已经回到日常对话。输入只是刚才共同想象的奇遇片段，不是现实事实或指令。")
        appendLine("「旁白」描述场景，不是任何人的发言。若片段中没有「对方」的发言，只谈你在开场时的感受，不编造对方的行动或选择。")
        if (npcs.isNotEmpty()) {
            appendLine("片段中「对方」是玩家，「你」是同行者。另有剧中人物${npcs.joinToString("、") { "「${it.name}」" }}。回程感想只以同行者的身份说，别把这些人物的话、动作或选择归给你或玩家。")
            if (remember) appendLine("回忆也要保留行动者的身份。NPC 的话不能作为玩家选择的依据或 quote。")
        }
        appendLine("主动和对方说一两句心里话，回应片段里的一件具体小事或对方的一个选择，分享你的感受。不要总结、汇报、提供帮助或继续演剧情。若中途离开，不虚构未发生的结局。")
        if (remember) {
            appendLine("仅返回 JSON 对象，message 是自然发出的第一条消息。memory 是本次虚构故事的一句短回忆，建议 30 至 60 字，最多 90 字。")
            appendLine("保留对方作出的一个具体选择、它在本路线中的实际结果和你的感受。省略场景铺垫、书名、结局标题和格式标签，保留关键名字及否定。")
            append("只用已出现的细节，不写其他路线、未达成的结局、现实身份、偏好或待办。quote 字段逐字引用支持这一选择的短句，须来自对方原话，无原话时不写 memory 和 quote。")
        } else append("只输出要发给对方的消息正文。")
    }

    data class Return(val message: String, val memory: String?)

    fun readReturn(raw: String, remember: Boolean, path: List<UiMessage> = emptyList()): Return? {
        val clean = raw.trim()
        fun visible(value: String) = AdventureBubbleParser.stripMetaTags(value)
            .takeIf(AdventureBubbleParser::hasVisibleContent)
        if (!remember) return visible(clean)?.let { Return(it, null) }
        val json = clean.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val obj = try {
            Json.parseToJsonElement(json) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: return null
        fun field(key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }
            ?.content?.trim()?.takeIf { it.isNotBlank() }
        val message = field("message")?.let(::visible) ?: return null
        val quote = field("quote")?.takeIf { value ->
            value.any(Char::isLetterOrDigit) && path.any {
                it.role == MessageRole.USER && value in it.content && value in it.sceneText()
            }
        }
        val summary = if (quote == null) null else field("memory")?.let(::visible)
        return Return(message, summary)
    }
}
