package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import com.simplechat.app.data.ContextBudget
import com.simplechat.app.data.TokenCalibration
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemorySelection
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.MemoryToolSession
import com.simplechat.app.memory.MemoryWriteMode
import com.simplechat.app.net.ApiStyle
import com.simplechat.app.net.HistoryToolRunner
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.TokenizerFamily
import com.simplechat.app.net.combineClientTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextStatsStabilityTest {

    private fun textFile(name: String, body: String) = Attachment(
        kind = Attachment.Kind.TEXT,
        name = name,
        data = body,
    )

    private fun image(name: String = "shot.png") = Attachment(
        kind = Attachment.Kind.IMAGE,
        name = name,
        mime = "image/jpeg",
        data = "AAAA",
        width = 100,
        height = 50,
    )

    private fun msg(
        id: String,
        role: MessageRole,
        content: String,
        attachments: List<Attachment> = emptyList(),
    ) = UiMessage(
        id = id,
        role = role,
        content = content,
        attachments = attachments,
        model = if (role == MessageRole.ASSISTANT) "claude-sonnet-4-6" else null,
    )

    @Test
    fun `普通和沉浸模式的两个协议及面板都只计一次实际历史策略和工具定义`() {
        val family = TokenizerFamily.DEEPSEEK
        for (immersive in listOf(false, true)) {
            val history = HistoryToolRunner(search = { "" }, read = { "" }, immersive = immersive)
            val expected = TokenEstimate.ofAll(
                listOf(history.policy()) + history.definitions(alwaysRead = true).map { it.function.toString() },
                family,
            )
            assertTrue(expected > 0)
            for (style in ApiStyle.entries) {
                val anthropic = style == ApiStyle.ANTHROPIC
                val tools = if (anthropic) checkNotNull(history.asClientTools { }) else null
                val request = estimateRequestToolTokens(
                    tools, family, anthropic, historyAuthorized = true, searchEnabled = false, immersiveHistory = immersive,
                )
                val baseline = estimateToolPolicyBaselineTokens(
                    includeHistory = true, includeMemory = false, includeWebSearch = false, family = family,
                    memoryWriteMode = MemoryWriteMode.AUTO, apiStyle = style, immersiveRoleplay = immersive,
                )
                assertEquals(expected, request)
                assertEquals(expected, baseline)
            }
        }
    }

    @Test
    fun `拒绝跨会话后两种模式均不声明历史工具 联网时只加拒绝策略`() {
        val family = TokenizerFamily.OPENAI
        for (immersive in listOf(false, true)) {
            fun request(search: Boolean) = estimateRequestToolTokens(
                null, family, anthropic = false, historyAuthorized = false, searchEnabled = search, immersiveHistory = immersive,
            )
            val webOnly = estimateToolPolicyBaselineTokens(
                includeHistory = false, includeMemory = false, includeWebSearch = true, family = family,
                memoryWriteMode = MemoryWriteMode.AUTO, apiStyle = ApiStyle.OPENAI, immersiveRoleplay = immersive,
            )
            assertEquals(0, request(search = false))
            assertEquals(webOnly + TokenEstimate.of(HistoryToolRunner.DENIED_POLICY, family), request(search = true))
        }
    }

    @Test
    fun `两种模式的记忆预算按实际读写权限计算且与跨会话工具不重复`() {
        val family = TokenizerFamily.CLAUDE
        for (mode in MemoryWriteMode.ALL) {
            val estimates = listOf(false, true).map { immersive ->
                val memory = MemoryToolSession(
                    conversationId = "c", messageId = "m", userText = "",
                    read = { MemoryState() }, save = { _, _ -> error("unexpected save") }, reportError = {},
                    writeMode = mode, readOnly = mode == MemoryWriteMode.READ_ONLY, immersive = immersive,
                )
                val expected = TokenEstimate.ofAll(
                    listOf(memory.policy) + memory.definitions.map { it.function.toString() }, family,
                )
                val history = HistoryToolRunner(search = { "" }, read = { "" }, immersive = immersive)
                val historyTokens = TokenEstimate.ofAll(
                    listOf(history.policy()) + history.definitions(alwaysRead = true).map { it.function.toString() }, family,
                )
                for (style in listOf(ApiStyle.OPENAI, ApiStyle.ANTHROPIC)) {
                    val baseline = estimateToolPolicyBaselineTokens(
                        includeHistory = true, includeMemory = true, includeWebSearch = false, family = family,
                        memoryWriteMode = mode, apiStyle = style, immersiveRoleplay = immersive,
                    )
                    assertEquals(expected + historyTokens, baseline)
                    val anthropic = style == ApiStyle.ANTHROPIC
                    val tools = if (anthropic) checkNotNull(combineClientTools(memory, history.asClientTools { })) else memory
                    val request = estimateRequestToolTokens(
                        tools, family, anthropic, historyAuthorized = true, searchEnabled = false, immersiveHistory = immersive,
                    )
                    val sent = TokenEstimate.ofAll(listOf(tools.policy) + tools.definitions.map { it.function.toString() }, family)
                    assertEquals(sent + if (anthropic) 0 else historyTokens, request)
                }
                expected
            }
            assertTrue(estimates[0] != estimates[1])
        }
    }

    // ── TurnCalibrationSampler ────────────────────────────

    @Test
    fun `sampler waits for merged RequestCacheUsage when Anthropic message_start omits cache_read`() {
        val sampler = TurnCalibrationSampler(enabled = true)

        // message_start 仅报 uncached input_tokens = 50（尚未包含 cache_read_input_tokens）
        sampler.onUsage(StreamEvent.Usage(promptTokens = 50, completionTokens = 0, cacheHitTokens = null))
        sampler.onStreamContent()
        // message_delta 补齐 cache_read = 19_950，此时 Usage.promptTokens 为 0
        sampler.onUsage(StreamEvent.Usage(promptTokens = 0, completionTokens = 320, cacheHitTokens = 19_950))

        // 请求结束时暂存合并后的完整 RequestCacheUsage = 20_000，重复事件不覆盖首轮
        sampler.onRequestCacheUsage(
            StreamEvent.RequestCacheUsage(promptTokens = 20_000, cacheHitTokens = 19_950),
        )
        sampler.onRequestCacheUsage(
            StreamEvent.RequestCacheUsage(promptTokens = 24_000, cacheHitTokens = 19_950),
        )

        // 整条流正常结束时统一消费，且仅消费一次
        assertEquals(20_000, sampler.consumePromptTokensOnFinish(succeeded = true))
        assertNull(sampler.consumePromptTokensOnFinish(succeeded = true))
    }

    @Test
    fun `sampler discards partial RequestCacheUsage when stream disconnects with error`() {
        val sampler = TurnCalibrationSampler(enabled = true)

        // Anthropic 在 message_start（仅 uncached=50）后、message_delta 前断连：
        // AnthropicApi 先发残缺 RequestCacheUsage(50)，再发 StreamEvent.Error
        sampler.onUsage(StreamEvent.Usage(promptTokens = 50, completionTokens = 0, cacheHitTokens = null))
        sampler.onStreamContent()
        sampler.onRequestCacheUsage(StreamEvent.RequestCacheUsage(promptTokens = 50, cacheHitTokens = null))

        // 随后 StreamEvent.Error 置 succeeded = false：残缺样本必须被彻底丢弃，绝不污染校准系数
        assertNull(sampler.consumePromptTokensOnFinish(succeeded = false))
        assertNull(sampler.consumePromptTokensOnFinish(succeeded = true))
    }

    @Test
    fun `sampler locks out round 1 tool continuation when round 0 omits promptTokens`() {
        // 情况 A：第 0 轮有正文/思考但漏报 promptTokens，第 1 轮带工具结果才上报
        val samplerWithContent = TurnCalibrationSampler(enabled = true)
        samplerWithContent.onStreamContent()
        samplerWithContent.onRequestCacheUsage(
            StreamEvent.RequestCacheUsage(promptTokens = null, cacheHitTokens = null),
        )
        samplerWithContent.onToolActivity()
        samplerWithContent.onStreamContent()
        samplerWithContent.onUsage(StreamEvent.Usage(promptTokens = 32_000, completionTokens = 200, cacheHitTokens = null))
        samplerWithContent.onRequestCacheUsage(
            StreamEvent.RequestCacheUsage(promptTokens = 32_000, cacheHitTokens = null),
        )
        assertNull(samplerWithContent.consumePromptTokensOnFinish(succeeded = true))

        // 情况 B：第 0 轮直接 tool_calls（无正文流内容）且漏报 promptTokens，工具执行后第 1 轮上报
        val samplerSilentTool = TurnCalibrationSampler(enabled = true)
        samplerSilentTool.onRequestCacheUsage(
            StreamEvent.RequestCacheUsage(promptTokens = null, cacheHitTokens = null),
        )
        samplerSilentTool.onToolActivity()
        samplerSilentTool.onStreamContent()
        samplerSilentTool.onUsage(StreamEvent.Usage(promptTokens = 34_000, completionTokens = 150, cacheHitTokens = null))
        samplerSilentTool.onRequestCacheUsage(
            StreamEvent.RequestCacheUsage(promptTokens = 34_000, cacheHitTokens = null),
        )
        assertNull(samplerSilentTool.consumePromptTokensOnFinish(succeeded = true))
    }

    @Test
    fun `sampler calibrates once on round 0 and ignores subsequent tool rounds`() {
        val sampler = TurnCalibrationSampler(enabled = true)
        sampler.onStreamContent()
        sampler.onRequestCacheUsage(StreamEvent.RequestCacheUsage(promptTokens = 18_000, cacheHitTokens = 12_000))
        sampler.onToolActivity()
        sampler.onStreamContent()
        sampler.onUsage(StreamEvent.Usage(promptTokens = 28_000, completionTokens = 200, cacheHitTokens = 18_000))
        sampler.onRequestCacheUsage(StreamEvent.RequestCacheUsage(promptTokens = 28_000, cacheHitTokens = 18_000))
        assertEquals(18_000, sampler.consumePromptTokensOnFinish(succeeded = true))
        assertNull(sampler.consumePromptTokensOnFinish(succeeded = true))
    }

    @Test
    fun `sampler does not lock out on empty network retry before any stream content`() {
        val sampler = TurnCalibrationSampler(enabled = true)

        // 第 1 次尝试在收到任何 SSE 事件前断连，发出空 RequestCacheUsage(null, null) 并重试
        sampler.onRequestCacheUsage(StreamEvent.RequestCacheUsage(promptTokens = null, cacheHitTokens = null))

        // 重试成功收到内容与完整用量，正常校准
        sampler.onStreamContent()
        sampler.onUsage(StreamEvent.Usage(promptTokens = 16_400, completionTokens = 120, cacheHitTokens = 8_000))
        sampler.onRequestCacheUsage(StreamEvent.RequestCacheUsage(promptTokens = 16_400, cacheHitTokens = 8_000))
        assertEquals(16_400, sampler.consumePromptTokensOnFinish(succeeded = true))
        assertNull(sampler.consumePromptTokensOnFinish(succeeded = true))
    }

    @Test
    fun `sampler falls back to first positive Usage on finish for legacy mock streams only`() {
        val sampler = TurnCalibrationSampler(enabled = true)
        sampler.onStreamContent()
        sampler.onUsage(StreamEvent.Usage(promptTokens = 0, completionTokens = 10, cacheHitTokens = null))
        sampler.onUsage(StreamEvent.Usage(promptTokens = 15_200, completionTokens = 80, cacheHitTokens = null))
        sampler.onUsage(StreamEvent.Usage(promptTokens = 19_999, completionTokens = 120, cacheHitTokens = null))

        // 从未收到 RequestCacheUsage 且未触发工具活动 -> 流结束时返回首个正数 promptTokens
        assertEquals(15_200, sampler.consumePromptTokensOnFinish(succeeded = true))
        // 二次调用不重复消费
        assertNull(sampler.consumePromptTokensOnFinish(succeeded = true))

        // 若流中发生了工具活动，即使没有 RequestCacheUsage 也不回退校准
        val withTool = TurnCalibrationSampler(enabled = true)
        withTool.onStreamContent()
        withTool.onUsage(StreamEvent.Usage(promptTokens = 15_200, completionTokens = 50, cacheHitTokens = null))
        withTool.onToolActivity()
        assertNull(withTool.consumePromptTokensOnFinish(succeeded = true))
    }

    @Test
    fun `disabled sampler always returns null`() {
        val sampler = TurnCalibrationSampler(enabled = false)
        sampler.onStreamContent()
        sampler.onUsage(StreamEvent.Usage(promptTokens = 20_000, completionTokens = 100, cacheHitTokens = 10_000))
        sampler.onRequestCacheUsage(StreamEvent.RequestCacheUsage(promptTokens = 20_000, cacheHitTokens = 10_000))
        assertNull(sampler.consumePromptTokensOnFinish(succeeded = true))
    }

    // ── computeDraftOverlay ───────────────────────────────

    @Test
    fun `computeDraftOverlay adds full draft tokens when not editing`() {
        val family = TokenizerFamily.DEEPSEEK
        val draftText = "这是一段新草稿文本"
        val draftFile = "附带纯文本文件内容"
        val outgoing = listOf(
            msg("u1", MessageRole.USER, "历史问题"),
            msg("a1", MessageRole.ASSISTANT, "历史回答"),
        )

        val overlay = computeDraftOverlay(
            draftTextCounts = TokenEstimate.countCharacters(draftText),
            draftAttachmentTextCounts = TokenEstimate.countCharacters(draftFile),
            draftAttachmentImageCount = 2,
            editingMessage = null,
            outgoingMessages = outgoing,
            family = family,
        )

        assertEquals(TokenEstimate.of(draftText, family), overlay.textDeltaRaw)
        assertEquals(
            2 * ImageTokenUpperBound + TokenEstimate.of(draftFile, family),
            overlay.attachmentDeltaRaw,
        )
    }

    @Test
    fun `computeDraftOverlay deduplicates edited message and supports positive and negative deltas`() {
        val family = TokenizerFamily.CLAUDE
        val originalText = "长".repeat(2_000)
        val originalFile = textFile("spec.txt", "原文附件".repeat(200))
        val target = msg("u1", MessageRole.USER, originalText, listOf(originalFile))
        val outgoing = listOf(target, msg("a1", MessageRole.ASSISTANT, "收到"))
        val baseHistoryRaw = TokenEstimate.sumCounts(outgoing) { it.contentTokenCounts }.estimate(family) +
            outgoing.size * TokenEstimate.MESSAGE_FRAMING_TOKENS
        val baseAttachmentRaw = target.historyAttachmentTokensFor(family)

        // 1. 刚点开编辑尚未改动：净增量为 0，零双重计入
        val unchanged = computeDraftOverlay(
            draftTextCounts = TokenEstimate.countCharacters(originalText),
            draftAttachmentTextCounts = TokenEstimate.countCharacters(originalFile.data),
            draftAttachmentImageCount = 0,
            editingMessage = target,
            outgoingMessages = outgoing,
            family = family,
        )
        assertEquals(0, unchanged.textDeltaRaw)
        assertEquals(0, unchanged.attachmentDeltaRaw)

        // 2. 把 2000 字消息改短成 100 字并删掉附件：净增量为负，总占用正确下降且不低于 0
        val shortenedText = "短".repeat(100)
        val shortened = computeDraftOverlay(
            draftTextCounts = TokenEstimate.countCharacters(shortenedText),
            draftAttachmentTextCounts = TokenEstimate.CharacterCounts(0, 0, 0),
            draftAttachmentImageCount = 0,
            editingMessage = target,
            outgoingMessages = outgoing,
            family = family,
        )
        assertTrue("Expected negative textDeltaRaw, got ${shortened.textDeltaRaw}", shortened.textDeltaRaw < 0)
        assertEquals(-baseAttachmentRaw, shortened.attachmentDeltaRaw)
        val historyAfterShorten = (baseHistoryRaw + shortened.textDeltaRaw).coerceAtLeast(0)
        val attAfterShorten = (baseAttachmentRaw + shortened.attachmentDeltaRaw).coerceAtLeast(0)
        assertTrue(historyAfterShorten < baseHistoryRaw)
        assertEquals(0, attAfterShorten)

        // 3. 把消息改长并追加新附件：净增量为正
        val expandedText = "长".repeat(2_500)
        val extraFile = "新增内容".repeat(100)
        val expanded = computeDraftOverlay(
            draftTextCounts = TokenEstimate.countCharacters(expandedText),
            draftAttachmentTextCounts = TokenEstimate.countCharacters(originalFile.data + extraFile),
            draftAttachmentImageCount = 0,
            editingMessage = target,
            outgoingMessages = outgoing,
            family = family,
        )
        assertTrue(expanded.textDeltaRaw > 0)
        assertTrue(expanded.attachmentDeltaRaw > 0)
    }

    @Test
    fun `computeDraftOverlay deducts direct images only when editing trailing USER message`() {
        val family = TokenizerFamily.DEEPSEEK
        val txt = textFile("note.txt", "附注内容")
        val img = image("p1.png")
        val userWithImg = msg("u1", MessageRole.USER, "看看图", listOf(txt, img))
        val assistantReply = msg("a1", MessageRole.ASSISTANT, "看完了")

        // 非末尾 USER（后面已有助手回复）：历史基线只计入纯文本附件，未计入原图，因此不应扣除 1024 图片 token
        val nonTrailingOverlay = computeDraftOverlay(
            draftTextCounts = TokenEstimate.countCharacters(userWithImg.content),
            draftAttachmentTextCounts = TokenEstimate.countCharacters(txt.data),
            draftAttachmentImageCount = 1,
            editingMessage = userWithImg,
            outgoingMessages = listOf(userWithImg, assistantReply),
            family = family,
        )
        assertEquals(0, nonTrailingOverlay.textDeltaRaw)
        assertEquals(ImageTokenUpperBound, nonTrailingOverlay.attachmentDeltaRaw)

        // 末尾 USER（尚无后续回复）：历史基线已计入直传原图 1024，打开编辑未改动时净增量为 0
        val trailingOverlay = computeDraftOverlay(
            draftTextCounts = TokenEstimate.countCharacters(userWithImg.content),
            draftAttachmentTextCounts = TokenEstimate.countCharacters(txt.data),
            draftAttachmentImageCount = 1,
            editingMessage = userWithImg,
            outgoingMessages = listOf(userWithImg),
            family = family,
        )
        assertEquals(0, trailingOverlay.textDeltaRaw)
        assertEquals(0, trailingOverlay.attachmentDeltaRaw)

        // 末尾 USER 编辑时移除了图片：净增量为 -ImageTokenUpperBound
        val trailingImageRemoved = computeDraftOverlay(
            draftTextCounts = TokenEstimate.countCharacters(userWithImg.content),
            draftAttachmentTextCounts = TokenEstimate.countCharacters(txt.data),
            draftAttachmentImageCount = 0,
            editingMessage = userWithImg,
            outgoingMessages = listOf(userWithImg),
            family = family,
        )
        assertEquals(-ImageTokenUpperBound, trailingImageRemoved.attachmentDeltaRaw)
    }

    @Test
    fun `computeDraftOverlay does not deduct when edited message is outside outgoingMessages`() {
        val family = TokenizerFamily.OPENAI
        val compactedOut = msg("u0", MessageRole.USER, "已被压缩掉的旧消息", listOf(textFile("old.txt", "旧文件")))
        val outgoing = listOf(msg("u1", MessageRole.USER, "当前活跃消息"))

        val overlay = computeDraftOverlay(
            draftTextCounts = TokenEstimate.countCharacters(compactedOut.content),
            draftAttachmentTextCounts = TokenEstimate.countCharacters("旧文件"),
            draftAttachmentImageCount = 0,
            editingMessage = compactedOut,
            outgoingMessages = outgoing,
            family = family,
        )

        assertEquals(TokenEstimate.of(compactedOut.content, family), overlay.textDeltaRaw)
        assertEquals(TokenEstimate.of("旧文件", family), overlay.attachmentDeltaRaw)
    }

    // ── 端到端稳定性不变量 ────────────────────────────────

    @Test
    fun `hysteresis masking plus baseline gating preserves draft monotonicity without 70 percent cliff`() {
        val family = TokenizerFamily.DEEPSEEK
        val inputCeiling = 30_000
        val enterThreshold = (inputCeiling * ContextBudget.ATTACHMENT_PRUNE_RATIO).toInt() // 21_000 (70%)
        val releaseThreshold = ContextCompactionPolicy.attachmentPruneReleaseThreshold(inputCeiling) // 18_600 (62%)

        val hugeOldAttachment = textFile("chapter.txt", "章".repeat(12_000)) // ~9_000 raw tokens unmasked
        val outgoing = listOf(
            msg("u1", MessageRole.USER, "读这个附件", listOf(hugeOldAttachment)),
            msg("a1", MessageRole.ASSISTANT, "已读"),
            msg("u2", MessageRole.USER, "继续"),
            msg("a2", MessageRole.ASSISTANT, "好的"),
            msg("u3", MessageRole.USER, "再聊聊"),
            msg("a3", MessageRole.ASSISTANT, "行"),
        )
        val unmaskedAttRaw = outgoing.sumOf { it.historyAttachmentTokensFor(family) }
        val maskResult = ContextCompactionPolicy.maskStaleBulkAttachments(outgoing)
        assertEquals(1, maskResult.maskedCount)
        val maskedAttRaw = maskResult.messages.sumOf { it.historyAttachmentTokensFor(family) }
        assertTrue(unmaskedAttRaw - maskedAttRaw > 4_000)

        // 基线设为 20_950（距离 70% = 21_000 仅差 50 token）
        val fixedAndHistoryRaw = 20_950 - unmaskedAttRaw
        var wasMasked = false

        fun computeUsed(extraHistoryRaw: Int, draftText: String): Int {
            val baseHistoryRaw = fixedAndHistoryRaw + extraHistoryRaw
            val baselineCalibrated = TokenCalibration.apply(baseHistoryRaw + unmaskedAttRaw, factor = 1.0f)
            wasMasked = ContextCompactionPolicy.shouldMaskStaleAttachments(
                baselineCalibratedTokens = baselineCalibrated,
                enterThreshold = enterThreshold,
                releaseThreshold = releaseThreshold,
                wasMasked = wasMasked,
            )
            val effectiveAttRaw = if (wasMasked) maskedAttRaw else unmaskedAttRaw
            val overlay = computeDraftOverlay(
                draftTextCounts = TokenEstimate.countCharacters(draftText),
                draftAttachmentTextCounts = TokenEstimate.CharacterCounts(0, 0, 0),
                draftAttachmentImageCount = 0,
                editingMessage = null,
                outgoingMessages = outgoing,
                family = family,
            )
            val historyRaw = (baseHistoryRaw + overlay.textDeltaRaw).coerceAtLeast(0)
            val attRaw = (effectiveAttRaw + overlay.attachmentDeltaRaw).coerceAtLeast(0)
            return TokenCalibration.apply(historyRaw + attRaw, factor = 1.0f)
        }

        // 1. 敲入草稿从 0 字增长到 2000 字：即便总计跨过 21_000，也绝不触发附件遮罩断崖，全程严格单调不减
        var prev = computeUsed(extraHistoryRaw = 0, draftText = "")
        assertFalse(wasMasked)
        for (len in listOf(20, 100, 300, 800, 2_000)) {
            val current = computeUsed(extraHistoryRaw = 0, draftText = "字".repeat(len))
            assertFalse("Draft typing must not flip Tier-1 masking", wasMasked)
            assertTrue("Expected monotonic increase: prev=$prev, current=$current at len=$len", current >= prev)
            prev = current
        }

        // 2. 真实历史基线跨过 70%（+100 -> 21_050）才开启遮罩
        computeUsed(extraHistoryRaw = 100, draftText = "")
        assertTrue(wasMasked)

        // 3. 基线小幅回落到 65%（19_500）仍在滞回带内，不反复抖动解除
        computeUsed(extraHistoryRaw = -1_450, draftText = "")
        assertTrue(wasMasked)

        // 4. 基线显著回落到 61%（18_300 < 18_600）才解除遮罩
        computeUsed(extraHistoryRaw = -2_650, draftText = "")
        assertFalse(wasMasked)
    }

    @Test
    fun `alternating long 20k and short 4k to 12k calibration samples do not oscillate 20k to 18k`() {
        val longRaw = 20_000
        // 初始经 20k 长会话冷收敛到 factor = 1.00 -> 显示 "20k"
        var factor = TokenCalibration.next(previous = null, estimated = 20_000, real = 20_000)!!
        assertEquals("20k", TokenEstimate.format(TokenCalibration.apply(longRaw, factor)))

        // 模拟多轮短会话（4k~10k，存在 ±12% 口径偏差）与长会话（20k，真实一致）交替更新同一模型系数
        val alternatingSamples = listOf(
            4_500 to 3_960,   // 短会话偏低 -12%
            20_000 to 20_000, // 长会话精准 1.00
            6_000 to 5_340,   // 短会话偏低 -11%
            20_000 to 20_200, // 长会话 +1%
            8_000 to 7_120,   // 中短会话偏低 -11%
            20_000 to 19_900, // 长会话 -0.5%
            5_000 to 5_600,   // 短会话偏高 +12%
            20_000 to 20_000, // 长会话精准 1.00
        )

        val formattedHistory = mutableListOf<String>()
        for ((est, real) in alternatingSamples) {
            factor = TokenCalibration.next(previous = factor, estimated = est, real = real)!!
            val displayed = TokenCalibration.apply(longRaw, factor)
            val label = TokenEstimate.format(displayed)
            formattedHistory += label
            // 始终稳定在 19k~21k（绝不会因短样本瞬跳到 18k）
            assertTrue("Displayed tokens drifted too far: $displayed ($label)", displayed in 19_200..20_800)
            assertFalse("Unexpected 18k drop in $formattedHistory", label == "18k")
        }
        assertEquals("20k", formattedHistory.last())
    }

    // ── 记忆短别名预览与压缩节省校准口径 ────────────────────

    @Test
    fun `memoryPreviewWithShortAliases eliminates 36-char UUID inflation and matches real M-alias format`() {
        assertEquals("", memoryPreviewWithShortAliases(emptyList()).text)

        val entries = (1..20).map { index ->
            MemoryEntry(
                id = "550e8400-e29b-41d4-a716-44665544%04d".format(index),
                topic = "偏好$index",
                content = "测试长期记忆条目内容编号$index",
                category = "preference",
                updatedAt = 1_700_000_000_000L + index * 1_000L,
                createdAt = 1_700_000_000_000L + index * 1_000L,
            )
        }

        val shortPreview = memoryPreviewWithShortAliases(entries).text
        val immersivePreview = memoryPreviewWithShortAliases(entries, immersiveRoleplay = true).text
        assertTrue(memoryPreviewWithShortAliases(entries.map { it.copy(content = "长记忆".repeat(120)) }, true).overflowed)
        var index = 0
        val actual = MemorySelection.contextWithSources(
            entries, "", aliasOf = { "M${++index}" }, immersive = true,
        )
        assertEquals(actual.text, immersivePreview)
        assertTrue(immersivePreview.contains("编号：M20"))
        assertFalse(immersivePreview.contains("【记忆：M1】"))
        val uuidPreview = MemorySelection.context(entries, "")

        assertTrue(shortPreview.contains("【记忆：M1】"))
        assertTrue(shortPreview.contains("【记忆：M20】"))
        assertFalse("Short-alias preview must not embed raw UUIDs", shortPreview.contains("550e8400-e29b-41d4"))
        assertTrue(uuidPreview.contains("550e8400-e29b-41d4"))

        val shortTokens = TokenEstimate.of(shortPreview, TokenizerFamily.CLAUDE)
        val uuidTokens = TokenEstimate.of(uuidPreview, TokenizerFamily.CLAUDE)
        assertTrue(
            "Expected short-alias preview ($shortTokens) to save >=150 tokens vs UUID preview ($uuidTokens)",
            uuidTokens - shortTokens >= 150,
        )
    }

    @Test
    fun `calibratedCompactedTokenSaving applies calibration factor and clamps negative deltas to zero`() {
        // 未校准时按原始差值返回
        assertEquals(6_000, calibratedCompactedTokenSaving(originalTokens = 8_000, summaryRawTokens = 2_000, calibrationFactor = null))
        // 校准后与顶部 usedTokens 保持同一乘性系数口径
        assertEquals(7_500, calibratedCompactedTokenSaving(originalTokens = 8_000, summaryRawTokens = 2_000, calibrationFactor = 1.25f))
        assertEquals(4_800, calibratedCompactedTokenSaving(originalTokens = 8_000, summaryRawTokens = 2_000, calibrationFactor = 0.80f))
        // 摘要（含 recapIntro）超过原文时安全夹紧到 0
        assertEquals(0, calibratedCompactedTokenSaving(originalTokens = 1_500, summaryRawTokens = 1_800, calibrationFactor = 1.4f))
    }

    @Test
    fun `computeDraftOverlay against masked outgoing does not over-subtract recent attachments when removing a masked old file`() {
        val family = TokenizerFamily.DEEPSEEK
        val hugeOldDoc = textFile("old.txt", "旧".repeat(8_000))
        val recentDoc = textFile("recent.txt", "近".repeat(1_200))
        val oldUser = msg("u1", MessageRole.USER, "分析旧文档", attachments = listOf(hugeOldDoc))
        val outgoing = listOf(
            oldUser,
            msg("a1", MessageRole.ASSISTANT, "已分析"),
            msg("u2", MessageRole.USER, "继续"),
            msg("a2", MessageRole.ASSISTANT, "好的"),
            msg("u3", MessageRole.USER, "再看近期文档", attachments = listOf(recentDoc)),
            msg("a3", MessageRole.ASSISTANT, "收到"),
        )

        val masked = ContextCompactionPolicy.maskStaleBulkAttachments(outgoing)
        assertEquals(1, masked.maskedCount)

        val effectiveBaselineAttRaw = masked.messages.sumOf { it.historyAttachmentTokensFor(family) }
        val recentAttRaw = recentDoc.let { TokenEstimate.of(it.data, family) }

        // 编辑 oldUser 并删掉它的附件（pending 附件为空）：
        // 传入遮罩后的 outgoing 列表，叠加后应精确剩下 recentDoc 的附件 token，不会把 recentDoc 扣光。
        val overlay = computeDraftOverlay(
            draftTextCounts = TokenEstimate.countCharacters(oldUser.content),
            draftAttachmentTextCounts = TokenEstimate.CharacterCounts(0, 0, 0),
            draftAttachmentImageCount = 0,
            editingMessage = oldUser,
            outgoingMessages = masked.messages,
            family = family,
        )
        val remainingAttRaw = (effectiveBaselineAttRaw + overlay.attachmentDeltaRaw).coerceAtLeast(0)
        assertEquals(recentAttRaw, remainingAttRaw)
    }
}
