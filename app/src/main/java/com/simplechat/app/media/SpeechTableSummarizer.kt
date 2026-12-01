package com.simplechat.app.media

import com.simplechat.app.data.SettingsStore
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.requestPlainText
import com.simplechat.app.ui.chat.SpeechBlock
import com.simplechat.app.ui.chat.cleanTableCellForSpeech
import com.simplechat.app.ui.chat.fallbackTableForSpeech
import com.simplechat.app.ui.chat.isCjkTable
import com.simplechat.app.ui.chat.isSimpleSpokenTable
import com.simplechat.app.ui.chat.renderSimpleTableForSpeech
import com.simplechat.app.ui.chat.sanitizeTableSummaryForSpeech
import com.simplechat.app.ui.chat.splitTableCells
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 把朗读流水线里的 Markdown 表格块转成适合直接送入 TTS 的口语纯文本。
 */
internal fun interface SpeechTableSummarizer {
    suspend fun summarize(table: SpeechBlock.Table, forceRefresh: Boolean): String
}

/** 无网络或单测兜底实现：仅用本地规则展开/过渡。 */
internal val LocalFallbackTableSummarizer = SpeechTableSummarizer { block, _ ->
    fallbackTableForSpeech(block.table)
}

/**
 * 复用当前服务商的 Flash 档模型把复杂 Markdown 表格改写成自然口语纯文本，
 * 简单小表直接本地零延迟拼句，缓存命中直接复用，失败/超时平滑回退到本地规则。
 */
