package com.simplechat.app.ui.chat

import com.simplechat.app.chat.withoutAssistantCitations
import com.simplechat.app.data.ApiImage
import com.simplechat.app.data.Attachment
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.anthropic.AnthropicMessageParam
import com.simplechat.app.net.anthropic.AnthropicRequest
import com.simplechat.app.net.anthropic.AnthropicThinking
import com.simplechat.app.net.anthropic.AnthropicTitle
import com.simplechat.app.net.anthropic.AnthropicTool
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 把当前会话装配成 Anthropic 兼容通道的请求体。
 *
 * 与 OpenAI 通道的 `buildRequestMessages` 是**两套**，不是一份带分支的：
 * 两条协议的"消息"根本不是同一个东西 —— 一边是 `role + content`，
 * 另一边是 `role + 块数组`，而且只有后者能带思考签名、工具调用与网页结果。
 *
 * 纯函数，有单测（`AnthropicRequestBuilderTest`）。这一层错了只表现为
 * "模型答非所问 / 搜索不触发 / 400"，从界面上完全看不出是哪一环。
 *
 * ### 回传规则（逐条对齐官方协议）
 *
 * | 块 | 历史里回传 | 说明 |
 * |---|---|---|
 * | `text` | ✅ 拼接成一块 | citations 去掉（服务端忽略） |
 * | `thinking` | ❌ | 只有**续写**时保留本轮这一条（含签名） |
 * | `search_result` | ❌ | 历史搜索结果不回传 |
 * | `tool_use(open_page/find_in_page)` | ❌ | 边想边搜的过程不进历史 |
 * | `tool_use(read_link)` + `fetch_result` | ✅ 原样 | 服务端靠 signature 解密恢复网页正文 |
 */
internal fun buildAnthropicRequest(
    model: String,
    systemPrompt: String,
    path: List<UiMessage>,
    searchEnabled: Boolean,
    thinkingEnabled: Boolean,
    requestTitle: Boolean,
    latestReminder: String?,
    maxTokens: Int? = null,
    /** 续写：把这条 assistant 当作末尾前缀发出去，服务端据此接着写。 */
    prefix: UiMessage? = null,
    turnContext: TurnContext? = null,
    assistantStickersEnabled: Boolean = true,
    promptCaching: Boolean = false,
    nativeClaude: Boolean = false,
    recap: String? = null,
    continuationInstruction: () -> String = { com.simplechat.app.data.Res.get(com.simplechat.app.R.string.chat_resume_instruction) },
): AnthropicRequest {
    val messages = mutableListOf<AnthropicMessageParam>()
    var pendingImageContext: AnthropicMessageParam? = null

    path.forEachIndexed { index, message ->
        val isImageContext = message.role == MessageRole.USER && message.id.endsWith("-image-context")
        if (isImageContext && index < path.lastIndex && path[index + 1].role == MessageRole.USER) {
            val param = userParam(message, assistantStickersEnabled)
            pendingImageContext = pendingImageContext?.let { mergeUserParams(it, param) } ?: param
            return@forEachIndexed
        }
        // 提醒快照只挂在本轮提问之前：需要的是"现在几点、在哪儿"，历史时间点是噪音
        val isLast = index == path.lastIndex
        val nativeReminder = latestReminder?.takeIf { isLast && nativeClaude && message.role == MessageRole.USER }
        if (isLast && latestReminder != null && nativeReminder == null) {
            messages += AnthropicMessageParam(
                role = if (nativeClaude) AnthropicMessageParam.RoleUser else AnthropicMessageParam.RoleReminder,
                content = JsonPrimitive(latestReminder),
            )
        }
        if (message.role == MessageRole.USER) {
            val rawParam = userParam(message, assistantStickersEnabled)
            val withCtx = rawParam.copy(content = rawParam.content.withTurnContext(message, turnContext))
            val withImageCtx = pendingImageContext?.let { mergeUserParams(it, withCtx) } ?: withCtx
            pendingImageContext = null
            val combined = if (nativeReminder != null) {
                mergeUserParams(
                    AnthropicMessageParam(AnthropicMessageParam.RoleUser, JsonPrimitive(nativeReminder)),
                    withImageCtx,
                )
            } else {
                withImageCtx
            }
            val prev = messages.lastOrNull()
            if (prev != null && prev.role == AnthropicMessageParam.RoleUser) {
                messages[messages.lastIndex] = mergeUserParams(prev, combined)
            } else {
                messages += combined
            }
        } else {
            pendingImageContext?.let {
                messages += it
                pendingImageContext = null
            }
            val content = assistantContent(
                message = message,
                normalizeStickers = true,
                includeReadLinks = !nativeClaude,
                assistantStickersEnabled = assistantStickersEnabled,
            )
            // 一条既没正文也没工具痕迹的 assistant 发出去就是空块，服务端会 400
            if (isSendable(content)) {
                messages += AnthropicMessageParam(
                    role = AnthropicMessageParam.RoleAssistant,
                    content = JsonArray(content),
                )
            }
        }
    }
    pendingImageContext?.let { messages += it }

    prefix?.let { tail ->
        val content = assistantContent(tail, keepThinking = thinkingEnabled && !nativeClaude, includeReadLinks = !nativeClaude)
        if (isSendable(content)) {
            messages += AnthropicMessageParam(
                role = AnthropicMessageParam.RoleAssistant,
                content = JsonArray(content),
            )
        }
        if (nativeClaude) messages += AnthropicMessageParam(
            AnthropicMessageParam.RoleUser, JsonPrimitive(continuationInstruction()),
        )
    }

    val staticSystem = systemPrompt.trim().ifBlank { if (nativeClaude) "" else DefaultSystemPrompt }
    return AnthropicRequest(
        model = model,
        system = listOfNotNull(staticSystem, recap).filter(String::isNotBlank).joinToString("\n\n"),
        cacheableSystem = staticSystem,
        messages = messages,
        thinking = if (thinkingEnabled) AnthropicThinking.Enabled else AnthropicThinking.Disabled,
        tools = buildList {
            // 读链接始终开着（用户贴了 URL 就该被读），搜索才受开关控制
            if (!nativeClaude) add(AnthropicTool.ReadUrl)
            if (searchEnabled) add(if (nativeClaude) AnthropicTool.NativeWebSearch else AnthropicTool.WebSearch)
        },
        title = if (requestTitle && !nativeClaude) AnthropicTitle() else null,
        maxTokens = maxTokens?.takeIf { it > 0 },
        promptCaching = promptCaching,
        nativeClaude = nativeClaude,
    )
}

