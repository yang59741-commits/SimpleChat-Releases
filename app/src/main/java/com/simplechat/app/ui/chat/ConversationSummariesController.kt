package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.data.ConversationSummaries
import com.simplechat.app.data.Res
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.data.TITLE_MATERIAL_CHARS
import com.simplechat.app.data.TITLE_MAX_TOKENS
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.data.auxiliaryModel
import com.simplechat.app.data.cleanGeneratedTitle
import com.simplechat.app.data.derivedTitle
import com.simplechat.app.data.isAutoTitle
import com.simplechat.app.data.titleSystemPrompt
import com.simplechat.app.db.ConversationSummaryEntity
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.net.requestPlainText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** 服务端起名与本地首轮起名分别去重。后台检索摘要沿用单独的串行队列。 */
internal class ConversationSummariesController(private val chat: ChatSession) {
    private val currentConversationId get() = chat.currentConversationId
    private val messages = chat.messages
    private val repository = chat.repository
    private val chatApi = chat.chatApi
    private val openCodeSessionId = chat.openCodeSessionId
    private val stored get() = chat.configuration.stored
    private val currentConversationTitle get() = chat.conversations.currentConversationTitle

    /**
     * 已经向服务端要过标题的会话。
     *
     * 与 [titleGeneratedFor] 同一个作用：**每个会话只试一次**。
     * 标题不值得为它反复烧 token，兜底标题本来就是能看的。
     */
    private val serverTitleRequestedFor = mutableSetOf<String>()

    fun markTitleRequested(conversationId: String) {
        serverTitleRequestedFor.add(conversationId)
    }

    fun markTitleProvided(conversationId: String) {
        titleGeneratedFor.add(conversationId)
    }

    fun onLeave(id: String) = maybeSummarize(id, minNew = SUMMARY_NEW_ON_LEAVE, backfill = false)

    fun onReply(id: String) = maybeSummarize(id, minNew = SUMMARY_NEW_ON_REPLY, backfill = true)

    /**
     * 这一轮要不要请服务端顺手起个标题。
     *
     * 三条护栏与 [maybeGenerateTitle] 完全一致：只在首轮、只在标题还是兜底值、
     * 每个会话只试一次。区别只是"谁来起名"（服务端 vs 自己再发一轮请求）。
     */
    fun shouldRequestTitle(): Boolean {
        val id = currentConversationId ?: return false
        if (id in serverTitleRequestedFor) return false
        if (messages.count { it.role == MessageRole.USER } != 1) return false
        val current = currentConversationTitle ?: return true
        if (current.isBlank() || isAutoTitle(current)) return true
        val first = messages.firstOrNull { it.role == MessageRole.USER }?.content.orEmpty()
        return current == derivedTitle(first, Res.get(R.string.conversation_default_title))
    }

    // ── 会话标题 ──────────────────────────────────────────

    /**
     * 已经为哪个会话生成过标题。
     *
     * 在**发请求之前**就记下来：失败不再重试。标题不值得为它反复烧 token，
     * 兜底标题本来就是能看的。
     */
    private val titleGeneratedFor = mutableSetOf<String>()

    /**
     * 用辅助模型给会话起标题。
     *
     * 三条护栏，任何一条不满足就安静退出：
     * 1. **只在首轮**（会话里只有一条用户消息）—— 聊开了再改名字会让人莫名其妙；
     * 2. **标题还没被人改过** —— 用户自己改的名字永远优先；
     * 3. 每个会话只尝试一次。
     */
    fun maybeGenerateTitle(
        conversationId: String, path: List<UiMessage>, reply: UiMessage, titleAtSend: String?,
        model: ModelInfo, stored: StoredSettings,
    ) {
        if (conversationId in titleGeneratedFor || reply.content.isBlank()) return
        val users = path.filter { it.role == MessageRole.USER }
        if (users.size != 1) return
        val firstUser = users.first()

        val fallback = derivedTitle(firstUser.content, Res.get(R.string.conversation_default_title))
        val current = titleAtSend
        if (current != null && current != fallback && !isAutoTitle(current)) {
            // 用户已经改过名（或者这就是上一轮生成的结果）→ 别覆盖
            titleGeneratedFor.add(conversationId)
            return
        }

        titleGeneratedFor.add(conversationId)

        val material = buildString {
            appendLine(Res.get(R.string.prompt_role_user))
            appendLine(AlieStickers.compactionText(firstUser.content).take(TITLE_MATERIAL_CHARS))
            appendLine()
            appendLine(Res.get(R.string.prompt_role_assistant))
            append(AlieStickers.compactionText(reply.content).take(TITLE_MATERIAL_CHARS))
        }
        chat.scope.launch {
            val text = runCatching {
                chatApi.requestPlainText(
                    stored, model, openCodeSessionId, titleSystemPrompt(), material,
                    maxTokens = TITLE_MAX_TOKENS, temperature = 0.3,
                )
            }.getOrNull() ?: return@launch
            val title = cleanGeneratedTitle(text) ?: return@launch

            // 请求期间用户可能自己改了名 —— 落库前再确认一次
            val storedTitle = repository.findConversation(conversationId)?.title
            if (storedTitle != null && storedTitle != fallback) return@launch

            repository.renameConversation(conversationId, title)
            // 不用在这里同步顶栏：observeTitle 那条流会送回来
        }
    }

