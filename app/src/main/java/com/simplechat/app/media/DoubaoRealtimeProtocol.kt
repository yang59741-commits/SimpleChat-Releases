package com.simplechat.app.media

import androidx.annotation.StringRes
import com.simplechat.app.R
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.MessageStatus
import com.simplechat.app.ui.chat.UiMessage
import java.util.Base64
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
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
    data class ProtocolError(@StringRes val messageRes: Int) : RealtimeAction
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

    private fun encodeBounded(payload: JsonObject): String {
        val text = payload.toString()
        mediaRequire(text.toByteArray(Charsets.UTF_8).size <= MAX_MESSAGE_BYTES, R.string.voicechat_err_message_too_large)
        return text
    }
}

/**
 * 纯状态机：解析豆包 Seeduplex 下行事件并维护打断、音频归属、字幕与用量状态。
 *
 * 刻意与 WebSocket 和 Android 音频解耦，所有协议边角行为均可直接在 JVM 单测中覆盖。
 */
internal class DoubaoRealtimeReducer {
    private data class AudioTurn(val responseId: String, val questionId: String) {
        val anonymous get() = responseId.isEmpty() && questionId.isEmpty()

        fun matches(frame: AudioTurn): Boolean {
            if (frame.anonymous) return true
            if (responseId.isNotEmpty() && frame.responseId.isNotEmpty() && responseId != frame.responseId) return false
            if (questionId.isNotEmpty() && frame.questionId.isNotEmpty() && questionId != frame.questionId) return false
            return (responseId.isNotEmpty() && responseId == frame.responseId) ||
                (questionId.isNotEmpty() && questionId == frame.questionId)
        }
    }

    var isReady: Boolean = false
        private set
    var isPaused: Boolean = false
        private set
    var isEnding: Boolean = false
        private set
    var isClosedCleanly: Boolean = false
        private set
    var audioEpoch: Int = 0
        private set

    private var currentQuestion: String = ""
    private var activeResponse: String = ""
    private var activeAudio: AudioTurn? = null
    private val overlappingRejectedAudio = mutableSetOf<AudioTurn>()
    private var requireIdentifiedAudio: Boolean = false
    private var syntheticUserSeq: Int = 0
    private val partials = LinkedHashMap<String, String>()
    private val responseQuestions = LinkedHashMap<String, String>()
    private val completedTextResponses = HashSet<String>()
    private val blockedResponses = HashSet<String>()
    private val blockedQuestions = HashSet<String>()
    private var usage = RealtimeUsage()

    fun onLocalPause(): List<RealtimeAction> {
        isPaused = true
        val actions = mutableListOf<RealtimeAction>()
        interruptInto(actions)
        actions += RealtimeAction.UserSpeakingChanged(false)
        actions += RealtimeAction.UserPartial("")
        return actions
    }

    fun onLocalResume() {
        isPaused = false
    }

    fun onLocalInterrupt(): List<RealtimeAction> {
        val actions = mutableListOf<RealtimeAction>()
        interruptInto(actions)
        return actions
    }

    fun onLocalEnd(): List<RealtimeAction> {
        isEnding = true
        val actions = mutableListOf<RealtimeAction>()
        clearInto(actions)
        actions += RealtimeAction.UserSpeakingChanged(false)
        return actions
    }

