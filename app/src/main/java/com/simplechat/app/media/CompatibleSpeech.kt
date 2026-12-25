package com.simplechat.app.media

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal val MediaConfig.compatibleSpeechSpeed: Double
    get() = (100 + speechRate.coerceIn(-50, 100)) / 100.0

internal fun compatibleSpeechBody(config: MediaConfig, text: String): JsonObject = buildJsonObject {
    put("model", config.ttsCompatibleModel.trim())
    put("input", text)
    put("voice", config.ttsVoice.trim())
    put("response_format", "mp3")
    put("speed", config.compatibleSpeechSpeed)
}
