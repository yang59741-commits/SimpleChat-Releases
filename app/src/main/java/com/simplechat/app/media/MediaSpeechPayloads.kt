package com.simplechat.app.media

import java.util.Base64
import kotlinx.serialization.json.*

internal object MediaSpeechPayloads {
    internal fun asrBody(config: MediaConfig, wav: ByteArray): JsonObject = buildJsonObject {
        put("model", config.asrModel)
        val messages = buildJsonArray { add(buildJsonObject {
            put("role", "user")
            put("content", buildJsonArray { add(buildJsonObject {
                put("type", "input_audio")
                putJsonObject("input_audio") { put("data", "data:audio/wav;base64," + Base64.getEncoder().encodeToString(wav)) }
            }) })
        }) }
        if (config.asrModel.startsWith("qwen3-asr", ignoreCase = true)) {
            put("messages", messages); put("stream", false)
        } else {
            putJsonObject("input") { put("messages", messages) }
            putJsonObject("parameters") { put("format", "wav"); put("sample_rate", "16000") }
        }
    }

    private fun ttsAdditionsJson(config: MediaConfig): String? {
        val prompt = config.effectiveTtsTone?.contextText ?: return null
        return buildJsonObject {
            putJsonArray("context_texts") { add(JsonPrimitive(prompt)) }
        }.toString()
    }

    internal fun ttsBody(
        config: MediaConfig,
        text: String,
    ): JsonObject = buildJsonObject {
        putJsonObject("user") { put("uid", "simplechat") }
        putJsonObject("req_params") {
            put("text", text)
            put("speaker", config.speakerId)
            put("model", config.ttsModel)
            putJsonObject("audio_params") {
                put("format", "mp3")
                put("sample_rate", 24000)
                put("speech_rate", config.speechRate)
                val loudness = config.ttsLoudnessRate.coerceIn(-50, 100)
                if (loudness != 0) put("loudness_rate", loudness)
            }
            ttsAdditionsJson(config)?.let { put("additions", it) }
        }
    }
}