    fun onServerMessage(raw: String): List<RealtimeAction> {
        if (raw.isEmpty() || raw.toByteArray(Charsets.UTF_8).size > DoubaoRealtimeProtocol.MAX_MESSAGE_BYTES) {
            return listOf(RealtimeAction.ProtocolError(R.string.voicechat_err_protocol))
        }
        val event = try {
            Json.parseToJsonElement(raw).jsonObject
        } catch (_: Exception) {
            return listOf(RealtimeAction.ProtocolError(R.string.voicechat_err_protocol))
        }
        val kind = event.stringOrNull("type")
            ?: return listOf(RealtimeAction.ProtocolError(R.string.voicechat_err_protocol))

        val actions = mutableListOf<RealtimeAction>()
        when (kind) {
            "error" -> actions += RealtimeAction.ProtocolError(R.string.voicechat_err_server)
            "session.created" -> {
                isReady = true
                actions += RealtimeAction.SessionReady
            }
            "session.closed" -> {
                isEnding = true
                isClosedCleanly = true
                clearInto(actions)
                actions += RealtimeAction.UserSpeakingChanged(false)
                actions += RealtimeAction.SessionClosed
            }
            "conversation.item.input_audio_transcription.started" -> {
                interruptInto(actions)
                actions += RealtimeAction.UserSpeakingChanged(true)
            }
            "conversation.item.input_audio_transcription.delta" -> {
                val text = event.stringOrEmpty("delta").take(DoubaoRealtimeProtocol.USER_TRANSCRIPT_LIMIT)
                actions += RealtimeAction.UserPartial(text)
            }
            "conversation.item.input_audio_transcription.completed" -> {
                // 真实上游使用 text，文档示例使用 transcript，两字段均兼容。
                val text = (event.stringOrNull("text")?.takeIf { it.isNotEmpty() }
                    ?: event.stringOrNull("transcript").orEmpty())
                    .trim()
                    .take(DoubaoRealtimeProtocol.USER_TRANSCRIPT_LIMIT)
                val identifier = event.stringOrNull("item_id")?.trim().orEmpty()
                    .ifEmpty { "user-${++syntheticUserSeq}" }
                actions += RealtimeAction.UserSpeakingChanged(false)
                actions += RealtimeAction.UserPartial("")
                if (text.isNotEmpty()) {
                    currentQuestion = identifier
                    actions += RealtimeAction.UserTurnDone(identifier, text)
                }
            }
            "response.output_text.delta", "response.output_text.done" -> {
                val responseId = event.stringOrEmpty("response_id")
                val questionId = event.stringOrEmpty("question_id")
                if (responseId.isEmpty() || responseId in blockedResponses || questionId in blockedQuestions) {
                    return actions
                }
                activeResponse = responseId
                if (questionId.isNotEmpty()) {
                    responseQuestions[responseId] = questionId
                }
                if (kind == "response.output_text.delta") {
                    val combined = (partials[responseId].orEmpty() + event.stringOrEmpty("delta"))
                        .take(DoubaoRealtimeProtocol.ASSISTANT_TEXT_LIMIT)
                    partials[responseId] = combined
                    actions += RealtimeAction.AssistantPartial(responseId, combined)
                } else {
                    val finalText = (event.stringOrNull("text")?.takeIf { it.isNotEmpty() }
                        ?: partials[responseId].orEmpty())
                        .trim()
                        .take(DoubaoRealtimeProtocol.ASSISTANT_TEXT_LIMIT)
                    partials[responseId] = finalText
                    completedTextResponses += responseId
                    if (finalText.isNotEmpty()) {
                        val resolvedQuestion = questionId.ifEmpty { responseQuestions[responseId] ?: currentQuestion }
                            .ifEmpty { null }
                        actions += RealtimeAction.AssistantTurnDone(
                            providerId = responseId,
                            questionId = resolvedQuestion,
                            text = finalText,
                            interrupted = false,
                        )
                    }
                }
            }
            "response.output_audio.started" -> {
                val responseId = event.stringOrEmpty("response_id")
                val questionId = event.stringOrEmpty("question_id")
                val allowed = !isEnding &&
                    !isPaused &&
                    responseId !in blockedResponses &&
                    questionId !in blockedQuestions &&
                    (questionId.isEmpty() || currentQuestion.isEmpty() || questionId == currentQuestion) &&
                    (!requireIdentifiedAudio || (responseId.isNotEmpty() && questionId.isNotEmpty()))
                if (allowed) {
                    activeAudio = AudioTurn(responseId.ifEmpty { activeResponse }, questionId.ifEmpty { currentQuestion })
                    overlappingRejectedAudio.clear()
                    actions += RealtimeAction.AssistantSpeakingChanged(true)
                } else if (activeAudio != null) {
                    // 旧流也会发送匿名 PCM；重叠期间只播放能归属到当前轮的分片。
                    overlappingRejectedAudio += AudioTurn(responseId, questionId)
                }
            }
            "response.output_audio.delta" -> {
                val frame = event.audioTurn()
                if (activeAudio?.matches(frame) == true && overlappingRejectedAudio.none { it.matches(frame) }) {
                    val encoded = event.stringOrEmpty("delta")
                    val decoded = try {
                        Base64.getDecoder().decode(encoded)
                    } catch (_: IllegalArgumentException) {
                        return listOf(RealtimeAction.ProtocolError(R.string.voicechat_err_protocol))
                    }
                    if (decoded.size % 2 != 0 || decoded.size > DoubaoRealtimeProtocol.MAX_AUDIO_DELTA_BYTES) {
                        return listOf(RealtimeAction.ProtocolError(R.string.voicechat_err_protocol))
                    }
                    if (decoded.isNotEmpty()) {
                        actions += RealtimeAction.PlayAudio(decoded, audioEpoch)
                    }
                }
            }
            "response.output_audio.done" -> {
                val frame = event.audioTurn()
                val active = activeAudio
                val rejected = overlappingRejectedAudio.filter { it.matches(frame) }
                if (rejected.isNotEmpty()) {
                    if (!frame.anonymous && active?.matches(frame) != true && rejected.size == 1) {
                        overlappingRejectedAudio.remove(rejected.single())
                    }
                } else if (active != null && active.matches(frame)) {
                    if (active.responseId == activeResponse) activeResponse = ""
                    activeAudio = null
                    overlappingRejectedAudio.clear()
                    actions += RealtimeAction.AssistantSpeakingChanged(false)
                }
            }
            "response.done" -> {
                val responseObj = event["response"] as? JsonObject
                val usageObj = responseObj?.get("usage") as? JsonObject
                if (usageObj != null) {
                    val input = usageObj.nonNegativeInt("input_tokens")
                    val output = usageObj.nonNegativeInt("output_tokens")
                    val total = usageObj.nonNegativeInt("total_tokens")
                    if (input > 0 || output > 0 || total > 0) {
                        usage = RealtimeUsage(
                            inputTokens = usage.inputTokens + input,
                            outputTokens = usage.outputTokens + output,
                            totalTokens = usage.totalTokens + total,
                        )
                        actions += RealtimeAction.UsageUpdated(usage)
                    }
                }
            }
        }
        return actions
    }

