package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.anthropic.AnthropicMessageParam
import com.simplechat.app.net.anthropic.AnthropicTool
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 扩展通道的请求装配。
 *
 * 这一层错了只表现为「模型答非所问 / 搜索不触发 / 400」，从界面上完全看不出
 * 是哪一环 —— 所以每条协议规则都单独钉一个用例。
 */
class AnthropicRequestBuilderTest {

    private fun user(text: String, attachments: List<Attachment> = emptyList()) = UiMessage(
        id = "u-$text",
        role = MessageRole.USER,
        content = text,
        attachments = attachments,
        model = null,
    )

    private fun assistant(
        text: String,
        timeline: List<ReplyBlock> = emptyList(),
        stopReason: String? = null,
    ) = UiMessage(
        id = "a-$text",
        role = MessageRole.ASSISTANT,
        content = text,
        model = "deepseek-flash",
        timeline = timeline,
        stopReason = stopReason,
    )

    private fun build(
        path: List<UiMessage>,
        search: Boolean = false,
        thinking: Boolean = false,
        title: Boolean = false,
        reminder: String? = null,
        maxTokens: Int? = null,
        prefix: UiMessage? = null,
        system: String = "",
        turnContext: TurnContext? = null,
        recap: String? = null,
    ) = buildAnthropicRequest(
        model = "deepseek-flash",
        systemPrompt = system,
        recap = recap,
        path = path,
        searchEnabled = search,
        thinkingEnabled = thinking,
        requestTitle = title,
        latestReminder = reminder,
        maxTokens = maxTokens,
        prefix = prefix,
        turnContext = turnContext,
    )

    @Test fun changingCompactionSummaryKeepsTheSameCacheableSystem() {
        val a = build(listOf(user("hello")), system = "Persona", recap = "First summary")
        val b = build(listOf(user("hello")), system = "Persona", recap = "Second summary")
        assertEquals("Persona", a.cacheableSystem)
        assertEquals(a.cacheableSystem, b.cacheableSystem)
        assertEquals("Persona\n\nFirst summary", a.system)
        assertEquals("Persona\n\nSecond summary", b.system)
    }

    // ── 系统提示词与工具 ──────────────────────────────────

