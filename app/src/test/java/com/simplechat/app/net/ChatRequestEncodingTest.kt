package com.simplechat.app.net

import com.simplechat.app.ui.chat.ConversationSettings
import com.simplechat.app.ui.chat.ReasoningLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 请求体编码回归测试。
 *
 * 背景：曾因 `encodeDefaults = false` + `stream: Boolean = true` 的默认值，
 * 导致 kotlinx.serialization **把 `stream` 字段整个省略**，
 * 服务端于是返回非流式的一整块 JSON —— 表现是「流跑完了、内容为空、也不报错」，
 * 极难排查。这组用例把请求体的关键字段钉死。
 */
class ChatRequestEncodingTest {

    private val json = ChatApi.defaultJson()

    private fun encode(request: ChatRequestDto): String =
        json.encodeToString(ChatRequestDto.serializer(), request)

    private fun request(
        stream: Boolean = true,
        thinking: ThinkingDto? = null,
        reasoningEffort: String? = null,
        temperature: Double? = null,
        topP: Double? = null,
        maxTokens: Int? = null,
        messages: List<OutMessageDto> = listOf(
            OutMessageDto(role = "user", content = MessageContent.text("hi")),
        ),
    ) = ChatRequestDto(
        model = "deepseek-flash",
        messages = messages,
        stream = stream,
        thinking = thinking,
        reasoningEffort = reasoningEffort,
        temperature = temperature,
        topP = topP,
        maxTokens = maxTokens,
    )

    // ── 核心回归 ──────────────────────────────────────────

    @Test
    fun `stream 字段必须出现在请求体里`() {
        val body = encode(request(stream = true))
        assertTrue("请求体缺少 stream 字段，服务端会返回非流式响应：$body", body.contains("\"stream\":true"))
    }

    @Test
    fun `思考开关即使是默认语义也必须显式发送`() {
        val body = encode(request(thinking = ThinkingDto.Disabled))
        assertTrue("thinking 被省略：$body", body.contains("\"thinking\":{\"type\":\"disabled\"}"))
    }

    @Test
    fun `开启思考时同时带 thinking 与 reasoning_effort`() {
        val body = encode(
            request(thinking = ThinkingDto.Enabled, reasoningEffort = "high"),
        )
        assertTrue(body.contains("\"thinking\":{\"type\":\"enabled\"}"))
        assertTrue(body.contains("\"reasoning_effort\":\"high\""))
    }

    // ── null 字段不应泄漏 ─────────────────────────────────

    @Test
    fun `未设置的参数不出现在请求体里`() {
        val body = encode(request())
        assertFalse("null 泄漏进请求体：$body", body.contains("null"))
        assertFalse(body.contains("reasoning_effort"))
        assertFalse(body.contains("top_p"))
        assertFalse(body.contains("max_tokens"))
        assertFalse(body.contains("temperature"))
        assertFalse(body.contains("user_id"))
    }

    @Test
    fun `显式设置的参数会出现在请求体里`() {
        val body = encode(request(temperature = 0.7, topP = 0.98, maxTokens = 4096))
        assertTrue(body.contains("\"temperature\":0.7"))
        assertTrue(body.contains("\"top_p\":0.98"))
        assertTrue(body.contains("\"max_tokens\":4096"))
    }

    // ── content 形态 ─────────────────────────────────────

    @Test
    fun `纯文本消息编码为字符串而非内容块数组`() {
        val body = encode(request())
        assertTrue("content 应是纯字符串：$body", body.contains("\"content\":\"hi\""))
    }

    @Test
    fun `带图片的消息编码为内容块数组且图片块结构正确`() {
        val body = encode(
            request(
                messages = listOf(
                    OutMessageDto(
                        role = "user",
                        content = MessageContent.withImages(
                            text = "看图",
                            images = listOf(ImageInput(dataUrl = "data:image/jpeg;base64,AAA")),
                        ),
                    ),
                ),
            ),
        )
        assertTrue(body.contains("\"type\":\"text\""))
        assertTrue(body.contains("\"type\":\"image_url\""))
        assertTrue(body.contains("\"url\":\"data:image/jpeg;base64,AAA\""))
        // 精度默认 high：low 会把图缩到 512×512，截图里的小字会糊掉
        assertTrue(body.contains("\"detail\":\"high\""))
    }

    @Test
    fun `只有图片没有文字时不产生空 text 块`() {
        val body = encode(
            request(
                messages = listOf(
                    OutMessageDto(
                        role = "user",
                        content = MessageContent.withImages(
                            text = "",
                            images = listOf(ImageInput("data:image/png;base64,BBB")),
                        ),
                    ),
                ),
            ),
        )
        assertFalse("不应出现空 text 块：$body", body.contains("\"text\":\"\""))
        assertTrue(body.contains("\"image_url\""))
    }