internal class FlashSpeechTableSummarizer(
    private val cache: SpeechTableSummaryCache,
    private val requestSummary: suspend (systemPrompt: String, userPrompt: String) -> String?,
    private val timeoutMillis: Long = DEFAULT_SUMMARY_TIMEOUT_MS,
) : SpeechTableSummarizer {

    override suspend fun summarize(table: SpeechBlock.Table, forceRefresh: Boolean): String {
        if (isSimpleSpokenTable(table.table)) {
            val simple = renderSimpleTableForSpeech(table.table)
            if (simple.isNotEmpty()) return simple
        }

        if (!forceRefresh) {
            cache.get(table)?.let { return it }
        }

        val cjk = isCjkTable(table.table) || table.contextBefore.any { it in '\u4E00'..'\u9FFF' }
        val systemPrompt = if (cjk) SYSTEM_PROMPT_ZH else SYSTEM_PROMPT_EN
        val userPrompt = buildUserPrompt(table, cjk) ?: return fallbackTableForSpeech(table.table)

        val generated = try {
            withTimeoutOrNull(timeoutMillis) {
                requestSummary(systemPrompt, userPrompt)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }

        val sanitized = generated?.let(::sanitizeTableSummaryForSpeech).orEmpty()
        if (sanitized.isNotEmpty()) {
            withContext(NonCancellable) {
                cache.put(table, sanitized)
            }
            return sanitized
        }

        return fallbackTableForSpeech(table.table)
    }

    companion object {
        internal const val DEFAULT_SUMMARY_TIMEOUT_MS = 8_000L
        internal const val TABLE_SUMMARY_MAX_TOKENS = 280
        internal const val MAX_TABLE_INPUT_CHARS = 3_500

        fun fromChatApi(
            settingsStore: SettingsStore,
            chatApi: ChatApi,
            openCodeSessionId: String,
            cache: SpeechTableSummaryCache,
        ): FlashSpeechTableSummarizer = FlashSpeechTableSummarizer(
            cache = cache,
            requestSummary = { systemPrompt, userPrompt ->
                requestSummary(settingsStore.flow.first(), chatApi, openCodeSessionId, systemPrompt, userPrompt)
            },
        )

        internal suspend fun requestSummary(
            stored: StoredSettings,
            chatApi: ChatApi,
            openCodeSessionId: String,
            systemPrompt: String,
            userPrompt: String,
        ): String? {
            val providerKind = runCatching { ProviderKind.valueOf(stored.providerId) }
                .getOrDefault(ProviderKind.DEEPSEEK)
            val model = selectFlashModel(stored, providerKind) ?: return null
            return chatApi.requestPlainText(
                stored = stored,
                model = model,
                openCodeSessionId = openCodeSessionId,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                maxTokens = TABLE_SUMMARY_MAX_TOKENS,
                temperature = 0.2,
            )
        }

        /**
         * 选模型策略与会话起标题/摘要一致：优先挑当前服务商目录里的 Flash 档模型，
         * 没有时回退到当前选中的主模型。
         */
        internal fun selectFlashModel(stored: StoredSettings, providerKind: ProviderKind): ModelInfo? {
            val profile = stored.activeProfile
            val catalog = profile?.modelIds?.takeIf { it.isNotEmpty() }
                ?.let { ModelCatalog.merge(providerKind, it) }
                ?: ModelCatalog.knownModels(providerKind)
            val chosen = catalog.firstOrNull { it.id.contains("flash", ignoreCase = true) }
                ?: stored.modelId.takeIf { it.isNotBlank() }?.let { ModelCatalog.find(providerKind, it) }
                ?: return null
            return profile?.applyOverrides(chosen) ?: chosen
        }

        internal fun buildUserPrompt(block: SpeechBlock.Table, cjk: Boolean): String? {
            val tableMarkdown = truncateTableMarkdown(block, cjk) ?: return null
            return buildString {
                if (block.contextBefore.isNotBlank()) {
                    appendLine(if (cjk) "【上文（仅作衔接参考，不要复述）】" else "[Context before - for continuity only, do not repeat]")
                    appendLine(block.contextBefore)
                    appendLine()
                }
                appendLine(if (cjk) "【表格】" else "[Table]")
                appendLine(tableMarkdown)
                if (block.contextAfter.isNotBlank()) {
                    appendLine()
                    appendLine(if (cjk) "【下文（仅作衔接参考，不要复述）】" else "[Context after - for continuity only, do not repeat]")
                    append(block.contextAfter)
                }
            }
        }

        private fun truncateTableMarkdown(block: SpeechBlock.Table, cjk: Boolean): String? {
            val table = block.table
            val markdown = table.rawMarkdown
            if (markdown.length <= MAX_TABLE_INPUT_CHARS) return markdown
            val note = if (cjk) {
                "\n（表格已节选，全表共 ${table.rows.size} 行）"
            } else {
                "\n(Table excerpt; ${table.rows.size} rows in total)"
            }
            val end = markdown.lastIndexOf('\n', startIndex = MAX_TABLE_INPUT_CHARS - note.length)
            if (end < 0) return null
            val excerpt = markdown.substring(0, end)
            val hasDataRow = excerpt.lineSequence().drop(2).any { line ->
                splitTableCells(line)?.take(table.headers.size)?.any { cell ->
                    hasSpeakableContent(cleanTableCellForSpeech(cell))
                } == true
            }
            return if (hasDataRow) excerpt + note else null
        }
    }
}


private const val SYSTEM_PROMPT_ZH = """你是语音朗读助手。请把用户提供的 Markdown 表格改写成适合直接朗读的口语纯文本，使它与表格前后的正文自然衔接。
要求：
1. 用 2 到 4 句自然口语概括表格的核心对比与结论，像人在聊天时顺口讲清楚，不要逐格机械报菜名。
2. 严格忠实表格中已有的数字、单位和结论，绝不自行重新计算、编造或修改任何数值。
3. 若表格同时包含冗长算式和最终结果，重点报出各情形的关键条件与最终结论，略去繁琐的中间计算过程；若没有结果列，则简明口语化读出核心内容。
4. 将数学符号和常见英文缩写转成自然口语（如 × 读作“乘以”、≈ 读作“约等于”、1h 读作“1小时”、5min 读作“5分钟”）。
5. 只输出替代该表格的口语正文：不要复述上下文前后句，不要输出标题、列表编号、Markdown 标记、LaTeX 公式、圆括号或任何额外说明。"""

private const val SYSTEM_PROMPT_EN = """You are a voice reading assistant. Rewrite the provided Markdown table into concise, natural spoken plain text that flows smoothly between the surrounding sentences.
Rules:
1. Summarize the key comparisons and takeaways in 2 to 4 natural spoken sentences rather than reading cells mechanically.
2. Stay strictly faithful to all numbers, units, and facts in the table; never recalculate, guess, or modify any value.
3. When long formulas appear alongside final results, highlight the scenarios and outcomes rather than reciting long arithmetic; otherwise summarize the essential formulas clearly.
4. Verbalize math symbols and abbreviations naturally (for example, × as "times", ≈ as "about", 1h as "one hour").
5. Output only the spoken replacement for the table. Do not repeat surrounding context, and do not include headings, bullet points, Markdown, LaTeX, parentheses, or meta commentary."""
