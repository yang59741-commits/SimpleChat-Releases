package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.streamPlainText
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.stripSpeechCitations
import com.simplechat.app.ui.chat.stripSpeechMetadata
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val SPEECH_MAX_AGE_MS: Long = 24L * 60 * 60 * 1000L
internal const val SPEECH_CONDENSE_MAX_CHARS: Int = 300
internal const val SPEECH_CONDENSE_TIMEOUT_MS: Long = 5L * 60 * 1000L

/** 消息是否在 24 小时可合成朗读窗口内。 */
internal fun isSpeechEligible(createdAt: Long, now: Long = System.currentTimeMillis()): Boolean =
    createdAt > 0L && (now - createdAt) <= SPEECH_MAX_AGE_MS

/**
 * 后台静默语音口语精简协调器。
 *
 * - 助手回复正常结束后使用辅助模型（默认 DeepSeek Flash）开启第一档思考，后台生成口语版。
 * - 用户在后台精简尚未结束时点击朗读，自动挂接到同一个在途会话（零重复 LLM 请求），
 *   首段一经空行边界切出立即推流给 TTS 合成开播，后续段并行继续精简；
 * - 5 分钟超时严格仅约束精简 LLM 任务本身；超时或失败绝不回退朗读原文，也不缓存残缺结果。
 */