    // ── 关闭思考改发 low（猫猫站等无关闭思考模式的端点） ────────

    @Test
    fun `关闭思考改发 low 时：普通模型关闭思考发 low 且不带 thinking`() {
        val dto = ChatApi.buildChatRequest(
            model = ModelInfo(id = "gpt-6.1-sol", supportsThinking = false),
            messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
            thinkingEnabled = false,
            offReasoningEffort = "low",
            temperature = 1.0,
            topP = 1.0,
        )
        val body = encode(dto)
        assertTrue("应发送 reasoning_effort=low：$body", body.contains("\"reasoning_effort\":\"low\""))
        assertFalse("不应带矛盾的 thinking 字段：$body", body.contains("\"thinking\""))
        assertTrue(body.contains("\"temperature\":1.0"))
        assertTrue(body.contains("\"top_p\":1.0"))
    }

    @Test
    fun `关闭思考改发 low 时：支持思考的模型关闭思考同样发 low 且不发 disabled`() {
        val dto = ChatApi.buildChatRequest(
            model = ModelInfo(id = "gpt-6.1-sol", supportsThinking = true),
            messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
            thinkingEnabled = false,
            offReasoningEffort = "low",
            temperature = 0.8,
        )
        val body = encode(dto)
        assertTrue("应发送 reasoning_effort=low：$body", body.contains("\"reasoning_effort\":\"low\""))
        assertFalse("不应发送 thinking.disabled：$body", body.contains("\"thinking\""))
    }

    @Test
    fun chatLevelsOverrideMissingCapabilityOnlyForTheSelectedRequest() {
        val model = ModelInfo(id = "custom-model", supportsThinking = false)
        for (level in ReasoningLevel.entries) {
            val chat = ConversationSettings(model = model, reasoningLevel = level)
            val request = ChatApi.buildChatRequest(
                model = chat.requestModel,
                messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
                thinkingEnabled = chat.thinkingEnabled,
                reasoningEffort = chat.reasoningEffort,
                offReasoningEffort = "low",
            )
            assertEquals(level.apiValue ?: "low", request.reasoningEffort)
            assertEquals(level != ReasoningLevel.OFF, chat.requestModel.supportsThinking)
            assertFalse(chat.model.supportsThinking)
        }
    }

    @Test
    fun unmodifiedCapabilityKeepsTheProviderFallbackForNonChatCalls() {
        val dto = ChatApi.buildChatRequest(
            model = ModelInfo(id = "glm-5.3-flash", supportsThinking = false),
            messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
            thinkingEnabled = true,
            reasoningEffort = "high",
            offReasoningEffort = "low",
        )
        val body = encode(dto)
        assertTrue("应发送 reasoning_effort=low：$body", body.contains("\"reasoning_effort\":\"low\""))
        assertFalse("不应带 thinking：$body", body.contains("\"thinking\""))
    }

    @Test
    fun `通用服务开启思考仅发送标准档位并保留采样参数`() {
        val dto = ChatApi.buildChatRequest(
            model = ModelInfo(id = "gpt-6.1-sol", supportsThinking = true),
            messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
            thinkingEnabled = true,
            reasoningEffort = "high",
            offReasoningEffort = "low",
            temperature = 1.0,
            topP = 0.95,
        )
        val body = encode(dto)
        assertNull(dto.thinking)
        assertTrue(body.contains("\"reasoning_effort\":\"high\""))
        assertEquals(1.0, dto.temperature!!, 0.0)
        assertTrue(body.contains("\"top_p\":0.95"))
    }

    @Test
    fun `未启用关闭改发 low 的服务商保持原行为：关闭思考发 disabled 且不带 reasoning_effort`() {
        val dto = ChatApi.buildChatRequest(
            model = ModelInfo(id = "deepseek-flash", supportsThinking = true),
            messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
            thinkingEnabled = false,
            offReasoningEffort = null,
            temperature = 1.0,
        )
        val body = encode(dto)
        assertTrue(body.contains("\"thinking\":{\"type\":\"disabled\"}"))
        assertFalse(body.contains("reasoning_effort"))
    }

    // ── OpenAI 推理模型与官方端点协议适配（P1-3 + P2-1） ────

