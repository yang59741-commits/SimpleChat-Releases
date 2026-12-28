package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBubbleParser
import com.simplechat.app.adventure.AdventureChoice
import com.simplechat.app.adventure.AdventureOption
import com.simplechat.app.adventure.YiHuiMemory
import com.simplechat.app.adventure.YiHuiStory
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.userMessage
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.requestPlainText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun ChatSession.adventureConnection(id: String?): StoredSettings {
    configuration.initialSettingsReady.await()
    configuration.modelSelectionJob?.join()
    val connection = configuration.settingsForConversation(id)
        ?: throw AppTextException(R.string.chat_reply_connection_missing)
    if (!connection.hasKey && configuration.providerKind != ProviderKind.OPENCODE_GO) {
        throw AppTextException(R.string.error_no_api_key)
    }
    return connection
}

/** 书外称呼用于开场和遮蔽人设，真正的相认线索只在第二次登顶时本地筛选。 */
internal suspend fun ChatSession.yiHuiMemory(
    id: String?,
    actor: String,
    profile: String,
    path: List<UiMessage>,
    summit: YiHuiReading? = null,
): YiHuiMemory {
    val openedAt = path.firstOrNull()?.createdAt ?: System.currentTimeMillis()
    val paused = id?.let(memory::isMemoryPaused) ?: memory.draftConversationMemoryPaused
    val active = if (paused || !memory.currentMemoryEnabled) null else try {
        memoryStore.read().takeIf { it.enabled && id !in it.pausedConversationIds }
    } catch (error: AppTextException) {
        if (id == currentConversationId) banner = error.userMessage()
        null
    }
    val archived = if (active == null) emptyList() else try {
        memoryStore.readWarehouse().entries
    } catch (error: AppTextException) {
        if (id == currentConversationId) banner = error.userMessage()
        emptyList()
    }
    val goal = medicationStore.read().takeIf { it.privacyEnabled }?.projectName?.trim()
    return withContext(Dispatchers.Default) {
        YiHuiMemory.find(
            active, actor, profile, openedAt, needEvent = summit != null, warehouse = archived,
            spoken = if (active != null && summit != null) summit.spokenByHui(path) else emptyList(),
            privateGoal = goal,
        )
    }
}

internal fun YiHuiReading.choice(memory: YiHuiMemory) = when (scene) {
    YiHuiScene.CAFE -> YiHuiStory.cafe.takeIf { rewind == null && suggestions == null }
    YiHuiScene.SUMMIT -> if (capGiven) null else YiHuiStory.summit(memory)
    else -> null
}

private val makingWish = Regex("许(?:下|了|完|个|一|心|的){0,4}愿|许(?:完|好)了|希望|但愿|愿我们|我愿|重新认识|还会.{0,6}(?:喜欢|爱我)|再爱上")
private val postponeWish = Regex("先不许|别许|还没许|不想许|等一等|等一下|你许|许什么愿|怎么许愿|再许一个吗")

/** 只有需要确定过场或分支的回答才走整页提交。其它建议与手写消息一样自由演出。 */
internal fun YiHuiReading.pageForInput(text: String): AdventureOption? {
    val lines = suggestions?.lines.orEmpty()
    return when {
        scene == YiHuiScene.WISH && (text in lines ||
            makingWish.containsMatchIn(text) && !postponeWish.containsMatchIn(text)) -> AdventureOption(text, "rewound")
        scene == YiHuiScene.CAFE && lines.size == 2 && text in lines ->
            AdventureOption(text, if (text == lines.first()) "branch_a" else "branch_b")
        else -> null
    }
}

internal fun yiHuiPageText(option: AdventureOption, raw: String): String? {
    val reply = AdventureBubbleParser.stripMetaTags(raw).takeIf(AdventureBubbleParser::hasVisibleContent) ?: return null
    return buildString {
        if (option.nodeId == "rewound") appendLine(YiHuiStory.rewindPage)
        appendLine(reply)
        if (option.nodeId == "rewound") {
            for (line in AdventureBubbleParser.controls(raw).directions) appendLine("【伊选：$line】")
        }
        append("[NODE:${option.nodeId}]")
    }
}

internal suspend fun ChatSession.yiHuiChoice(reading: YiHuiReading): AdventureChoice? {
    if (reading.scene != YiHuiScene.SUMMIT || reading.capGiven) return reading.choice(YiHuiMemory())
    val companion = configuration.stored.resolvedAssistantName(Res.get(R.string.assistant_default_name))
    val profile = configuration.settings.composedSystemPrompt(configuration.presets)
    return reading.choice(yiHuiMemory(currentConversationId, companion, profile, messages.toList(), reading))
}

/** 取得完整回应后才写入选择与书页。用户未选择的相认线索不进入请求。 */
internal suspend fun ChatSession.performYiHuiChoice(
    id: String, path: List<UiMessage>, option: AdventureOption,
): String {
    val connection = adventureConnection(id)
    val actor = connection.resolvedAssistantName(Res.get(R.string.assistant_default_name))
    val settings = configuration.settings
    val profile = settings.composedSystemPrompt(configuration.presets)
    val reading = readYiHui(path)
    val memory = yiHuiMemory(id, actor, profile, path, reading.takeIf { it.scene == YiHuiScene.SUMMIT })
    if (reading.pageForInput(option.text) != option && reading.choice(memory)?.options?.contains(option) != true) {
        throw AppTextException(R.string.adventure_retry)
    }
    val user = if (option.nodeId == "rewound") {
        "伊刚才默默许愿：${option.text}\n这段倒流由书页呈现：\n${YiHuiStory.rewindPage}\n请从荟看向伊的那一刻接起。"
    } else {
        val scene = AdventureStory.transcript(reading.bookPath(path).takeLast(30), yiHui = true)
        "刚才的情景：\n$scene\n\n伊此刻的回应：${option.text}"
    }
    val raw = chatApi.requestPlainText(
        stored = connection,
        model = settings.model,
        openCodeSessionId = openCodeSessionId,
        systemPrompt = yiHuiPrompt(actor, profile, reading, memory, option),
        userPrompt = user,
        maxTokens = 1536,
        temperature = 0.85,
    )
    return raw?.let { yiHuiPageText(option, it) } ?: throw AppTextException(R.string.adventure_retry)
}
