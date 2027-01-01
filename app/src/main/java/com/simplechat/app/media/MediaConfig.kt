package com.simplechat.app.media

import android.content.Context
import android.content.SharedPreferences
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.SecretBox
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.net.WebSearchProvider
import com.simplechat.app.net.NetworkRouting
import com.simplechat.app.net.changesLocalOrigin
import com.simplechat.app.net.chatBaseUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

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
internal const val ArkImageBaseUrl = "https://ark.cn-beijing.volces.com/api/v3"
internal const val Seedream55Model = "doubao-seedream-5-5-261028"
private const val MaxSearchKeys = 5

@Serializable
data class MediaConfig(
    val imageBaseUrl: String = ArkImageBaseUrl,
    val imageApiKey: String = "",
    val imageApiKey2: String = "",
    val imageActiveKeySlot: Int = 0,
    val imageModel: String = Seedream55Model,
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
    val ttsSilentCondense: Boolean = true,
    val chatBaseUrl: String = "",
    val chatApiKey: String = "",
    val chatModel: String = "",
    val searchApiKey: String = "",
    val searchProvider: WebSearchProvider = WebSearchProvider.TAVILY,
    /** Additional slots 2–5; the original field remains slot 1 for old imports. */
    val searchApiKeys: List<String> = emptyList(),
    /** Optional secondary chat API keys from JSON import; primary key remains in [chatApiKey]. */
    val chatApiKeys: List<String> = emptyList(),
    /** Slots 1–5 for the unselected provider, including empty positions. */
    val otherSearchApiKeys: List<String> = emptyList(),
    val monetwlCover: MonetwlCoverConfig? = null,
    /** 周刊备用生图渠道须单独开启，已有的生图密钥和封面配置均不代表授权。 */
    val seedreamMagazineCover: Boolean? = null,
    /** 地址留空时沿用火山朗读。兼容服务的配置不参与实时通话。 */
    val ttsBaseUrl: String = "",
    val ttsApiKey: String = "",
    val ttsVoice: String = "",
    val ttsCompatibleModel: String = "",
    val stickerDrawing: DrawingService = DrawingService(),
    val rewardDrawing: DrawingService = DrawingService(),
) {
    internal val seedreamCoverEnabled: Boolean get() = seedreamMagazineCover == true

    internal val seedreamCoverAvailable: Boolean
        get() = hasImageApiKey && serviceBase(imageBaseUrl, "image") == ArkImageBaseUrl

    internal val hasMagazineCoverChannel: Boolean
        get() = monetwlCover != null || (seedreamCoverEnabled && seedreamCoverAvailable)

    internal val useCompatibleTts: Boolean get() = ttsBaseUrl.isNotBlank()

    /** 密钥和私人音色绑定到原服务，手工编辑与部分导入都遵守同一规则。 */
    internal fun withTtsBaseUrl(value: String): MediaConfig {
        val url = value.trim()
        if (serviceBase(url, "tts") == serviceBase(ttsBaseUrl, "tts")) return copy(ttsBaseUrl = url)
        return copy(ttsBaseUrl = url, ttsApiKey = "", ttsVoice = "", ttsCompatibleModel = "")
    }

    internal fun validateCompatibleTts() {
        if (useCompatibleTts || ttsApiKey.isNotBlank()) MediaApi.secureUrl(ttsBaseUrl)
        mediaRequire(ttsApiKey.trim().all { it.code in 33..126 }, R.string.media_err_key_format)
    }

    /** 复刻音色仅在表现力增强版支持语气指令，切换模型时保留用户选择。 */
    internal val effectiveTtsTone: SpeechToneMode?
        get() = ttsToneMode.takeIf { !useCompatibleTts && it != SpeechToneMode.OFF && ttsModel == TtsModelExpressive }

    val hasEmbedding: Boolean
        get() = embeddingEnabled &&
            embeddingBaseUrl.isNotBlank() &&
            embeddingApiKey.isNotBlank() &&
            embeddingModel.isNotBlank() &&
            (embeddingDimensions == 0 || embeddingDimensions in 64..2048)

    val embeddingSignature: String
        get() = "${embeddingBaseUrl.trim().trimEnd('/')}|${embeddingModel.trim()}|$embeddingDimensions"

    /** 按当前选择的账号优先排序的生图 API Key 列表（去空、去重），用于主用与自动回退。 */
    fun imageApiKeys(): List<String> {
        val ordered = if (imageActiveKeySlot == 1) listOf(imageApiKey2, imageApiKey) else listOf(imageApiKey, imageApiKey2)
        return ordered.map(String::trim).filter(String::isNotEmpty).distinct()
    }

    internal fun normalizedImageConfig(): MediaConfig =
        copy(imageActiveKeySlot = if (imageActiveKeySlot == 1) 1 else 0)

    internal fun validateImageKeys() {
        imageApiKeys().forEach { key ->
            mediaRequire(key.all { it.code in 32..126 }, R.string.media_err_key_format)
        }
    }

    val effectiveImageApiKey: String
        get() = imageApiKeys().firstOrNull().orEmpty()

    val hasImageApiKey: Boolean
        get() = effectiveImageApiKey.isNotBlank()

    private fun selectedSearchSlots(): List<String> =
        if (searchApiKey.isEmpty() && searchApiKeys.isEmpty()) emptyList() else listOf(searchApiKey) + searchApiKeys

    internal val hasDedicatedSearchKeys: Boolean
        get() = selectedSearchSlots().any(String::isNotBlank) || otherSearchApiKeys.any(String::isNotBlank)

    internal fun withSearchProvider(provider: WebSearchProvider): MediaConfig {
        if (provider == searchProvider) return this
        return copy(
            searchProvider = provider,
            searchApiKey = otherSearchApiKeys.firstOrNull().orEmpty(),
            searchApiKeys = otherSearchApiKeys.drop(1),
            otherSearchApiKeys = selectedSearchSlots(),
        )
    }

    fun webSearchKeys(): List<String> = webSearchKeys(searchProvider)

    internal fun webSearchKeys(provider: WebSearchProvider): List<String> {
        val slots = if (provider == searchProvider) selectedSearchSlots() else otherSearchApiKeys
        if (slots.size > MaxSearchKeys) throw AppTextException(R.string.web_err_too_many_keys)
        return slots.map(String::trim).filter(String::isNotEmpty).distinct()
            .also { keys -> keys.forEach { com.simplechat.app.net.WebSearchApi.validateKey(it) } }
    }

    internal fun validateSearchKeys() {
        WebSearchProvider.entries.forEach { webSearchKeys(it) }
    }

    internal fun withSearchKey(slot: Int, value: String): MediaConfig {
        require(slot in 0 until MaxSearchKeys)
        if (slot == 0) return copy(searchApiKey = value)
        val additional = searchApiKeys.toMutableList()
        while (additional.size < slot) additional += ""
        additional[slot - 1] = value
        return copy(searchApiKeys = additional)
    }

    /** Primary + secondary chat API keys (trimmed, non-blank, deduplicated). */
    fun allChatApiKeys(): List<String> =
        (listOf(chatApiKey) + chatApiKeys).map(String::trim).filter(String::isNotEmpty).distinct()

    internal fun withChatBaseUrl(value: String): MediaConfig =
        if (changesLocalOrigin(chatBaseUrl, value)) copy(chatBaseUrl = value, chatApiKey = "", chatApiKeys = emptyList())
        else copy(chatBaseUrl = value)

    internal fun validateChatKeys() {
        allChatApiKeys().forEach { key ->
            mediaRequire(key.all { it.code in 32..126 }, R.string.media_err_chat_key_format)
        }
    }
}