    @Test
    fun `OpenAI 方言判定准确识别推理模型与官方端点且不误伤 gpt-6_1-sol`() {
        assertTrue(ChatApi.isOpenAiReasoningModel("o1"))
        assertTrue(ChatApi.isOpenAiReasoningModel("o3"))
        assertTrue(ChatApi.isOpenAiReasoningModel("o3-mini"))
        assertTrue(ChatApi.isOpenAiReasoningModel("o4-mini"))
        assertTrue(ChatApi.isOpenAiReasoningModel("openai/o3-2025-04-16"))
        assertTrue(ChatApi.isOpenAiReasoningModel("gpt-5"))
        assertTrue(ChatApi.isOpenAiReasoningModel("gpt-5-mini"))
        assertTrue(ChatApi.isOpenAiReasoningModel("gpt-5-nano"))
        assertTrue(ChatApi.isOpenAiReasoningModel("openai/GPT-5.1"))

        assertFalse(ChatApi.isOpenAiReasoningModel("gpt-6.1-sol"))
        assertFalse(ChatApi.isOpenAiReasoningModel("gpt-4o"))
        assertFalse(ChatApi.isOpenAiReasoningModel("gpt-4.1"))
        assertFalse(ChatApi.isOpenAiReasoningModel("deepseek-flash"))
        assertFalse(ChatApi.isOpenAiReasoningModel("o2"))
        assertFalse(ChatApi.isOpenAiReasoningModel("o300"))
        assertFalse(ChatApi.isOpenAiReasoningModel("gpt-50"))

        assertTrue(ChatApi.isNativeOpenAiEndpoint("https://api.openai.com/v1"))
        assertTrue(ChatApi.isNativeOpenAiEndpoint("https://us.api.openai.com/v1"))
        assertTrue(ChatApi.isNativeOpenAiEndpoint("https://my-res.openai.azure.com/openai/v1"))
        assertFalse(ChatApi.isNativeOpenAiEndpoint("https://notopenai.com/v1"))
        assertFalse(ChatApi.isNativeOpenAiEndpoint("https://api.deepseek.com"))
        assertFalse(ChatApi.isNativeOpenAiEndpoint(""))
    }

    @Test
    fun `o3 关闭思考时不发送 thinking、reasoning_effort、temperature 与 top_p，并改用 max_completion_tokens`() {
        val o3 = ModelCatalog.find(ProviderKind.CUSTOM, "o3")
        val dto = ChatApi.buildChatRequest(
            model = o3,
            messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
            thinkingEnabled = false,
            reasoningEffort = "high",
            maxTokens = 4_096,
            temperature = 0.7,
            topP = 0.95,
            baseUrl = "https://relay.example.com/v1",
        )
        val body = encode(dto)
        assertFalse("o3 不应携带 DeepSeek thinking 字段：$body", body.contains("\"thinking\""))
        assertFalse("关闭思考不应携带 reasoning_effort：$body", body.contains("\"reasoning_effort\""))
        assertFalse("o3 不应携带 temperature：$body", body.contains("\"temperature\""))
        assertFalse("o3 不应携带 top_p：$body", body.contains("\"top_p\""))
        assertFalse("o3 不应携带 max_tokens：$body", body.contains("\"max_tokens\""))
        assertTrue("o3 应携带 max_completion_tokens：$body", body.contains("\"max_completion_tokens\":4096"))
    }

    @Test
    fun `o3 开启 high 或 max 思考时归一化为 high、省略 thinking 与采样参数并使用 max_completion_tokens`() {
        val o3 = ModelCatalog.find(ProviderKind.CUSTOM, "o3")
        for (effort in listOf("high", "max", "MAX")) {
            val dto = ChatApi.buildChatRequest(
                model = o3,
                messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
                thinkingEnabled = true,
                reasoningEffort = effort,
                maxTokens = 16_384,
                temperature = 0.9,
                topP = 0.92,
                baseUrl = "https://api.openai.com/v1",
            )
            val body = encode(dto)
            assertTrue("effort=$effort 应发送 reasoning_effort=high：$body", body.contains("\"reasoning_effort\":\"high\""))
            assertFalse("不应携带 thinking：$body", body.contains("\"thinking\""))
            assertFalse("不应携带 temperature：$body", body.contains("\"temperature\""))
            assertFalse("不应携带 top_p：$body", body.contains("\"top_p\""))
            assertFalse("不应携带 max_tokens：$body", body.contains("\"max_tokens\""))
            assertTrue("应携带 max_completion_tokens：$body", body.contains("\"max_completion_tokens\":16384"))
        }
    }

    @Test
    fun `gpt-5 用户 maxTokens 超出模型上限时钳位并写入 max_completion_tokens`() {
        val gpt5 = ModelCatalog.find(ProviderKind.CUSTOM, "gpt-5")
        val dto = ChatApi.buildChatRequest(
            model = gpt5,
            messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
            thinkingEnabled = true,
            reasoningEffort = "max",
            maxTokens = 128_000,
            temperature = 1.0,
            topP = 0.9,
            baseUrl = "https://relay.example.com/v1",
        )
        val body = encode(dto)
        assertTrue("gpt-5 应钳位到 64000 并写入 max_completion_tokens：$body", body.contains("\"max_completion_tokens\":64000"))
        assertFalse("gpt-5 不应发送 max_tokens：$body", body.contains("\"max_tokens\""))
        assertFalse("gpt-5 不应发送 thinking：$body", body.contains("\"thinking\""))
        assertTrue("gpt-5 的 max 档位应归一化为 high：$body", body.contains("\"reasoning_effort\":\"high\""))
        assertFalse("gpt-5 不应发送 temperature：$body", body.contains("\"temperature\""))
        assertFalse("gpt-5 不应发送 top_p：$body", body.contains("\"top_p\""))
    }