/**
 * 将相邻的两条 `user` 消息合并为单条块数组消息，避免 `generatedImageContext`
 * 在严格交替角色协议上触发 HTTP 400。
 */
internal fun mergeAdjacentUsers(messages: List<AnthropicMessageParam>): List<AnthropicMessageParam> {
    if (messages.size < 2) return messages
    val result = ArrayList<AnthropicMessageParam>(messages.size)
    for (msg in messages) {
        val prev = result.lastOrNull()
        if (prev != null &&
            prev.role == AnthropicMessageParam.RoleUser &&
            msg.role == AnthropicMessageParam.RoleUser
        ) {
            result[result.lastIndex] = mergeUserParams(prev, msg)
        } else {
            result += msg
        }
    }
    return result
}

private fun mergeUserParams(first: AnthropicMessageParam, second: AnthropicMessageParam): AnthropicMessageParam {
    val combined = buildJsonArray {
        first.content.asBlocks().forEach(::add)
        second.content.asBlocks().forEach(::add)
    }
    return first.copy(content = combined)
}

private fun JsonElement.asBlocks(): List<JsonElement> = when (this) {
    is JsonArray -> this
    is JsonPrimitive -> content.takeIf { it.isNotBlank() }?.let { text ->
        listOf(buildJsonObject { put("type", "text"); put("text", text) })
    }.orEmpty()
    else -> listOf(this)
}

/**
 * `system` 在协议里必填且非空，用户又可能一个预设都没配。
 * 此时用一句助手身份说明兜底 —— 与官方 Chat Demo 发给服务端的同一句。
 */
internal const val DefaultSystemPrompt = "该助手为DeepSeek，由深度求索公司创造。"

/**
 * 一条 user 消息的 `content`。
 *
 * 三种形态，按"能简单就简单"排（与 OpenAI 通道的 `userContent` 同一条原则）：
 *
 * | 附件 | content |
 * |---|---|
 * | 无 | 纯字符串 |
 * | 只有文本文件 | 纯字符串（附件按定界块拼进正文） |
 * | 有图片 | 块数组：先图后文 |
 *
 * 图片走 `source.type = base64`（不是 OpenAI 的 `image_url` + data URL）：
 * 这是 Anthropic 协议的写法，也是本项目不引入 Files API 上传链路时唯一的选择。
 */
