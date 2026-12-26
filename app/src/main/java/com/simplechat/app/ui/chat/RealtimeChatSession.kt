package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.media.DoubaoRealtimeProtocol
import com.simplechat.app.media.RealtimeDialogTurn
import com.simplechat.app.memory.VoiceMemoryExtractor
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val VOICE_IMAGE_DESCRIPTION = "\n（画面描述："

/** 通话照片在历史记录里沿用 USER 角色，识图结果不作为下一轮提取的用户原话。 */
internal fun UiMessage.isVoiceImageDescription(): Boolean =
    attachments.any { it.isImage } && VOICE_IMAGE_DESCRIPTION in content

/** The owner of one call's writes, including the last turn delivered during hangup. */
internal class RealtimeChatSession(
    val instructions: String,
    val history: List<RealtimeDialogTurn>,
    private val repository: ChatRepository,
    private val resolveConversation: suspend () -> String,
    private val onMessage: (String, UiMessage, Boolean) -> Unit,
    private val onWriteError: (Exception) -> Unit,
    private val onFinished: suspend (String, List<VoiceMemoryExtractor.Turn>) -> Unit,
) {
    val callId: String = UUID.randomUUID().toString()
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val writeLock = Mutex()
    private val pendingWrites = Job(scope.coroutineContext[Job])
    private val transcript = linkedMapOf<String, VoiceMemoryExtractor.Turn>()
    @Volatile private var latestVisualDescription: String = ""
    private var conversationId: String? = null
    private var finished = false
    private var photoJob: Job? = null

    fun launchPhoto(block: suspend () -> Unit): Job? {
        if (finished) return null
        return scope.launch { block() }.also { photoJob = it }
    }

    fun currentInstructions(): String =
        if (latestVisualDescription.isBlank()) instructions
        else DoubaoRealtimeProtocol.appendVisualContext(instructions, latestVisualDescription)

    fun currentHistory(): List<RealtimeDialogTurn> {
        val base = history.toMutableList()
        var pendingUser: RealtimeDialogTurn? = null
        for (turn in transcript.values) {
            if (turn.role == "user" || turn.role == "visual") {
                pendingUser = RealtimeDialogTurn("user", turn.text.take(DoubaoRealtimeProtocol.MAX_HISTORY_TURN_CHARS))
            } else if (turn.role == "assistant" && pendingUser != null && turn.text.isNotBlank()) {
                base += pendingUser
                base += RealtimeDialogTurn("assistant", turn.text.take(DoubaoRealtimeProtocol.MAX_HISTORY_TURN_CHARS))
                pendingUser = null
            }
        }
        return base.takeLast(DoubaoRealtimeProtocol.MAX_HISTORY_PAIRS * 2)
    }

    /** 把通话中「拍给 TA 看」的照片与视觉画面说明写入真实对话记录，并记为最新画面上下文。 */
    suspend fun recordImageTurn(
        attachment: Attachment,
        caption: String,
        visionDescription: String,
    ): UiMessage? {
        if (finished) return null
        return writeLock.withLock {
            if (finished) return@withLock null
            try {
                val id = conversationId ?: resolveConversation().also { conversationId = it }
                val desc = visionDescription.trim()
                val storedText = buildString {
                    append(caption.trim().ifEmpty { "拍了一张照片给你看" })
                    if (desc.isNotEmpty()) {
                        append(VOICE_IMAGE_DESCRIPTION)
                        append(desc.take(300))
                        append("）")
                    }
                }
                val message = repository.appendUserMessage(id, storedText, listOf(attachment))
                latestVisualDescription = desc
                // AI 识图结果标记为 visual 而非 user，避免语音记忆提取误把拍到的第三方/OCR 文本当作用户原话。
                transcript[message.id] = VoiceMemoryExtractor.Turn(
                    role = "visual",
                    text = storedText,
                    messageId = message.id,
                )
                onMessage(id, message, true)
                message
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onWriteError(error)
                null
            }
        }
    }

    fun recordTurn(
        role: MessageRole,
        providerId: String,
        text: String,
        interrupted: Boolean,
        parentProviderId: String?,
        sessionTurnIds: MutableMap<Pair<MessageRole, String>, String>,
    ) {
        val cleaned = text.trim()
        if (finished || cleaned.isEmpty()) return
        scope.launch(pendingWrites) {
            writeLock.withLock {
                try {
                    val id = conversationId ?: resolveConversation().also { conversationId = it }
                    val status = if (role == MessageRole.ASSISTANT && interrupted) MessageStatus.STOPPED else MessageStatus.DONE
                    val key = role to providerId
                    val existingId = sessionTurnIds[key]
                    val message = when {
                        existingId != null -> repository.updateRealtimeMessage(id, existingId, cleaned, status) ?: return@withLock
                        role == MessageRole.USER -> repository.appendUserMessage(id, cleaned)
                        else -> repository.appendRealtimeAssistantMessage(
                            conversationId = id,
                            parentId = parentProviderId?.let { sessionTurnIds[MessageRole.USER to it] },
                            content = cleaned,
                            status = status,
                            model = DoubaoRealtimeProtocol.MODEL_LABEL,
                        )
                    }
                    sessionTurnIds[key] = message.id
                    transcript[message.id] = VoiceMemoryExtractor.Turn(
                        role = if (role == MessageRole.USER) "user" else "assistant",
                        text = cleaned,
                        messageId = message.id,
                    )
                    onMessage(id, message, existingId == null)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onWriteError(error)
                }
            }
        }
    }

    fun finish() {
        if (finished) return
        finished = true
        photoJob?.cancel()
        pendingWrites.complete()
        scope.launch {
            try {
                pendingWrites.join()
                photoJob?.join()
                val turns = writeLock.withLock { transcript.values.toList() }
                conversationId?.let { onFinished(it, turns) }
            } finally {
                scope.cancel()
            }
        }
    }
}