    @Test
    fun `gpt-4o 用户 maxTokens 65536 钳位到 16384 并写入 max_tokens`() {
        val gpt4o = ModelCatalog.find(ProviderKind.CUSTOM, "gpt-4o")
        val dto = ChatApi.buildChatRequest(
            model = gpt4o,
            messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
            thinkingEnabled = false,
            maxTokens = 65_536,
            temperature = 0.7,
            topP = 0.95,
            baseUrl = "https://relay.example.com/v1",
        )
        val body = encode(dto)
        assertTrue("gpt-4o 应钳位为 max_tokens=16384：$body", body.contains("\"max_tokens\":16384"))
        assertFalse("gpt-4o 不应发送 max_completion_tokens：$body", body.contains("\"max_completion_tokens\""))
        assertFalse("gpt-4o 不支持思考不应发送 thinking：$body", body.contains("\"thinking\""))
        assertTrue("gpt-4o 保留 temperature：$body", body.contains("\"temperature\":0.7"))
    }

    @Test
    fun `原生 OpenAI 端点省略 DeepSeek thinking 字段并归一化 max 思考档位`() {
        val customThinkingOnOpenAi = ModelInfo(
            id = "gpt-4o",
            supportsThinking = true,
            contextWindow = 128_000,
            maxOutputTokens = 16_384,
            isKnownWindow = true,
        )
        val offDto = ChatApi.buildChatRequest(
            model = customThinkingOnOpenAi,
            messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
            thinkingEnabled = false,
            temperature = 0.6,
            baseUrl = "https://api.openai.com/v1",
        )
        val offBody = encode(offDto)
        assertFalse("api.openai.com 不应发送 DeepSeek thinking 字段：$offBody", offBody.contains("\"thinking\""))
        assertTrue(offBody.contains("\"temperature\":0.6"))

        val onDto = ChatApi.buildChatRequest(
            model = customThinkingOnOpenAi,
            messages = listOf(OutMessageDto("user", MessageContent.text("hi"))),
            thinkingEnabled = true,
            reasoningEffort = "max",
            baseUrl = "https://api.openai.com/v1",
        )
        val onBody = encode(onDto)
        assertFalse("api.openai.com 不应发送 DeepSeek thinking 字段：$onBody", onBody.contains("\"thinking\""))
        assertTrue("api.openai.com 应把 max 归一化为 high：$onBody", onBody.contains("\"reasoning_effort\":\"high\""))
    }

    @Test
    fun `native GPT 6 parameters follow the endpoint while same-name relays retain their dialect`() {
        val official = "https://api.openai.com/v1"
        for (id in listOf("gpt-6.2-sol", "gpt-6.2-astra", "gpt-6.1-sol")) {
            val baseModel = ModelCatalog.find(ProviderKind.CUSTOM, id)
            val model = ModelCatalog.forEndpoint(baseModel, official)
            assertTrue(model.supportsThinking)
            assertEquals(128_000, model.maxOutputTokens)
            fun body(thinking: Boolean) = ChatApi.buildChatRequest(
                model, emptyList(), thinking, reasoningEffort = "max", maxTokens = 32_768,
                temperature = 0.3, topP = 0.95, baseUrl = official,
            )
            for (on in listOf(false, true)) {
                val dto = body(on)
                assertEquals(if (on) "max" else "low", dto.reasoningEffort)
                assertEquals(32_768, dto.maxCompletionTokens)
                assertNull(dto.maxTokens)
                assertNull(dto.thinking)
                assertNull(dto.topP)
                assertNull(dto.temperature)
            }

            val relay = "https://relay.example/v1"
            assertEquals(baseModel, ModelCatalog.forEndpoint(baseModel, relay))
            val proxyRequest = ChatApi.buildChatRequest(
                baseModel.copy(supportsThinking = true), emptyList(), true, reasoningEffort = "max",
                maxTokens = 4_096, topP = 0.95, baseUrl = relay,
            )
            assertEquals("max", proxyRequest.reasoningEffort)
            assertNull(proxyRequest.thinking)
            assertEquals(4_096, proxyRequest.maxTokens)
            assertNull(proxyRequest.maxCompletionTokens)
            assertEquals(0.95, proxyRequest.topP!!, 0.0)
        }
        val terra = ChatApi.buildChatRequest(
            ModelInfo("gpt-6.1-terra"), emptyList(), false, baseUrl = official,
        )
        assertEquals("none", terra.reasoningEffort)
    }

}