class SilentSpeechCondenser(
    private val cache: SpeechCondenseCache,
    private val isSilentCondenseEnabled: suspend () -> Boolean,
    private val streamCondense: (stored: StoredSettings, model: ModelInfo, systemPrompt: String, userPrompt: String) -> Flow<StreamEvent>,
    private val timeoutMillis: Long = SPEECH_CONDENSE_TIMEOUT_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val onCondensed: (suspend (messageId: String, segments: List<String>) -> Unit)? = null,
    private val onInvalidated: (suspend (messageId: String) -> Unit)? = null,
    private val requestTarget: (StoredSettings, ModelInfo?) -> Pair<StoredSettings, ModelInfo> =
        { settings, model -> settings to (model?.takeIf { it.id.isNotBlank() } ?: resolveSpeechModel(settings)) },
) {
    private val sessionsMutex = Mutex()
    private val activeSessions = ConcurrentHashMap<String, CondenseSession>()
    private val backgroundJobs = ConcurrentHashMap<String, Job>()
    private val pendingInvalidations = ConcurrentHashMap<String, Job>()

    private data class SessionState(
        val segments: List<String> = emptyList(),
        val finished: Boolean = false,
        val failure: Throwable? = null,
    )

    private class CondenseSession(
        val contentHash: String,
    ) {
        val state = MutableStateFlow(SessionState())
        lateinit var job: Job
    }

    private sealed interface SessionResolution {
        data class Cached(val segments: List<String>) : SessionResolution
        data class Active(val session: CondenseSession) : SessionResolution
    }

    fun enqueueBackground(
        messageId: String,
        raw: String,
        createdAt: Long,
        stored: StoredSettings,
        model: ModelInfo? = null,
    ) = enqueueBackground(messageId, { raw }, createdAt, stored, model)

    /** 在读开关前登记任务，使删除、编辑也能取消等待配置或解析正文的任务。 */
    internal fun enqueueBackground(
        messageId: String,
        raw: () -> String,
        createdAt: Long,
        stored: StoredSettings,
        model: ModelInfo? = null,
    ) {
        if (messageId.isBlank() || !isSpeechEligible(createdAt, clock())) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (!isSilentCondenseEnabled()) return@launch
                ensureActive()
                val text = raw()
                if (!shouldCondenseForSpeech(text)) return@launch
                ensureActive()
                streamForPlayback(messageId, text, createdAt, stored, model).collect()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: AppTextException) {
                // 后台精简不打扰聊天。用户主动朗读时可以重试，错误由播放器展示。
            }
        }
        backgroundJobs.put(messageId, job)?.cancel()
        job.invokeOnCompletion { backgroundJobs.remove(messageId, job) }
        job.start()
    }

    /**
     * 按流式段落吐出供朗读播放的精简口语：
     * - 超过 24 小时立即抛 `AppTextException(R.string.tts_expired)`；
     * - 命中磁盘缓存直接依次吐出全部段落；
     * - 命中同内容在途任务则无缝挂接，先回放已就绪段落再实时流式推送后续段落；
     * - 否则新起流式精简任务；`forceRefresh = true` 时取消旧任务并清缓存重算。
     */
    fun streamForPlayback(
        messageId: String,
        raw: String,
        createdAt: Long,
        stored: StoredSettings?,
        model: ModelInfo?,
        forceRefresh: Boolean = false,
    ): Flow<String> = flow {
        if (!isSpeechEligible(createdAt, clock())) {
            throw AppTextException(R.string.tts_expired)
        }
        pendingInvalidations[messageId]?.join()
        val contentHash = cache.contentHash(raw)
        val resolution = sessionsMutex.withLock {
            currentCoroutineContext().ensureActive()
            if (!forceRefresh) {
                val existing = activeSessions[messageId]
                if (existing != null && existing.contentHash == contentHash) {
                    return@withLock SessionResolution.Active(existing)
                }
                cache.get(messageId, contentHash)?.let { return@withLock SessionResolution.Cached(it) }
            }
            // 缓存可以离线播放。需要新请求时，缺失的连接或密钥不能靠全局配置补齐。
            if (stored == null) throw AppTextException(R.string.chat_reply_connection_missing)
            val (connection, requestModel) = requestTarget(stored, model)
            if (!connection.hasKey && connection.providerId != ProviderKind.OPENCODE_GO.name) {
                throw AppTextException(R.string.error_no_api_key)
            }
            activeSessions.remove(messageId)?.job?.cancel()
            if (forceRefresh) cache.removeMessages(setOf(messageId))
            SessionResolution.Active(
                startSessionLocked(
                    messageId, raw, contentHash, connection, requestModel,
                ),
            )
        }
        when (resolution) {
            is SessionResolution.Cached -> resolution.segments.forEach { emit(it) }
            is SessionResolution.Active -> {
                var emittedCount = 0
                emitAll(
                    resolution.session.state.transformWhile { snapshot ->
                        snapshot.failure?.let { throw it }
                        while (emittedCount < snapshot.segments.size) {
                            emit(snapshot.segments[emittedCount++])
                        }
                        !snapshot.finished
                    },
                )
            }
        }
    }

    suspend fun cachedSegments(messageId: String, raw: String): List<String>? {
        if (messageId.isBlank()) return null
        pendingInvalidations[messageId]?.join()
        return cache.get(messageId, cache.contentHash(raw))
    }

    internal fun cancelRequests(messageId: String) {
        backgroundJobs.remove(messageId)?.cancel()
        activeSessions.remove(messageId)?.job?.cancel()
    }

    internal fun cancelAllRequests() {
        (backgroundJobs.keys + activeSessions.keys).forEach(::cancelRequests)
    }

    /** 取消该消息的在途精简任务并清理其本地精简缓存（用于消息编辑或删除）。 */
    fun invalidate(messageId: String) {
        if (messageId.isBlank()) return
        cancelRequests(messageId)
        val previous = pendingInvalidations[messageId]
        val cleanup = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            cache.removeMessages(setOf(messageId))
            try {
                onInvalidated?.invoke(messageId)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // 清理持久化摘要失败不阻断缓存失效流程。
            }
        }
        pendingInvalidations[messageId] = cleanup
        cleanup.invokeOnCompletion {
            pendingInvalidations.remove(messageId, cleanup)
        }
        cleanup.start()
    }

    private suspend fun startSessionLocked(
        messageId: String,
        raw: String,
        contentHash: String,
        stored: StoredSettings,
        model: ModelInfo,
    ): CondenseSession {
        val session = CondenseSession(contentHash)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val published = mutableListOf<String>()
            try {
                val completed = withTimeoutOrNull(timeoutMillis) {
                    val (systemPrompt, userPrompt) = buildCondensePrompts(raw)
                    val buffer = StringBuilder()
                    var pendingCr = false
                    var done = false
                    var stoppedNormally = false
                    var sawAnthropicEvents = false
                    var sawOpenAiContent = false

                    fun emitParagraph(rawParagraph: String) {
                        val segments = sanitizeCondensedParagraph(rawParagraph, SPEECH_CONDENSE_MAX_CHARS)
                        if (segments.isEmpty()) return
                        published += segments
                        session.state.update { it.copy(segments = it.segments + segments) }
                    }

                    fun drainCompleteParagraphs() {
                        while (true) {
                            var lead = 0
                            var leadHasNewline = false
                            while (lead < buffer.length) {
                                val ch = buffer[lead]
                                if (ch == '\n') {
                                    leadHasNewline = true
                                    lead++
                                } else if (ch == ' ' || ch == '\t') {
                                    lead++
                                } else {
                                    break
                                }
                            }
                            if (lead > 0 && leadHasNewline) {
                                buffer.delete(0, lead)
                            }
                            val match = BlankLineBoundary.find(buffer) ?: break
                            val paragraph = buffer.substring(0, match.range.first)
                            buffer.delete(0, match.range.last + 1)
                            emitParagraph(paragraph)
                        }
                    }

                    fun appendText(chunk: String) {
                        if (chunk.isEmpty()) return
                        for (ch in chunk) {
                            if (pendingCr) {
                                pendingCr = false
                                if (ch == '\n') continue
                            }
                            if (ch == '\r') {
                                buffer.append('\n')
                                pendingCr = true
                            } else {
                                buffer.append(ch)
                            }
                        }
                        drainCompleteParagraphs()
                    }

                    // 删除可能发生在回复落库与后台入队之间，发出请求前再确认消息仍存在。
                    if (!cache.ownerExists(messageId)) throw AppTextException(R.string.tts_condense_failed)
                    ensureActive()
                    streamCondense(stored, model, systemPrompt, userPrompt).collect { event ->
                        when (event) {
                            is StreamEvent.Content -> {
                                sawOpenAiContent = true
                                appendText(event.text)
                            }
                            is StreamEvent.Reasoning -> {
                                sawOpenAiContent = true
                            }
                            is StreamEvent.BlockStart -> {
                                sawAnthropicEvents = true
                                (event.block as? ReplyBlock.Text)?.let { appendText(it.text) }
                            }
                            is StreamEvent.TextDelta -> {
                                sawAnthropicEvents = true
                                appendText(event.text)
                            }
                            is StreamEvent.ThinkingDelta,
                            is StreamEvent.SignatureDelta,
                            is StreamEvent.BlockStop -> {
                                sawAnthropicEvents = true
                            }
                            is StreamEvent.Stopped -> when (event.reason) {
                                "stop", "end_turn", "stop_sequence" -> stoppedNormally = true
                                else -> throw AppTextException(R.string.tts_condense_failed)
                            }
                            StreamEvent.Done -> done = true
                            is StreamEvent.Error -> throw AppTextException(R.string.tts_condense_failed)
                            else -> Unit
                        }
                    }

                    val requiresStopReason = sawAnthropicEvents ||
                        (!sawOpenAiContent && stored.resolvedApiStyle == ApiStyle.ANTHROPIC)
                    if (!done || (requiresStopReason && !stoppedNormally)) {
                        throw AppTextException(R.string.tts_condense_failed)
                    }

                    if (buffer.isNotEmpty()) {
                        emitParagraph(buffer.toString())
                        buffer.clear()
                    }
                    if (published.isEmpty()) {
                        throw AppTextException(R.string.tts_condense_failed)
                    }
                    true
                }
                if (completed == null) {
                    throw AppTextException(R.string.tts_condense_timeout)
                }

                ensureActive()
                // 仅在整段精简流正常完成后落盘，且仅在当前会话未被 invalidate / forceRefresh 替换时写入。
                withContext(NonCancellable) {
                    if (activeSessions[messageId] === session) {
                        val finalSegments = published.toList()
                        cache.put(messageId, contentHash, finalSegments)
                        if (cache.ownerExists(messageId)) {
                            try {
                                onCondensed?.invoke(messageId, finalSegments)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                // 持久化摘要写入失败不影响语音缓存与朗读播放。
                            }
                        }
                    }
                }
                session.state.update { it.copy(finished = true) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: AppTextException) {
                session.state.update { it.copy(finished = true, failure = failure) }
            } catch (_: Exception) {
                session.state.update {
                    it.copy(
                        finished = true,
                        failure = AppTextException(R.string.tts_condense_failed),
                    )
                }
            }
        }
        session.job = job
        activeSessions[messageId] = session
        job.invokeOnCompletion { cause ->
            // LAZY 任务在首次调度前被取消时，不会进入协程体内的 catch。
            if (cause is CancellationException) {
                session.state.update { it.copy(finished = true, failure = cause) }
            }
            activeSessions.remove(messageId, session)
        }
        // 登记后再检查调用者，覆盖取消发生在缓存查询与会话登记之间的窗口。
        if (currentCoroutineContext().isActive) job.start() else job.cancel()
        return session
    }

    companion object {
        internal const val CONDENSE_REASONING_EFFORT: String = "low"
        private const val CONDENSE_TEMPERATURE: Double = 0.3
        private const val MAX_CONDENSE_INPUT_CHARS: Int = 24_000

        fun fromChatApi(
            isSilentCondenseEnabled: suspend () -> Boolean,
            chatApi: ChatApi,
            openCodeSessionId: String,
            cache: SpeechCondenseCache,
            onCondensed: (suspend (messageId: String, segments: List<String>) -> Unit)? = null,
            onInvalidated: (suspend (messageId: String) -> Unit)? = null,
        ): SilentSpeechCondenser = SilentSpeechCondenser(
            cache = cache,
            isSilentCondenseEnabled = isSilentCondenseEnabled,
            requestTarget = { settings, _ ->
                val connection = settings.auxiliaryConnection()
                    ?: throw AppTextException(R.string.speech_flash_not_configured)
                connection to connection.auxiliaryModel()
            },
            streamCondense = { stored, model, systemPrompt, userPrompt ->
                chatApi.streamPlainText(
                    stored = stored,
                    model = model,
                    openCodeSessionId = openCodeSessionId,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    maxTokens = null,
                    temperature = CONDENSE_TEMPERATURE,
                    thinkingEnabled = true,
                    reasoningEffort = CONDENSE_REASONING_EFFORT,
                    requireTerminalEvent = true,
                )
            },
            onCondensed = onCondensed,
            onInvalidated = onInvalidated,
        )

        internal fun buildCondensePrompts(raw: String): Pair<String, String> {
            val cleaned = stripSpeechCitations(stripSpeechMetadata(AlieStickers.speechText(raw))).trim()
            val cjk = CjkHanRegex.containsMatchIn(cleaned)
            val truncated = if (cleaned.length <= MAX_CONDENSE_INPUT_CHARS) {
                cleaned
            } else {
                val note = if (cjk) "\n（下文过长已节选）" else "\n(Excerpted due to length)"
                cleaned.take(MAX_CONDENSE_INPUT_CHARS - note.length).trimEnd() + note
            }
            val systemPrompt = if (cjk) SYSTEM_PROMPT_ZH else SYSTEM_PROMPT_EN
            val userPrompt = if (cjk) {
                "请把下面这段助手回复改写成适合直接朗读的自然口语版：\n\n$truncated"
            } else {
                "Rewrite the following assistant reply into natural spoken speech ready to read aloud:\n\n$truncated"
            }
            return systemPrompt to userPrompt
        }
    }
}

