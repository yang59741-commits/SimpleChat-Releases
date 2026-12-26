package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.Res
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.DoubaoRealtimeProtocol
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.notes.PostTurnStickyNoteExtractor
import com.simplechat.app.notes.StickyNoteContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext

/** 接通时固定会话、人格和记忆权限。通话写入及挂断收尾由 [RealtimeChatSession] 管理。 */
internal class ChatVoiceCalls(private val chat: ChatSession) {
    private val currentConversationId get() = chat.currentConversationId
    private val messages = chat.messages
    private val settings get() = chat.configuration.settings
    private val stored get() = chat.configuration.stored

    suspend fun prepareRealtimeSession(assistantName: String): RealtimeChatSession {
        chat.conversations.awaitVoiceNavigation()

        val originId = currentConversationId
        val draftPaused = chat.memory.draftConversationMemoryPaused
        val conversationPaused = originId?.let(chat.memory::isMemoryPaused) ?: draftPaused
        val connection = stored
        val auxiliary = connection.auxiliaryConnection()
        val preferences = settings
        val resolveConversation = chat.conversations.voiceConversationResolver(
            originId, preferences, chat.configuration.providerKind, draftPaused,
        )
        val history = DoubaoRealtimeProtocol.extractDialogContext(messages.toList())
        val persona = preferences.composedSystemPrompt(chat.configuration.presets)
        val medication = chat.medication.medicationPrompt(originId)
        val summary = chat.compaction.active?.summary?.trim()?.takeIf { it.isNotEmpty() }?.let { "此前对话摘要：\n$it" }
        val voiceGuide = if (persona.isBlank()) {
            "你是${assistantName}，正在与用户进行实时语音通话。请用自然、亲切、简短流畅的口语交流，不要输出 Markdown 格式、列表符号、网址或贴纸标记。"
        } else {
            "当前正在与用户进行实时语音通话。请保持以上角色设定，用自然、简短流畅的口语回应，不要输出 Markdown 格式、列表符号、网址或贴纸标记。"
        }
        val voiceMemory = if (conversationPaused) "" else chat.memoryEngine.voiceContext(originId.orEmpty(), connection.splashBirthday)
        val instructions = listOfNotNull(persona, voiceMemory, summary, medication, voiceGuide)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
            .take(DoubaoRealtimeProtocol.MAX_INSTRUCTIONS_CHARS)
        return RealtimeChatSession(
            instructions = instructions,
            history = history,
            repository = chat.repository,
            resolveConversation = resolveConversation,
            onMessage = { id, message, inserted ->
                if (currentConversationId == id) {
                    val index = messages.indexOfFirst { it.id == message.id }
                    if (index >= 0) messages[index] = message else if (inserted) messages += message
                }
            },
            onWriteError = { chat.banner = it.userMessage() },
            onFinished = { id, turns ->
                val isRoleplay = preferences.mode == ConversationMode.ROLEPLAY
                if (!conversationPaused && !isRoleplay && auxiliary != null) {
                    val auxModel = auxiliary.auxiliaryModel()
                    supervisorScope {
                        launch {
                            chat.memory.extractVoiceMemory(id, turns, auxiliary, auxModel)
                        }
                        val noteStore = chat.stickyNoteStore
                        if (noteStore != null &&
                            StickyNoteContext.isAllowedForTurn(
                                memoryPaused = conversationPaused,
                                roleplay = isRoleplay,
                                isContinuation = false,
                            ) &&
                            PostTurnStickyNoteExtractor.hasFuturePlanCueInTranscript(turns)
                        ) {
                            launch {
                                PostTurnStickyNoteExtractor.extractFromVoiceTranscript(
                                    store = noteStore,
                                    chatApi = chat.chatApi,
                                    connection = auxiliary,
                                    model = auxModel,
                                    openCodeSessionId = chat.openCodeSessionId,
                                    conversationId = id,
                                    transcript = turns,
                                    contextCapTokens = chat.context.effectiveContextCapTokensFor(id),
                                    canCommit = {
                                        !chat.memory.isMemoryPaused(id) &&
                                            runCatching { chat.repository.findConversation(id) }
                                                .getOrNull()
                                                ?.let { it.mode != ConversationMode.ROLEPLAY.name } == true &&
                                            runCatching { id !in chat.memoryStore.read().pausedConversationIds }
                                                .getOrDefault(false)
                                    },
                                )
                            }
                        }
                    }
                }
            },
        )
    }

    /**
     * 语音通话中「拍给 TA 看」视觉桥接：
     * 优先走用户单独配置的 `visionModel`；若未单独配置且当前对话是 OpenAI 兼容通道则回退使用当前主模型。
     */
    suspend fun describeImageForVoiceCall(image: Attachment): String {
        val mediaConfig = withContext(Dispatchers.IO) { chat.mediaConfigStore.flow.first() }
        val prompt = Res.get(R.string.voicechat_vision_prompt)
        val currentStored = stored
        val effectiveConfig = when {
            mediaConfig.visionApiKey.isNotBlank() && mediaConfig.visionModel.isNotBlank() -> mediaConfig
            currentStored.hasKey && currentStored.resolvedApiStyle == ApiStyle.OPENAI && settings.model.supportsVision -> mediaConfig.copy(
                visionBaseUrl = currentStored.baseUrl,
                visionApiKey = chat.chatApi.preferredKey(currentStored.activeCredentials()),
                visionModel = currentStored.modelId,
            )
            else -> throw AppTextException(R.string.voicechat_vision_need_config)
        }
        return chat.mediaApi.describeImage(effectiveConfig, prompt, image)
    }
}