    private fun interruptInto(actions: MutableList<RealtimeAction>) {
        if (currentQuestion.isNotEmpty()) {
            blockedQuestions += currentQuestion
        }
        activeAudio?.responseId?.takeIf { it.isNotEmpty() }?.let(blockedResponses::add)
        val responseToBlock = activeResponse.ifEmpty { activeAudio?.responseId.orEmpty() }
        if (responseToBlock.isNotEmpty()) {
            blockedResponses += responseToBlock
            val partial = partials[responseToBlock]?.trim().orEmpty()
            if (partial.isNotEmpty() && responseToBlock !in completedTextResponses) {
                completedTextResponses += responseToBlock
                val question = responseQuestions[responseToBlock]?.ifEmpty { null }
                    ?: currentQuestion.ifEmpty { null }
                actions += RealtimeAction.AssistantTurnDone(
                    providerId = responseToBlock,
                    questionId = question,
                    text = partial,
                    interrupted = true,
                )
            }
        }
        activeResponse = ""
        clearInto(actions)
    }

    private fun clearInto(actions: MutableList<RealtimeAction>) {
        audioEpoch++
        activeAudio = null
        overlappingRejectedAudio.clear()
        requireIdentifiedAudio = true
        actions += RealtimeAction.ClearAudio(audioEpoch)
        actions += RealtimeAction.AssistantSpeakingChanged(false)
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.contentOrNull else null
    }

    private fun JsonObject.stringOrEmpty(key: String): String = stringOrNull(key).orEmpty()

    private fun JsonObject.audioTurn() = AudioTurn(stringOrEmpty("response_id"), stringOrEmpty("question_id"))

    private fun JsonObject.nonNegativeInt(key: String): Int {
        val primitive = this[key] as? JsonPrimitive ?: return 0
        if (primitive.isString) return 0
        val value = primitive.intOrNull ?: return 0
        return if (value >= 0) value else 0
    }
}