private val BlankLineBoundary = Regex("""\n[ \t]*\n+""")

private const val SYSTEM_PROMPT_ZH = """你是语音口语改写助手。请把用户提供的助手回复原文改写成适合直接朗读的自然真人聊天口语。
核心要求：
1. 尽量像真人聊天一样顺口自然地把重点说清楚，保持原文立场、语气与关键事实、数字和结论，绝不编造或篡改原意。
2. 不要念出 Markdown 标记、标题井号、列表序号、网址链接、代码原文、LaTeX 公式或表格符号；遇到代码或表格时，用自然口语概括核心意思与结论。
3. 去掉所有括号里的动作描写或舞台说明，正文中不要输出任何中英文圆括号。
4. 直接输出要朗读的正文，不要加“总结如下”“口语版：”“这段回复说的是”等任何开场元说明。
5. 篇幅与分段规则：
   - 默认优先精简成 1 个完整口语段落，严格控制在 300 字以内。
   - 仅当原文确实很长、压缩到 300 字以内会明显丢失重要信息或核心含义时，由你自行决定拆分为多个完整、独立的口语段落，且每段都严格控制在 300 字以内。
   - 多段之间只用一个空行分隔，单个段落内部不要留空行。"""

private const val SYSTEM_PROMPT_EN = """You are a spoken-word rewriting assistant. Rewrite the provided assistant reply into natural, human-like spoken speech ready to read aloud directly.
Rules:
1. Speak naturally as if talking to someone in conversation, preserving the original tone, stance, key facts, numbers, and conclusions without inventing or altering meaning.
2. Never read Markdown symbols, heading markers, bullet numbers, raw URLs, source code, LaTeX, or table formatting; summarize code or tables naturally in plain spoken words.
3. Omit all parenthetical stage directions or asides, and do not output parentheses in your reply.
4. Output ONLY the spoken text itself—no meta prefaces such as "Summary:", "Spoken version:", or "Here is the summary:".
5. Length and paragraph rules:
   - Aim for 1 complete spoken paragraph of at most 300 characters.
   - ONLY if the original reply is genuinely long such that fitting into 300 characters would lose important information or core meaning, split it into multiple complete, self-contained spoken paragraphs, each strictly at most 300 characters.
   - Separate multiple paragraphs with a single blank line, and never insert blank lines inside a single paragraph."""
