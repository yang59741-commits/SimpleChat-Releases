package com.simplechat.app.media

import androidx.annotation.StringRes
import com.simplechat.app.R
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.MessageStatus
import com.simplechat.app.ui.chat.UiMessage
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * 豆包端到端实时语音通话协议（Seeduplex `1.2.6.1`）。
 *
 * 与英语阅读项目中的 `realtime_provider.py` / `realtime_bridge.py` 保持一致的端点、
 * 音频规格、控制指令与事件状态机，音色直接复用普通聊天的 `MediaConfig.speechApiKey`
 * 与 `MediaConfig.speakerId`。
 */
internal enum class RealtimeControl(val eventType: String) {
    PAUSE("input_audio_mute.commit"),
    RESUME("input_audio_unmute.commit"),
    COMMIT("input_audio_buffer.commit"),
    INTERRUPT("response.cancel"),
    END("session.close"),
}

internal data class RealtimeDialogTurn(
    val role: String,
    val text: String,
)

internal data class RealtimeUsage(
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val totalTokens: Int = 0,
)

internal sealed interface RealtimeAction {
    sealed interface CompletedTurn : RealtimeAction
    data object SessionReady : RealtimeAction
    data object SessionClosed : RealtimeAction
    data class UserSpeakingChanged(val speaking: Boolean) : RealtimeAction
    data class UserPartial(val text: String) : RealtimeAction
    data class UserTurnDone(val providerId: String, val text: String) : CompletedTurn
    data class ImageAccepted(val itemId: String) : RealtimeAction
    data class AssistantPartial(val providerId: String, val text: String) : RealtimeAction
    data class AssistantTurnDone(
        val providerId: String,
        val questionId: String?,
        val text: String,
        val interrupted: Boolean,
    ) : CompletedTurn
    data class ClearAudio(val epoch: Int) : RealtimeAction
    data class PlayAudio(val pcm24k: ByteArray, val epoch: Int) : RealtimeAction
    data class AssistantSpeakingChanged(val speaking: Boolean) : RealtimeAction
    data class UsageUpdated(val usage: RealtimeUsage) : RealtimeAction
    data class ProtocolError(
        @StringRes val messageRes: Int,
        val sourceEventId: String? = null,
        val namesVisualEvent: Boolean = false,
    ) : RealtimeAction
}

internal object DoubaoRealtimeProtocol {
    const val URL = "wss://openspeech.bytedance.com/api/v3/duplex/realtime/dialogue"
    const val MODEL = "1.2.6.1"
    const val MODEL_LABEL = "doubao-realtime-$MODEL"
    const val INPUT_SAMPLE_RATE = 16_000
    const val OUTPUT_SAMPLE_RATE = 24_000
    const val INPUT_PACKET_BYTES = 640
    const val MAX_MESSAGE_BYTES = 1024 * 1024
    const val MAX_AUDIO_DELTA_BYTES = 512 * 1024
    const val MAX_HISTORY_PAIRS = 10
    const val MAX_HISTORY_TURN_CHARS = 800
    const val MAX_INSTRUCTIONS_CHARS = 12_000
    const val USER_TRANSCRIPT_LIMIT = 8_000
    const val ASSISTANT_TEXT_LIMIT = 12_000

    fun validateCredentials(apiKey: String, speakerId: String) {
        mediaRequire(
            '\r' !in apiKey && '\n' !in apiKey && '\r' !in speakerId && '\n' !in speakerId,
            R.string.voicechat_need_config,
        )
        val key = apiKey.trim()
        val speaker = speakerId.trim()
        mediaRequire(key.isNotEmpty() && speaker.isNotEmpty(), R.string.voicechat_need_config)
        mediaRequire(key.all { it.code in 32..126 }, R.string.media_err_key_format)
    }

    fun validateInstructions(instructions: String): String {
        val trimmed = instructions.trim().take(MAX_INSTRUCTIONS_CHARS)
        mediaRequire(trimmed.isNotEmpty(), R.string.voicechat_err_instructions)
        return trimmed
    }

    fun validateHistory(history: List<RealtimeDialogTurn>): List<RealtimeDialogTurn> {
        if (history.isEmpty()) return emptyList()
        mediaRequire(history.size % 2 == 0, R.string.voicechat_err_history)
        val window = history.takeLast(MAX_HISTORY_PAIRS * 2)
        return window.mapIndexed { index, turn ->
            val expected = if (index % 2 == 0) "user" else "assistant"
            mediaRequire(turn.role == expected, R.string.voicechat_err_history)
            RealtimeDialogTurn(expected, turn.text)
        }
    }

    /**
     * 从当前会话的活跃路径中提取最近至多 10 组完整问答作为 `dialog_context`。
     * 过滤掉未完成、出错、空白或纯贴纸消息，保证交替的 `user` / `assistant` 成对结构。
     */
    fun extractDialogContext(messages: List<UiMessage>): List<RealtimeDialogTurn> {
        val pairs = mutableListOf<Pair<RealtimeDialogTurn, RealtimeDialogTurn>>()
        var pendingUser: RealtimeDialogTurn? = null
        for (message in messages) {
            val cleaned = AlieStickers.withoutStickers(message.content, streaming = false).trim()
            if (message.role == MessageRole.USER) {
                pendingUser = if (cleaned.isNotEmpty()) {
                    RealtimeDialogTurn("user", cleaned.take(MAX_HISTORY_TURN_CHARS))
                } else {
                    null
                }
            } else if (pendingUser != null) {
                if (message.status == MessageStatus.DONE && cleaned.isNotEmpty()) {
                    pairs += pendingUser to RealtimeDialogTurn("assistant", cleaned.take(MAX_HISTORY_TURN_CHARS))
                }
                pendingUser = null
            }
        }
        return pairs.takeLast(MAX_HISTORY_PAIRS).flatMap { listOf(it.first, it.second) }
    }