class MediaConfigStore(
    context: Context,
    settingsStore: SettingsStore? = null,
) {
    private val appContext = context.applicationContext
    private val preferences by lazy { appContext.getSharedPreferences("simplechat_media", Context.MODE_PRIVATE) }
    private val settingsStoreLazy: Lazy<SettingsStore> =
        if (settingsStore != null) lazyOf(settingsStore) else lazy { SettingsStore(appContext) }
    private val cacheLock = Any()

    // 仿照 MemoryStore 按密文键控内存缓存，避免每次 .first() 重复读 prefs + Keystore 解密 + JSON 解析。
    @Volatile
    private var cachedConfig: Pair<String?, MediaConfig>? = null

    private fun readConfig(): MediaConfig {
        val encrypted = preferences.getString("config", null)
        cachedConfig?.let { (cachedCipher, config) ->
            if (cachedCipher == encrypted) return config
        }
        return synchronized(cacheLock) {
            val latestEncrypted = preferences.getString("config", null)
            cachedConfig?.let { (cachedCipher, config) ->
                if (cachedCipher == latestEncrypted) return@synchronized config
            }
            val resolved = if (latestEncrypted == null) {
                MediaConfig()
            } else {
                val plain = SecretBox.decrypt(latestEncrypted)
                check(plain.isNotEmpty()) // 解密出空串：交给外层统一报「无法读取」
                json.decodeFromString<MediaConfig>(plain).normalizedImageConfig()
            }
            cachedConfig = latestEncrypted to resolved
            resolved
        }
    }

    val flow: Flow<MediaConfig> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "config" || key == null) trySend(Unit)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }.map { readOrRecover() }.flowOn(Dispatchers.IO)

    private fun readOrRecover(recoverUnreadable: Boolean = false): MediaConfig = try {
        readConfig()
    } catch (_: Exception) {
        if (!recoverUnreadable) throw AppTextException(R.string.media_err_config_unreadable)
        // 仅在服务页加载失败、提示用户重新填写或导入后，允许主动覆盖不可读的旧配置。
        MediaConfig()
    }

    private fun encryptConfig(config: MediaConfig): String =
        SecretBox.encrypt(json.encodeToString(config)) ?: mediaError(R.string.media_err_encrypt)

    private fun commitLocked(config: MediaConfig, encrypted: String = encryptConfig(config)) {
        mediaRequire(preferences.edit().putString("config", encrypted).commit(), R.string.media_err_config_save)
        cachedConfig = encrypted to config
    }

    private fun validateMonetwlCover(cover: MonetwlCoverConfig) {
        mediaRequire(MonetwlCoverConfig.isValidKey(cover.apiKey), R.string.media_err_key_format)
        mediaRequire(cover.isSupportedModel(), R.string.zine_cover_model_unsupported)
        MediaApi.secureUrl(cover.baseUrl)
    }

    suspend fun saveMagazineCover(cover: MonetwlCoverConfig?, useSeedream: Boolean) = withContext(Dispatchers.IO) {
        synchronized(cacheLock) {
            val current = readOrRecover()
            if (cover != null && cover != current.monetwlCover) validateMonetwlCover(cover)
            commitLocked(current.copy(monetwlCover = cover, seedreamMagazineCover = useSeedream))
        }
    }

    suspend fun save(
        config: MediaConfig,
        chatProfileId: String? = null,
        recoverUnreadable: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        val normalized = config.normalizedImageConfig()
        normalized.validateSearchKeys()
        val drawings = buildList {
            add(normalized)
            if (normalized.stickerDrawing.enabled) add(normalized.forStickerDrawing())
            if (normalized.rewardDrawing.enabled) add(normalized.forRewardDrawing())
        }
        for (drawing in drawings) {
            drawing.validateImageKeys()
            if (drawing.hasImageApiKey) mediaRequire(drawing.imageModel.isNotBlank(), R.string.service_image_model_required)
            if (drawing.hasImageApiKey || drawing.imageBaseUrl.isNotBlank()) MediaApi.secureUrl(drawing.imageBaseUrl)
        }
        if (normalized.visionApiKey.isNotBlank()) mediaRequire(normalized.visionModel.isNotBlank(), R.string.service_vision_model_required)
        normalized.validateCompatibleTts()
        listOf(normalized.asrBaseUrl, normalized.visionBaseUrl, normalized.embeddingBaseUrl)
            .filter(String::isNotBlank).forEach { MediaApi.secureUrl(it) }
        listOf(normalized.asrApiKey, normalized.visionApiKey, normalized.speechApiKey)
            .filter(String::isNotBlank).forEach { mediaRequire(it.trim().all { c -> c.code in 33..126 }, R.string.media_err_key_format) }
        if (normalized.asrApiKey.isNotBlank()) MediaApi.secureUrl(normalized.asrBaseUrl)
        if (normalized.visionApiKey.isNotBlank()) MediaApi.secureUrl(normalized.visionBaseUrl)
        if (normalized.embeddingApiKey.isNotBlank()) {
            mediaRequire(normalized.embeddingModel.isNotBlank(), R.string.sw_embedding_model)
            mediaRequire(normalized.embeddingApiKey.trim().all { it.code in 32..126 }, R.string.media_err_key_format)
            MediaApi.secureUrl(normalized.embeddingBaseUrl)
        }
        val cleanExtraChatKeys = normalized.chatApiKeys.map(String::trim).filter(String::isNotEmpty).distinct()
        val hasAnyChatKey = normalized.chatApiKey.isNotBlank() || cleanExtraChatKeys.isNotEmpty()
        if (hasAnyChatKey) {
            mediaRequire(normalized.chatModel.isNotBlank(), R.string.media_err_chat_model)
            normalized.validateChatKeys()
        }
        // Saving an unrelated service must still work after LAN access is switched off.
        val chatUrl = if (hasAnyChatKey || normalized.chatBaseUrl.isNotBlank()) {
            chatBaseUrl(normalized.chatBaseUrl, chatProfileId == null || NetworkRouting.flow.first().allowLanHttp).trimEnd('/')
        } else ""
        val persisted = if (chatProfileId != null && cleanExtraChatKeys.isNotEmpty()) {
            normalized.copy(chatApiKeys = emptyList())
        } else {
            normalized
        }
        fun withCurrentCover(): MediaConfig {
            val current = readOrRecover(recoverUnreadable)
            val cover = current.monetwlCover
            // 旧模型仍可保留，只有专用封面设置能更换模型或密钥。
            if (cover != null) MediaApi.secureUrl(cover.baseUrl)
            return persisted.copy(monetwlCover = cover, seedreamMagazineCover = current.seedreamMagazineCover)
        }
        // 先确认媒体配置可加密，再修改聊天连接。挂起期间专用设置可能已被更新或移除。
        val prepared = withCurrentCover()
        val encrypted = encryptConfig(prepared)
        if (chatProfileId != null) {
            settingsStoreLazy.value.saveProfileConnection(
                profileId = chatProfileId,
                baseUrl = chatUrl,
                apiKey = normalized.chatApiKey,
                modelId = normalized.chatModel,
                extraApiKeys = cleanExtraChatKeys.takeIf { it.isNotEmpty() },
            )
        }
        synchronized(cacheLock) {
            val latest = withCurrentCover()
            if (latest == prepared) commitLocked(prepared, encrypted)
            else commitLocked(latest)
        }
    }

    fun redactedTemplate(): String = json.encodeToString(MediaConfig())

    suspend fun importJson(text: String, current: MediaConfig? = null): MediaConfig {
        mediaRequire(text.length <= 256 * 1024, R.string.media_err_config_too_large)
        return mergeImport(text, current ?: flow.first())
    }

    internal companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun mergeImport(text: String, current: MediaConfig): MediaConfig {
            val config = try {
                val incoming = json.parseToJsonElement(text).jsonObject.filter { (name, value) ->
                    // 导入通用连接不能更改专用渠道或启用后台绘图。
                    if (name in setOf("monetwlCover", "seedreamMagazineCover", "stickerDrawing", "rewardDrawing")) return@filter false
                    when (value) {
                        is JsonNull -> false
                        is JsonPrimitive -> !value.isString || value.content.isNotBlank()
                        // Keep overlong arrays for validation even when every slot is blank.
                        is JsonArray -> value.any { it !is JsonPrimitive || it.content.isNotBlank() } ||
                            (name == "searchApiKeys" && value.size >= MaxSearchKeys) ||
                            (name == "otherSearchApiKeys" && value.size > MaxSearchKeys)
                        else -> true
                    }
                }
                // A partial import must inherit missing slots from the target provider only.
                val provider = incoming["searchProvider"]?.let { json.decodeFromJsonElement<WebSearchProvider>(it) }
                    ?: current.searchProvider
                var target = current.withSearchProvider(provider)
                incoming["chatBaseUrl"]?.jsonPrimitive?.content?.let { target = target.withChatBaseUrl(it) }
                for (service in MediaService.entries) {
                    val url = incoming["${service.route}BaseUrl"]?.jsonPrimitive?.content ?: continue
                    target = target.withServiceBaseUrl(service, url)
                }
                val base = json.encodeToJsonElement(target).jsonObject
                json.decodeFromJsonElement<MediaConfig>(JsonObject(base + incoming))
            } catch (_: Exception) {
                mediaError(R.string.media_err_config_json)
            }.normalizedImageConfig()
            config.validateSearchKeys()
            config.validateImageKeys()
            config.validateChatKeys()
            config.validateCompatibleTts()
            return config
        }
    }
}