    @Test
    fun `receipt-only history and continuation both keep the original answer`() {
        val source = LocalReference("memory", "abc", "偏好", "茶", alias = "M1")
        val receipt = ReplyBlock.Text("", localReferences = listOf(source))
        val reply = assistant("喜欢茶。[M1]", listOf(receipt))

        val history = build(listOf(user("问"), reply, user("继续")))
        assertEquals("喜欢茶。", history.messages[1].content.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
        val prefix = build(listOf(user("问")), prefix = reply)
        assertEquals(reply.content, prefix.messages.last().content.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)

        val accumulator = ReplyAccumulator()
        accumulator.seed(reply.replyContentBlocks())
        accumulator.consume(com.simplechat.app.net.StreamEvent.BlockStart(0, ReplyBlock.Text("新段落")), 0)
        assertEquals(reply.content + "新段落", accumulator.answer)
    }

    @Test
    fun `history joins adjacent text blocks before interpreting citation or code boundaries`() {
        val source = LocalReference("memory", "abc", "偏好", "茶", alias = "M1")
        val reply = assistant("", listOf(
            ReplyBlock.Text("答[M"), ReplyBlock.Text("1]，例：`"),
            ReplyBlock.Text("[M1]`。"), ReplyBlock.Text("", localReferences = listOf(source)),
        ))
        val blocks = build(listOf(user("问"), reply)).messages.last().content.jsonArray
        assertEquals("答，例：`[M1]`。", blocks.single().jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `系统提示词为空时用身份说明兜底`() {
        val request = build(listOf(user("你好")))
        assertEquals(DefaultSystemPrompt, request.system)
    }

    @Test
    fun `系统提示词原样透出`() {
        val request = build(listOf(user("你好")), system = "  保持第三人称  ")
        assertEquals("保持第三人称", request.system)
    }

    @Test
    fun `读链接始终声明，搜索受开关控制`() {
        assertEquals(listOf(AnthropicTool.ReadUrl), build(listOf(user("你好"))).tools)
        assertEquals(
            listOf(AnthropicTool.ReadUrl, AnthropicTool.WebSearch),
            build(listOf(user("你好")), search = true).tools,
        )
    }

    @Test
    fun `原生 Claude 联网搜索序列化 max_uses 为 3 且 DeepSeek 与自定义工具省略 max_uses`() {
        val json = ChatApi.defaultJson()

        val nativeReq = buildAnthropicRequest(
            model = "claude-sonnet-4-6",
            systemPrompt = "system",
            path = listOf(user("查一下")),
            searchEnabled = true,
            thinkingEnabled = false,
            requestTitle = false,
            latestReminder = null,
            nativeClaude = true,
        )
        val nativeWire = json.parseToJsonElement(nativeReq.toWireJson(json)).jsonObject
        val nativeTool = nativeWire.getValue("tools").jsonArray.single().jsonObject
        assertEquals("web_search_20250305", nativeTool.getValue("type").jsonPrimitive.content)
        assertEquals("web_search", nativeTool.getValue("name").jsonPrimitive.content)
        assertEquals(3, nativeTool.getValue("max_uses").jsonPrimitive.int)

        val deepSeekReq = build(listOf(user("查一下")), search = true).copy(
            tools = listOf(
                AnthropicTool.ReadUrl,
                AnthropicTool.WebSearch,
                AnthropicTool(name = "notes", inputSchema = json.parseToJsonElement("""{"type":"object"}""")),
            ),
        )
        val deepSeekWire = json.parseToJsonElement(deepSeekReq.toWireJson(json)).jsonObject
        val deepSeekTools = deepSeekWire.getValue("tools").jsonArray.map { it.jsonObject }
        assertEquals(3, deepSeekTools.size)
        deepSeekTools.forEach { tool ->
            assertFalse("Non-native tools must omit max_uses: $tool", tool.containsKey("max_uses"))
        }

        val mappedNativeWire = json.parseToJsonElement(deepSeekReq.toWireJson(json, nativeClaude = true)).jsonObject
        val mappedTools = mappedNativeWire.getValue("tools").jsonArray.map { it.jsonObject }
        assertEquals(2, mappedTools.size)
        assertEquals(3, mappedTools[0].getValue("max_uses").jsonPrimitive.int)
        assertFalse(mappedTools[1].containsKey("max_uses"))
    }

    @Test
    fun `思考开关映射到 thinking 字段`() {
        assertEquals("disabled", build(listOf(user("你好"))).thinking.type)
        assertEquals("enabled", build(listOf(user("你好")), thinking = true).thinking.type)
    }

    @Test
    fun `安全审核档位始终为 high（扩展模式的开关）`() {
        assertEquals("high", build(listOf(user("你好"))).safetyCheck.level)
    }

    @Test
    fun `标题只在请求时才带`() {
        assertNull(build(listOf(user("你好"))).title)
        assertEquals(true, build(listOf(user("你好")), title = true).title?.enabled)
    }

    @Test
    fun `输出上限为 0 或空时不发`() {
        assertNull(build(listOf(user("你好")), maxTokens = null).maxTokens)
        assertNull(build(listOf(user("你好")), maxTokens = 0).maxTokens)
        assertEquals(8192, build(listOf(user("你好")), maxTokens = 8192).maxTokens)
    }

    // ── 时间地点提醒 ──────────────────────────────────────

    @Test
    fun `提醒插在本轮提问之前`() {
        val request = build(
            listOf(user("第一问"), assistant("第一答"), user("第二问")),
            reminder = "2026-11-14,星期六,杭州,Android,中文",
        )
        assertEquals(4, request.messages.size)
        assertEquals(AnthropicMessageParam.RoleReminder, request.messages[2].role)
        assertEquals("2026-11-14,星期六,杭州,Android,中文", request.messages[2].content.jsonPrimitive.content)
        assertEquals(AnthropicMessageParam.RoleUser, request.messages[3].role)
    }

    @Test
    fun `没有提醒时不插空消息`() {
        val request = build(listOf(user("你好")))
        assertEquals(1, request.messages.size)
    }

    // ── 用户消息与附件 ────────────────────────────────────

    @Test
    fun `换轮后历史恢复原文且本轮背景跟在最后一个图文块之后`() {
        val history = listOf(user("最早的问题"), assistant("最早的回答"))
        val first = user("第一问")
        val firstPath = history + first
        val previous = build(firstPath, turnContext = TurnContext(first.id, "旧背景"))
        val image = Attachment(Attachment.Kind.IMAGE, "a.png", "image/png", "QUJD")
        val next = user("第二问", listOf(image))
        val path = firstPath + assistant("第一答") + next
        val reminder = "2026-11-14,星期六,杭州,Android,中文"
        val plain = build(path, reminder = reminder, prefix = assistant("续写"))
        val current = build(path, reminder = reminder, prefix = assistant("续写"), turnContext = TurnContext(next.id, "新背景"))

        assertEquals(previous.messages.take(history.size), current.messages.take(history.size))
        assertTrue(previous.messages.last().content.jsonPrimitive.content.endsWith("旧背景"))
        assertEquals(first.content, current.messages[history.size].content.jsonPrimitive.content)
        assertEquals(plain.messages.dropLast(2), current.messages.dropLast(2))
        assertEquals(plain.messages.last(), current.messages.last())
        val blocks = current.messages[current.messages.lastIndex - 1].content.jsonArray
        assertEquals(plain.messages[plain.messages.lastIndex - 1].content.jsonArray, blocks.dropLast(1))
        assertEquals("text", blocks.last().jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(blocks.last().jsonObject["text"]!!.jsonPrimitive.content.endsWith("新背景"))
    }

    @Test
    fun `纯文本用户消息用字符串 content`() {
        val request = build(listOf(user("你好")))
        assertTrue(request.messages.single().content is JsonPrimitive)
    }

    @Test
    fun `图片走 base64 块，先图后文`() {
        val image = Attachment(
            kind = Attachment.Kind.IMAGE,
            name = "a.png",
            mime = "image/png",
            data = "QUJD",
        )
        val request = build(listOf(user("这是什么", listOf(image))))
        val blocks = request.messages.single().content.jsonArray
        assertEquals(2, blocks.size)
        val imageBlock = blocks[0].jsonObject
        assertEquals("image", imageBlock["type"]!!.jsonPrimitive.content)
        val source = imageBlock["source"]!!.jsonObject
        assertEquals("base64", source["type"]!!.jsonPrimitive.content)
        assertEquals("image/png", source["media_type"]!!.jsonPrimitive.content)
        assertEquals("QUJD", source["data"]!!.jsonPrimitive.content)
        assertEquals("这是什么", blocks[1].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `文本附件拼进正文而不是单独成块`() {
        val file = Attachment(kind = Attachment.Kind.TEXT, name = "设定.md", data = "世界观")
        val request = build(listOf(user("按这个写", listOf(file))))
        val content = request.messages.single().content.jsonPrimitive.content
        assertTrue(content.startsWith("按这个写"))
        assertTrue(content.contains("世界观"))
    }

    // ── assistant 历史回传规则 ────────────────────────────

    @Test
    fun `历史里的思考不回传`() {
        val reply = assistant(
            "正文",
            timeline = listOf(
                ReplyBlock.Thinking("想过", signature = "sig"),
                ReplyBlock.Text("正文"),
            ),
        )
        val blocks = build(listOf(user("问"), reply)).messages[1].content.jsonArray
        assertEquals(1, blocks.size)
        assertEquals("text", blocks[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("正文", blocks[0].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `历史里的搜索结果不回传`() {
        val reply = assistant(
            "正文",
            timeline = listOf(
                ReplyBlock.ToolUse("t1", "deepseek_web_search", "search", "search", listOf("q")),
                ReplyBlock.SearchResult("t1", "search", emptyList()),
                ReplyBlock.Text("正文"),
            ),
        )
        val blocks = build(listOf(user("问"), reply)).messages[1].content.jsonArray
        assertEquals(1, blocks.size)
        assertEquals("text", blocks[0].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `读链接的调用与结果连同签名原样回传`() {
        val reply = assistant(
            "正文",
            timeline = listOf(
                ReplyBlock.ToolUse(
                    id = "rl1",
                    name = "deepseek_read_url",
                    kind = ReadLinkKind,
                    action = "read_link",
                    url = "https://e.com",
                ),
                ReplyBlock.FetchResult(
                    toolUseId = "rl1",
                    kind = ReadLinkKind,
                    url = "https://e.com",
                    title = "页面",
                    signature = "sig-1",
                ),
                ReplyBlock.Text("正文"),
            ),
        )
        val blocks = build(listOf(user("问"), reply)).messages[1].content.jsonArray
        assertEquals(3, blocks.size)
        assertEquals("server_tool_use", blocks[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("read_link", blocks[0].jsonObject["kind"]!!.jsonPrimitive.content)
        assertEquals("web_fetch_tool_result", blocks[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("sig-1", blocks[1].jsonObject["signature"]!!.jsonPrimitive.content)
        assertEquals("text", blocks[2].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `缺少有效签名的读链接整对丢弃`() {
        val reply = assistant(
            "正文",
            timeline = listOf(
                ReplyBlock.ToolUse(
                    id = "rl1",
                    name = "deepseek_read_url",
                    kind = ReadLinkKind,
                    action = "read_link",
                    url = "https://e.com",
                ),
                ReplyBlock.FetchResult(
                    toolUseId = "rl1",
                    kind = ReadLinkKind,
                    url = "https://e.com",
                    signature = null,
                ),
                ReplyBlock.Text("正文"),
            ),
        )
        val blocks = build(listOf(user("问"), reply)).messages[1].content.jsonArray
        assertEquals(1, blocks.size)
        assertEquals("text", blocks[0].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `没有时间线的老回复按一段正文回传`() {
        val reply = assistant("老消息")
        val blocks = build(listOf(user("问"), reply)).messages[1].content.jsonArray
        assertEquals(1, blocks.size)
        assertEquals("老消息", blocks[0].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `内容为空的 assistant 不进请求`() {
        val empty = assistant("", timeline = emptyList())
        val request = build(listOf(user("问"), empty))
        assertEquals(1, request.messages.size)
    }

    @Test
    fun `相邻正文块合并成一块`() {
        val reply = assistant(
            "",
            timeline = listOf(ReplyBlock.Text("甲"), ReplyBlock.Text("乙")),
        )
        val blocks = build(listOf(user("问"), reply)).messages[1].content.jsonArray
        assertEquals(1, blocks.size)
        assertEquals("甲乙", blocks[0].jsonObject["text"]!!.jsonPrimitive.content)
    }

    // ── 续写前缀 ──────────────────────────────────────────

    @Test
    fun `续写把本轮回答作为末尾 assistant 发出去`() {
        val prefix = assistant(
            "写到一半",
            timeline = listOf(ReplyBlock.Text("写到一半")),
            stopReason = "max_tokens",
        )
        val request = build(listOf(user("写故事")), prefix = prefix)
        assertEquals(2, request.messages.size)
        assertEquals(AnthropicMessageParam.RoleAssistant, request.messages.last().role)
    }

    @Test
    fun `续写开启思考时带上本轮思考及其签名`() {
        val prefix = assistant(
            "正文",
            timeline = listOf(
                ReplyBlock.Thinking("想过", signature = "sig"),
                ReplyBlock.Text("正文"),
            ),
        )
        val blocks = build(listOf(user("问")), thinking = true, prefix = prefix)
            .messages.last().content.jsonArray
        assertEquals(2, blocks.size)
        assertEquals("thinking", blocks[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("sig", blocks[0].jsonObject["signature"]!!.jsonPrimitive.content)
    }

    @Test
    fun `续写关闭思考时不带思考块`() {
        val prefix = assistant(
            "正文",
            timeline = listOf(
                ReplyBlock.Thinking("想过", signature = "sig"),
                ReplyBlock.Text("正文"),
            ),
        )
        val blocks = build(listOf(user("问")), thinking = false, prefix = prefix)
            .messages.last().content.jsonArray
        assertEquals(1, blocks.size)
        assertEquals("text", blocks[0].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `续写前缀为空时整条不追加`() {
        val prefix = assistant("", timeline = emptyList())
        val request = build(listOf(user("问")), prefix = prefix)
        assertEquals(1, request.messages.size)
    }

    // ── 图片：底线是"不发出服务端一定拒的块" ─────────────────

    private fun image(data: String, mime: String = "image/jpeg") = Attachment(
        kind = Attachment.Kind.IMAGE,
        name = "图",
        mime = mime,
        data = data,
        width = 10,
        height = 10,
    )

    @Test
    fun `图片按服务端要求的 base64 块发出`() {
        val request = build(listOf(user("看图", listOf(image("/9j/AAA")))))
        val blocks = request.messages.single().content.jsonArray
        assertEquals(2, blocks.size)
        assertEquals("image", blocks[0].jsonObject["type"]!!.jsonPrimitive.content)
        val source = blocks[0].jsonObject["source"]!!.jsonObject
        assertEquals("base64", source["type"]!!.jsonPrimitive.content)
        assertEquals("image/jpeg", source["media_type"]!!.jsonPrimitive.content)
        assertEquals("/9j/AAA", source["data"]!!.jsonPrimitive.content)
    }

    @Test
    fun `media_type 只认协议允许的四个值`() {
        // 历史数据里出现过 image/jpg、image/heic 之类：原样发出去就是 400
        val request = build(listOf(user("看图", listOf(image("/9j/AAA", mime = "image/heic")))))
        val source = request.messages.single().content.jsonArray[0]
            .jsonObject["source"]!!.jsonObject
        assertEquals("image/jpeg", source["media_type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `没有字节的图片不发出空块`() {
        /*
         * 落盘附件的 data 是空的，要靠 prepareRequestAttachments 读回。
         * 万一某条路径漏了那一步：宁可不发这张图，也不能发一个空 base64 ——
         * 服务端会回 unsupported image，而且这个会话**每一轮都会失败**。
         */
        val request = build(listOf(user("看图", listOf(image("")))))
        val content = request.messages.single().content
        assertEquals("看图", (content as JsonPrimitive).content)
    }

    @Test
    fun `历史消息里的表情统一归一为末尾单张标准标记且不泄露中文方括号标签`() {
        val previousStickers = AlieStickers.customFlow.value
        AlieStickers.setCustomStickers(
            listOf(
                AlieSticker(id = "custom_hug", label = "抱抱", englishLabel = "hug", customFile = "custom_hug.png"),
                AlieSticker(id = "custom_shy", label = "害羞", englishLabel = "shy", customFile = "custom_shy.png"),
                AlieSticker(id = "custom_sweat", label = "流汗", englishLabel = "sweat", customFile = "custom_sweat.png"),
            ),
        )
        try {
            val path = listOf(
                user("抱一下\n[[sticker:custom_hug]]"),
                assistant("[表情：害羞]\n\n呜……被抓包了。\n\n[[sticker:custom_sweat]]"),
                user("继续"),
            )
            val enabledReq = buildAnthropicRequest(
                model = "deepseek-flash",
                systemPrompt = "",
                path = path,
                searchEnabled = false,
                thinkingEnabled = false,
                requestTitle = false,
                latestReminder = null,
                assistantStickersEnabled = true,
            )
            assertEquals("抱一下\n[[sticker:custom_hug]]", enabledReq.messages[0].content.jsonPrimitive.content)
            val assistantBlocks = enabledReq.messages[1].content.jsonArray
            assertEquals(1, assistantBlocks.size)
            assertEquals("呜……被抓包了。\n[[sticker:custom_sweat]]", assistantBlocks[0].asObject()["text"]!!.jsonPrimitive.content)

            val disabledReq = buildAnthropicRequest(
                model = "deepseek-flash",
                systemPrompt = "",
                path = path,
                searchEnabled = false,
                thinkingEnabled = false,
                requestTitle = false,
                latestReminder = null,
                assistantStickersEnabled = false,
            )
            assertEquals("抱一下\n（发送了「抱抱」表情）", disabledReq.messages[0].content.jsonPrimitive.content)
            assertEquals("呜……被抓包了。", disabledReq.messages[1].content.jsonArray[0].asObject()["text"]!!.jsonPrimitive.content)
        } finally {
            AlieStickers.setCustomStickers(previousStickers)
        }
    }

    @Test
    fun `原生 Claude 合并时间提醒到本轮用户消息且保留图片块与本轮背景`() {
        val img = Attachment(Attachment.Kind.IMAGE, "photo.png", "image/png", "QUJD")
        val lastUser = user("帮我看图", listOf(img))
        val path = listOf(user("第一问"), assistant("第一答"), lastUser)
        val request = buildAnthropicRequest(
            model = "claude-sonnet-4-6",
            systemPrompt = "system",
            path = path,
            searchEnabled = false,
            thinkingEnabled = false,
            requestTitle = false,
            latestReminder = "2026-12-04,星期五,杭州",
            turnContext = TurnContext(lastUser.id, "当前背景"),
            nativeClaude = true,
        )
        assertEquals(listOf("user", "assistant", "user"), request.messages.map { it.role })
        val blocks = request.messages.last().content.jsonArray
        assertEquals("text", blocks[0].asObject()["type"]!!.jsonPrimitive.content)
        assertEquals("2026-12-04,星期五,杭州", blocks[0].asObject()["text"]!!.jsonPrimitive.content)
        assertEquals("image", blocks[1].asObject()["type"]!!.jsonPrimitive.content)
        assertEquals("text", blocks[2].asObject()["type"]!!.jsonPrimitive.content)
        assertEquals("帮我看图", blocks[2].asObject()["text"]!!.jsonPrimitive.content)
        assertTrue(blocks.last().asObject()["text"]!!.jsonPrimitive.content.contains("当前背景"))
    }

    @Test
    fun `原生 Claude 末条为助手消息时仍按原样前置提醒`() {
        val request = buildAnthropicRequest(
            model = "claude-sonnet-4-6",
            systemPrompt = "system",
            path = listOf(user("问"), assistant("答")),
            searchEnabled = false,
            thinkingEnabled = false,
            requestTitle = false,
            latestReminder = "2026-12-04",
            nativeClaude = true,
        )
        assertEquals(listOf("user", "user", "assistant"), request.messages.map { it.role })
        assertEquals("2026-12-04", request.messages[1].content.jsonPrimitive.content)
    }

    /** 手上这份 JSON 是对象还是数组，读错了会静默空转，所以显式断言一次类型。 */
    private fun kotlinx.serialization.json.JsonElement.asObject(): JsonObject = jsonObject
}
