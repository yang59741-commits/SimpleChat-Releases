package com.simplechat.app.media

import android.content.Context
import android.content.SharedPreferences
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.SecretBox
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.net.WebSearchProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class SpeechToneMode(val contextText: String?) {
    /** 稳定清晰：通过 Seed-TTS 2.0 上下文指令抑制无故轻声、气声或耳语。 */
    STEADY("请用自然清晰、音量平稳的正常说话语气朗读，不要耳语、不要刻意压低音量或使用气声。"),

    /** 温柔自然：保留亲切感的同时保持吐字清晰和音量稳定。 */
    WARM("请用自然亲切、温和清晰且音量稳定的语气朗读，吐字清楚，不要耳语或突然压低音量。"),

    /** 自由发挥：不附加语气指令，由模型自行推断。 */
    OFF(null),
}

const val TtsModelStandard = "seed-tts-2.0-standard"
const val TtsModelExpressive = "seed-tts-2.0-expressive"
const val DefaultEmbeddingModel = "qwen3.7-text-embedding"
const val DefaultEmbeddingDimensions = 512

@Serializable
data class MediaConfig(
    val imageBaseUrl: String = "https://ark.cn-beijing.volces.com/api/v3",
    val imageApiKey: String = "",
    val imageModel: String = "doubao-seedream-5-5-261028",
    val asrBaseUrl: String = "",
    val asrApiKey: String = "",
    val asrModel: String = "qwen-audio-3.0-asr-flash",
    val visionBaseUrl: String = "",
    val visionApiKey: String = "",
    val visionModel: String = "qwen3.7-flash",
    val embeddingEnabled: Boolean = true,
    val embeddingBaseUrl: String = "",
    val embeddingApiKey: String = "",
    val embeddingModel: String = DefaultEmbeddingModel,
    val embeddingDimensions: Int = DefaultEmbeddingDimensions,
    val speechApiKey: String = "",
    val speakerId: String = "",
    val ttsModel: String = TtsModelStandard,
    val speechRate: Int = 0,
    val ttsLoudnessRate: Int = 0,
    val ttsToneMode: SpeechToneMode = SpeechToneMode.STEADY,
    val ttsFilterStageDirections: Boolean = true,
    val chatBaseUrl: String = "",
    val chatApiKey: String = "",
    val chatModel: String = "",
    val searchApiKey: String = "",
    val searchProvider: WebSearchProvider = WebSearchProvider.TAVILY,
    /** Additional slots 2–5; the original field remains slot 1 for old imports. */
    val searchApiKeys: List<String> = emptyList(),
) {
    /** 复刻音色仅在表现力增强版支持语气指令，切换模型时保留用户选择。 */
    internal val effectiveTtsTone: SpeechToneMode?
        get() = ttsToneMode.takeIf { ttsModel == TtsModelExpressive }

    val hasEmbedding: Boolean
        get() = embeddingEnabled &&
            embeddingBaseUrl.isNotBlank() &&
            embeddingApiKey.isNotBlank() &&
            embeddingModel.isNotBlank() &&
            embeddingDimensions in 64..2048

    val embeddingSignature: String
        get() = "${embeddingBaseUrl.trim().trimEnd('/')}|${embeddingModel.trim()}|${embeddingDimensions.coerceIn(64, 2048)}"

    fun webSearchKeys(): List<String> {
        if (searchApiKeys.size > 4) throw AppTextException(R.string.web_err_too_many_keys)
        return (listOf(searchApiKey) + searchApiKeys).map(String::trim).filter(String::isNotEmpty).distinct()
            .also { keys -> keys.forEach { com.simplechat.app.net.WebSearchApi.validateKey(it) } }
    }

    internal fun withSearchKey(slot: Int, value: String): MediaConfig {
        require(slot in 0..4)
        if (slot == 0) return copy(searchApiKey = value)
        val additional = searchApiKeys.toMutableList()
        while (additional.size < slot) additional += ""
        additional[slot - 1] = value
        return copy(searchApiKeys = additional)
    }
}

class MediaConfigStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("simplechat_media", Context.MODE_PRIVATE)
    private val settingsStore = SettingsStore(context.applicationContext)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val flow: Flow<MediaConfig> = callbackFlow {
        fun publish() {
            try {
                val encrypted = preferences.getString("config", null)
                val config = if (encrypted == null) MediaConfig() else {
                    val plain = SecretBox.decrypt(encrypted)
                    check(plain.isNotEmpty()) // 解密出空串：交给下面的 catch 统一报「无法读取」
                    json.decodeFromString<MediaConfig>(plain)
                }
                trySend(config)
            } catch (_: Exception) {
                close(AppTextException(R.string.media_err_config_unreadable))
            }
        }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "config") publish()
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        publish()
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    suspend fun save(config: MediaConfig, chatProfileId: String? = null) = withContext(Dispatchers.IO) {
        config.webSearchKeys()
        if (config.embeddingApiKey.isNotBlank()) {
            mediaRequire(config.embeddingModel.isNotBlank(), R.string.media_err_chat_model)
            mediaRequire(config.embeddingApiKey.trim().all { it.code in 32..126 }, R.string.media_err_key_format)
            MediaApi.secureUrl(config.embeddingBaseUrl)
        }
        val chatUrl = if (config.chatApiKey.isNotBlank()) {
            mediaRequire(config.chatModel.isNotBlank(), R.string.media_err_chat_model)
            mediaRequire(config.chatApiKey.trim().all { it.code in 32..126 }, R.string.media_err_chat_key_format)
            MediaApi.secureUrl(config.chatBaseUrl).trimEnd('/')
        } else null
        val encrypted = SecretBox.encrypt(json.encodeToString(config))
            ?: mediaError(R.string.media_err_encrypt)
        if (chatProfileId != null) {
            settingsStore.saveProfileConnection(chatProfileId, chatUrl ?: config.chatBaseUrl,
                config.chatApiKey, config.chatModel)
        }
        mediaRequire(preferences.edit().putString("config", encrypted).commit(), R.string.media_err_config_save)
    }

    suspend fun importJson(text: String): MediaConfig {
        mediaRequire(text.length <= 256 * 1024, R.string.media_err_config_too_large)
        val config = try {
            json.decodeFromString<MediaConfig>(text)
        } catch (_: Exception) {
            mediaError(R.string.media_err_config_json)
        }
        config.webSearchKeys()
        return config
    }
}