    // ── 会话检索摘要 ──────────────────────────────────────

    /** 排队中的摘要请求（主线程读写）；同一会话不重复排队。 */
    private val summaryPending = mutableSetOf<String>()
    /** 摘要一次只写一个：既不和自己抢，也不在后台并发烧 token。 */
    private val summaryLock = kotlinx.coroutines.sync.Mutex()

    /**
     * 用辅助模型为会话写检索摘要（见 [ConversationSummaries]）。
     *
     * 摘要进全文索引，让跨会话检索在用户换了说法时也能命中。
     * 设置里可关；没配 Key 或材料不够时安静退出，失败不重试（下次有新消息再说）。
     * [backfill] 时再顺带补一个缺摘要或摘要过期的旧会话，逐步覆盖升级前的历史。
     */
    private fun maybeSummarize(conversationId: String, minNew: Int, backfill: Boolean) {
        if (!chat.configuration.globalSettings.conversationSummaries) return
        if (!summaryPending.add(conversationId)) return
        chat.scope.launch {
            try {
                summaryLock.withLock {
                    summarizeConversation(conversationId, minNew)
                    if (backfill) {
                        for (id in repository.staleSummaryCandidates(conversationId, SUMMARY_BACKFILL_SCAN)) {
                            if (!stored.conversationSummaries) break
                            if (summarizeConversation(id, SUMMARY_NEW_ON_LEAVE)) break
                        }
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 摘要只是检索的加分项，失败不打扰用户
            } finally {
                summaryPending.remove(conversationId)
            }
        }
    }

    /** 真的发了请求（不论成败）返回 true；不需要摘要返回 false。 */
    private suspend fun summarizeConversation(conversationId: String, minNew: Int): Boolean {
        val (title, path) = repository.summaryMaterial(conversationId) ?: return false
        val existing = repository.conversationSummary(conversationId)?.takeIf { ConversationSummaries.matchesPath(path, it) }
        if (!ConversationSummaries.needsSummary(path, existing, minNew)) return false

        val material = ConversationSummaries.material(title, existing?.summary, path)
        val connection = chat.configuration.settingsForConversation(conversationId)?.auxiliaryConnection() ?: return false
        val text = try {
            chatApi.requestPlainText(
                connection, connection.auxiliaryModel(), openCodeSessionId, ConversationSummaries.SYSTEM_PROMPT, material,
                maxTokens = SUMMARY_MAX_TOKENS, temperature = 0.2,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return true
        }
        val parsed = text?.let(ConversationSummaries::parse) ?: return true
        repository.saveConversationSummary(
            ConversationSummaryEntity(
                conversationId = conversationId,
                summary = parsed.summary,
                keywords = parsed.keywords.joinToString("、"),
                messageCount = path.size,
                throughMessageId = path.last().id,
                updatedAt = System.currentTimeMillis(),
            )
        )
        return true
    }
}

/** 回复落地后，攒够这么多条新消息才重写摘要。 */
private const val SUMMARY_NEW_ON_REPLY = 4
/** 离开会话 / 回填旧会话时的门槛：低一些，免得最后两条永远进不了摘要。 */
private const val SUMMARY_NEW_ON_LEAVE = 2
/** 每次回填最多检查多少个旧会话（短会话不需要摘要，会被跳过）。 */
private const val SUMMARY_BACKFILL_SCAN = 30
private const val SUMMARY_MAX_TOKENS = 400