    fun buildSessionCreateJson(
        speakerId: String,
        instructions: String,
        history: List<RealtimeDialogTurn> = emptyList(),
        eventId: String = UUID.randomUUID().toString(),
    ): String {
        mediaRequire('\r' !in speakerId && '\n' !in speakerId, R.string.voicechat_need_config)
        val speaker = speakerId.trim()
        mediaRequire(speaker.isNotEmpty(), R.string.voicechat_need_config)
        val validInstructions = validateInstructions(instructions)
        val validHistory = validateHistory(history)
        val payload = buildJsonObject {
            put("event_id", eventId)
            put("type", "session.create")
            putJsonObject("session") {
                put("model", MODEL)
                put("instructions", validInstructions)
                putJsonObject("audio") {
                    putJsonObject("input") {
                        putJsonObject("format") {
                            put("type", "pcm")
                            put("rate", INPUT_SAMPLE_RATE)
                        }
                    }
                    putJsonObject("output") {
                        putJsonObject("format") {
                            put("type", "pcm_s16le")
                            put("rate", OUTPUT_SAMPLE_RATE)
                        }
                        put("voice", speaker)
                    }
                }
            }
            if (validHistory.isNotEmpty()) {
                putJsonObject("extension") {
                    putJsonObject("dialog") {
                        putJsonArray("dialog_context") {
                            for (turn in validHistory) {
                                addJsonObject {
                                    put("role", turn.role)
                                    put("text", turn.text)
                                }
                            }
                        }
                    }
                }
            }
        }
        return encodeBounded(payload)
    }

    fun buildAudioAppendJson(
        pcm: ByteArray,
        eventId: String = UUID.randomUUID().toString(),
    ): String {
        mediaRequire(pcm.size == INPUT_PACKET_BYTES, R.string.voicechat_err_packet)
        val payload = buildJsonObject {
            put("event_id", eventId)
            put("type", "input_audio_buffer.append")
            put("audio", Base64.getEncoder().encodeToString(pcm))
        }
        return encodeBounded(payload)
    }

    fun buildControlJson(
        control: RealtimeControl,
        eventId: String = UUID.randomUUID().toString(),
    ): String {
        val payload = buildJsonObject {
            put("event_id", eventId)
            put("type", control.eventType)
        }
        return encodeBounded(payload)
    }

    /** 实时通话中「拍给 TA 看」视觉桥接：把视觉模型的画面转译拼成口语化用户上下文。 */
    fun formatVoiceVisionPrompt(description: String): String {
        val cleaned = description.trim().replace(Regex("\\s+"), " ").take(600)
        return "【用户刚刚在语音通话中拍了一张照片给你看，你看到的画面内容如下】$cleaned。请结合你看到的画面，用自然、简短的口语立刻回应用户。"
    }

    /** 若上游会话不支持运行时文本事件而需要无缝重连，把画面描述并入 instructions，保持 dialog_context 严格成对。 */
    fun appendVisualContext(baseInstructions: String, description: String): String {
        val cleaned = description.trim().replace(Regex("\\s+"), " ").take(500)
        if (cleaned.isEmpty()) return baseInstructions.take(MAX_INSTRUCTIONS_CHARS)
        val block = "\n\n【刚刚看到的画面】用户刚刚在语音通话中拍了一张照片给你看：$cleaned。请自然地结合你看到的画面与用户聊一聊。"
        val budget = (MAX_INSTRUCTIONS_CHARS - block.length).coerceAtLeast(200)
        return (baseInstructions.trim().take(budget) + block).take(MAX_INSTRUCTIONS_CHARS)
    }

    /** 构造 OpenAI-Realtime 风格的运行时用户文本注入帧（用于通话中注入视觉观察结果）。 */
    fun buildUserTextItemJson(
        text: String,
        itemId: String,
        eventId: String = UUID.randomUUID().toString(),
    ): String {
        val cleaned = text.trim().take(1_200)
        mediaRequire(cleaned.isNotEmpty(), R.string.voicechat_err_protocol)
        val payload = buildJsonObject {
            put("event_id", eventId)
            put("type", "conversation.item.create")
            putJsonObject("item") {
                put("id", itemId)
                put("type", "message")
                put("role", "user")
                putJsonArray("content") {
                    addJsonObject {
                        put("type", "input_text")
                        put("text", cleaned)
                    }
                }
            }
        }
        return encodeBounded(payload)
    }

    fun buildResponseCreateJson(eventId: String = UUID.randomUUID().toString()): String {
        val payload = buildJsonObject {
            put("event_id", eventId)
            put("type", "response.create")
        }
        return encodeBounded(payload)
    }

    private fun encodeBounded(payload: JsonObject): String {
        val text = payload.toString()
        mediaRequire(text.toByteArray(Charsets.UTF_8).size <= MAX_MESSAGE_BYTES, R.string.voicechat_err_message_too_large)
        return text
    }
}
