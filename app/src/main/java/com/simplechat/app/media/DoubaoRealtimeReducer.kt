package com.simplechat.app.media

import com.simplechat.app.R
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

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
    var isMicMuted: Boolean = false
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
    private val visualAliases = mutableMapOf<String, String>()
    private var pendingVisualPrompt: String? = null
    private var usage = RealtimeUsage()

    fun onLocalImage(itemId: String, prompt: String): List<RealtimeAction> {
        val actions = mutableListOf<RealtimeAction>()
        if (currentQuestion.isNotEmpty() || activeAudio != null || activeResponse.isNotEmpty()) interruptInto(actions)
        currentQuestion = itemId
        pendingVisualPrompt = prompt
        return actions
    }

    private fun questionId(event: JsonObject): String {
        val id = event.stringOrEmpty("question_id")
        return visualAliases[id] ?: id
    }

    private fun responseQuestion(event: JsonObject, responseId: String): String {
        val raw = event.stringOrEmpty("question_id")
        val known = questionId(event)
        // Some gateways omit item.created and first expose their item id on the response.
        if (pendingVisualPrompt != null && raw.isNotEmpty() && known == raw && known != currentQuestion &&
            known !in blockedQuestions && responseId.isNotEmpty() && responseId !in blockedResponses &&
            (responseQuestions[responseId] == null || responseQuestions[responseId] == currentQuestion)
        ) {
            visualAliases[raw] = currentQuestion
            pendingVisualPrompt = null
            return currentQuestion
        }
        return known
    }

    fun onLocalPause(): List<RealtimeAction> {
        isMicMuted = true
        isPaused = true
        val actions = mutableListOf<RealtimeAction>()
        interruptInto(actions)
        actions += RealtimeAction.UserSpeakingChanged(false)
        actions += RealtimeAction.UserPartial("")
        return actions
    }

    fun onLocalResume() {
        isMicMuted = false
        isPaused = false
    }

    fun onLocalMute() {
        isMicMuted = true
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
            "error" -> {
                val error = event["error"] as? JsonObject
                val message = error?.stringOrNull("message") ?: event.stringOrEmpty("message")
                actions += RealtimeAction.ProtocolError(
                    R.string.voicechat_err_server,
                    error?.stringOrNull("event_id"),
                    "conversation.item.create" in message || "response.create" in message,
                )
            }
            "conversation.item.created" -> {
                val item = event["item"] as? JsonObject
                if (item != null && item.stringOrEmpty("role") == "user" && pendingVisualPrompt != null) {
                    val id = item.stringOrEmpty("id")
                    val parts = item["content"] as? JsonArray
                    if (id.isNotEmpty() && (id == currentQuestion || parts?.any {
                            (it as? JsonObject)?.stringOrNull("text") == pendingVisualPrompt
                        } == true)) {
                        visualAliases[id] = currentQuestion
                        pendingVisualPrompt = null
                        actions += RealtimeAction.ImageAccepted(currentQuestion)
                    }
                }
            }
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
                pendingVisualPrompt = null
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
                    pendingVisualPrompt = null
                    currentQuestion = identifier
                    actions += RealtimeAction.UserTurnDone(identifier, text)
                }
            }
            "response.output_text.delta", "response.output_text.done" -> {
                val responseId = event.stringOrEmpty("response_id")
                val questionId = responseQuestion(event, responseId)
                if (responseId.isEmpty() || responseId in blockedResponses || questionId in blockedQuestions) {
                    return actions
                }
                activeResponse = responseId
                if (questionId.isNotEmpty()) {
                    responseQuestions[responseId] = questionId
                } else if (currentQuestion.isNotEmpty()) {
                    responseQuestions.putIfAbsent(responseId, currentQuestion)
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
                val questionId = responseQuestion(event, responseId).ifEmpty { responseQuestions[responseId].orEmpty() }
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

    private fun JsonObject.audioTurn() = AudioTurn(stringOrEmpty("response_id"), questionId(this))

    private fun JsonObject.nonNegativeInt(key: String): Int {
        val primitive = this[key] as? JsonPrimitive ?: return 0
        if (primitive.isString) return 0
        val value = primitive.intOrNull ?: return 0
        return if (value >= 0) value else 0
    }
}