private fun userParam(message: UiMessage, assistantStickersEnabled: Boolean): AnthropicMessageParam {
    val text = bodyText(message, assistantStickersEnabled)
    /*
     * 只发**有内容**的图片。
     *
     * 落盘附件的 `data` 默认是空的，要靠 `prepareRequestAttachments` 读回；
     * 万一某条路径漏了这一步，这里必须把空图挡掉 —— 空 base64 发上去，
     * 服务端只会回 `unsupported image`，而且整个会话每轮都会失败。
     * 少一张图 < 整个会话发不出去。
     */
    val media = message.attachments.filter { it.isOriginal || (it.isImage && it.data.isNotBlank()) }
    if (media.isEmpty()) {
        return AnthropicMessageParam(
            role = AnthropicMessageParam.RoleUser,
            content = JsonPrimitive(text),
        )
    }
    return AnthropicMessageParam(
        role = AnthropicMessageParam.RoleUser,
        content = buildJsonArray {
            // 先图后文：块数组是有序的，图片放在问题前面才符合"这是我看的资料"的语序
            media.forEach { attachment ->
                val pdf = attachment.isOriginal
                if (pdf) require(attachment.mime == "application/pdf" && attachment.data.isNotBlank())
                addJsonObject {
                    put("type", if (pdf) "document" else "image")
                    put(
                        "source",
                        buildJsonObject {
                            put("type", "base64")
                            put("media_type", if (pdf) attachment.mime else ApiImage.legalMediaType(attachment.mime))
                            put("data", attachment.data)
                        },
                    )
                }
            }
            if (text.isNotBlank()) {
                addJsonObject {
                    put("type", "text")
                    put("text", text)
                }
            }
        },
    )
}

/** 正文 + 文本附件拼成的一段话（附件用定界块，模型才分得清哪段是资料）。 */
private fun bodyText(message: UiMessage, assistantStickersEnabled: Boolean): String {
    val textFiles = message.attachments.filter { it.kind == Attachment.Kind.TEXT }
    val text = AlieStickers.outgoingText(message.content, isUser = true, assistantStickersEnabled = assistantStickersEnabled)
    if (textFiles.isEmpty()) return text
    return buildString {
        append(text)
        textFiles.forEach { file ->
            if (isNotEmpty()) appendLine()
            appendLine()
            append(file.toPromptBlock())
        }
    }.trim()
}

/** 块数组里至少得有一块真内容，否则不发出这条消息。 */
private fun isSendable(blocks: List<JsonElement>): Boolean = blocks.isNotEmpty()

/**
 * 一条 assistant 消息的块数组。
 *
 * [keepThinking] 只对**续写前缀**为 true：官方协议要求历史轮次的思考不回传
 * （回了既浪费 token，也可能让服务端把旧思考当成新前缀），而本轮续写必须带上
 * 思考与其签名，否则服务端没有可续的上下文。
 *
 * 文本块在遇到"要发出去的非文本块"时才切分 —— 被丢弃的搜索块不应该把
 * 两段连续正文切成两块。
 */
private fun assistantContent(
    message: UiMessage,
    keepThinking: Boolean = false,
    normalizeStickers: Boolean = false,
    includeReadLinks: Boolean = true,
    assistantStickersEnabled: Boolean = true,
): List<JsonElement> {
    val blocks = message.replyContentBlocks()
    val out = mutableListOf<JsonElement>()
    // 缺少有效签名的读链接：调用与结果都不回传，否则服务端解不开
    val unsigned = blocks
        .filterIsInstance<ReplyBlock.FetchResult>()
        .filter { it.kind == ReadLinkKind && !it.failed && it.signature.isNullOrBlank() }
        .map { it.toolUseId }
        .toSet()

    val rawTexts = blocks.filterIsInstance<ReplyBlock.Text>().map { it.text }
    val hasStickers = normalizeStickers && rawTexts.any { AlieStickers.mayContainSticker(it, false) }
    val hasInterleavingBlocks = blocks.any { block ->
        when (block) {
            is ReplyBlock.Thinking -> keepThinking && block.thinking.isNotBlank()
            is ReplyBlock.ToolUse -> includeReadLinks && block.kind == ReadLinkKind && block.id !in unsigned
            is ReplyBlock.FetchResult -> includeReadLinks && block.kind == ReadLinkKind && block.toolUseId !in unsigned
            is ReplyBlock.Text, is ReplyBlock.SearchResult -> false
        }
    }
    if (hasStickers && !hasInterleavingBlocks) {
        val combined = AlieStickers.outgoingText(
            raw = message.withoutAssistantCitations(rawTexts.joinToString("")),
            isUser = false,
            assistantStickersEnabled = assistantStickersEnabled,
        )
        return listOfNotNull(textBlock(combined))
    }

    val cleanedTexts = if (hasStickers) AlieStickers.withoutStickersInBlocks(rawTexts) else rawTexts
    val trailingSticker = if (hasStickers) {
        AlieStickers.parse(rawTexts.joinToString(""), streaming = false, singleTrailing = true).trailing.lastOrNull()
    } else null
    var textIndex = 0

    val buffer = StringBuilder()
    var flushedAnyText = false
    fun flush(isFinal: Boolean = false) {
        var chunk = buffer.toString()
        buffer.clear()
        if (normalizeStickers) chunk = message.withoutAssistantCitations(chunk)
        if (hasStickers) {
            if (!flushedAnyText) chunk = chunk.trimStart('\r', '\n', ' ', '\t')
            if (isFinal) chunk = chunk.trimEnd()
            if (isFinal && trailingSticker != null) {
                chunk = if (assistantStickersEnabled) {
                    if (chunk.isEmpty()) trailingSticker.token else "$chunk\n${trailingSticker.token}"
                } else {
                    chunk.ifBlank { if (!flushedAnyText && out.isEmpty()) "（发送了「${trailingSticker.label}」表情）" else "" }
                }
            }
        }
        textBlock(chunk)?.let {
            out += it
            flushedAnyText = true
        }
    }

    blocks.forEach { block ->
        when (block) {
            is ReplyBlock.Text -> buffer.append(cleanedTexts[textIndex++])

            is ReplyBlock.Thinking -> {
                if (!keepThinking) return@forEach
                // 空白思考不改变续写位置，也不该把两段正文隔开
                if (block.thinking.isBlank()) return@forEach
                flush()
                out += buildJsonObject {
                    put("type", "thinking")
                    put("thinking", block.thinking)
                    put("signature", block.signature.orEmpty())
                }
            }

            is ReplyBlock.ToolUse -> {
                if (!includeReadLinks || block.kind != ReadLinkKind || block.id in unsigned) return@forEach
                flush()
                out += buildJsonObject {
                    put("type", "server_tool_use")
                    put("id", block.id)
                    put("name", block.name)
                    put("kind", block.kind)
                    put(
                        "input",
                        buildJsonObject {
                            put("action", block.action)
                            put("url", block.url)
                        },
                    )
                }
            }

            is ReplyBlock.FetchResult -> {
                if (!includeReadLinks || block.kind != ReadLinkKind || block.toolUseId in unsigned) return@forEach
                flush()
                out += buildJsonObject {
                    put("type", "web_fetch_tool_result")
                    put("tool_use_id", block.toolUseId)
                    put("kind", block.kind)
                    block.signature?.let { put("signature", it) }
                    put("content", fetchContent(block))
                }
            }

            // 搜索结果不回传
            is ReplyBlock.SearchResult -> Unit
        }
    }
    flush(isFinal = true)
    return out
}

private fun fetchContent(block: ReplyBlock.FetchResult): JsonElement = buildJsonObject {
    if (block.failed) {
        put("type", "web_fetch_tool_result_error")
        put("error_code", "unavailable")
        return@buildJsonObject
    }
    put("type", "web_fetch_result")
    put("url", block.url)
    put("title", block.title)
    put("published_at", block.publishedAt)
    put(
        "content",
        buildJsonObject {
            put("type", "document")
            put("title", block.title)
            // 页面正文是加密下发的，客户端只回传签名；这里只能是空串
            put(
                "source",
                buildJsonObject {
                    put("type", "text")
                    put("media_type", "text/plain")
                    put("data", "")
                },
            )
        },
    )
}

private fun textBlock(text: String): JsonElement? {
    if (text.isEmpty()) return null
    return buildJsonObject {
        put("type", "text")
        put("text", text)
    }
}

/** 读链接的 kind 字面值。集中一处，免得散落各处的字符串拼错还查不出来。 */
internal const val ReadLinkKind = "read_link"
