package com.simplechat.app.ui.chat

import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.StreamEvent
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyStreamBufferTest {
    private val registry = ReplyRegistry()
    private val visible = mutableListOf<UiMessage>()
    private var current = "A"

    private fun start(
        conversation: String,
        extended: Boolean = false,
        requestTitle: Boolean = false,
        thinking: Boolean = true,
        prefix: UiMessage? = null,
    ): ReplyStreamBuffer {
        current = conversation
        val message = (prefix ?: UiMessage("reply-$conversation", MessageRole.ASSISTANT, ""))
            .copy(status = MessageStatus.STREAMING)
        visible.clear()
        visible += message
        val reply = ConversationReply(message, visible.toList())
        val claim = registry.claim(conversation, message.id)
        registry.begin(claim, reply)
        return ReplyStreamBuffer(
            reply = reply,
            prefix = prefix,
            receipts = ChatTurnReceipts(conversation, prefix?.timeline.orEmpty(), emptyList()),
            extended = extended,
            requestTitle = requestTitle,
            thinkingEnabled = thinking,
            showThinkingOnSend = false,
            opaqueThinking = false,
            allowStickers = false,
            updateReply = { registry.updateMessage(claim, current, visible, it) },
            onPhase = { _, _ -> },
            onKeyRotated = {},
        ).also { it.markRequestStarted() }
    }

    @Test
    fun `仅采纳明确向当前聊天连接请求的扩展标题`() {
        val separateHelper = start("A", extended = true)
        separateHelper.consume(StreamEvent.Title("意外标题"))
        assertNull(separateHelper.serverTitle)

        val sharedConnection = start("B", extended = true, requestTitle = true)
        sharedConnection.consume(StreamEvent.Title("授权标题"))
        assertEquals("授权标题", sharedConnection.serverTitle)
    }

    @Test
    fun `OpenAI 关闭思考后网关发来的推理不占用首字发布也不进入终稿`() {
        val stream = start("A", thinking = false)
        stream.consume(StreamEvent.Reasoning("不应显示"))
        stream.consume(StreamEvent.Content("第一"))
        assertEquals("第一", visible.single().content)
        assertNull(visible.single().reasoning)

        stream.consume(StreamEvent.Content("段"))
        stream.consume(StreamEvent.Content("正文"))
        stream.consume(StreamEvent.Stopped("length"))
        assertEquals("第一", visible.single().content)
        val now = System.currentTimeMillis()
        val finished = stream.finish(now)
        assertEquals("第一段正文", finished.content)
        assertNull(finished.reasoning)
        assertEquals("length", stream.timing(finished, MessageStatus.DONE, now).stopReason)
    }

    @Test
    fun `Anthropic 续写停止时保留旧块并把待发布增量写入同一条回复`() = runBlocking {
        val prefix = UiMessage(
            "old", MessageRole.ASSISTANT, "前文", status = MessageStatus.STOPPED,
            timeline = listOf(ReplyBlock.Text("前文")),
        )
        val stream = start("A", extended = true, prefix = prefix)
        stream.consume(StreamEvent.BlockStart(0, ReplyBlock.Text("")))
        stream.consume(StreamEvent.TextDelta(0, "接"))
        assertEquals("前文接", visible.single().content)
        stream.consume(StreamEvent.TextDelta(0, "下"))
        stream.consume(StreamEvent.TextDelta(0, "去"))
        assertEquals("前文接", visible.single().content)

        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                stream.finish(System.currentTimeMillis())
            }
        }
        checkNotNull(registry["A"]).job = collector
        assertTrue(registry.stop("A", current, visible, this, graceMs = -1))
        withTimeout(5_000) { collector.join() }
        val stopped = visible.single()
        assertEquals("old", stopped.id)
        assertEquals(MessageStatus.STOPPED, stopped.status)
        assertEquals("前文接下去", stopped.content)
        assertEquals(listOf(ReplyBlock.Text("前文"), ReplyBlock.Text("接下去")), stopped.timeline)
    }

    @Test
    fun `多次请求的实际输入优先于增量用量且不虚报缓存命中率`() {
        val stream = start("A")
        stream.consume(StreamEvent.Usage(promptTokens = 50, completionTokens = 11, cacheHitTokens = null))
        stream.consume(StreamEvent.RequestCacheUsage(110, 60).apply { cacheWriteTokens = 5 })
        stream.consume(StreamEvent.Usage(promptTokens = 80, completionTokens = 14, cacheHitTokens = null))
        stream.consume(StreamEvent.RequestCacheUsage(promptTokens = 80))

        val usage = stream.usage()
        assertEquals(190, usage.promptTokens)
        assertEquals(25, usage.completionTokens)
        assertEquals(60, usage.cacheReadTokens)
        assertEquals(5, usage.cacheWriteTokens)
        assertEquals(110, usage.cacheMeasuredInputTokens)
        assertNull(stream.cacheUsage())
    }

    @Test
    fun `切页时前台和后台回复分别发布首字与尾段`() {
        val a = start("A")
        a.consume(StreamEvent.Content("甲"))
        val b = start("B", extended = true)
        b.consume(StreamEvent.BlockStart(0, ReplyBlock.Text("")))
        b.consume(StreamEvent.TextDelta(0, "乙"))
        a.consume(StreamEvent.Content("的结尾"))
        b.consume(StreamEvent.TextDelta(0, "的回答"))
        a.finish(System.currentTimeMillis())
        assertEquals("乙", visible.single().content)
        assertEquals("甲的结尾", registry["A"]?.message?.content)

        current = "A"
        visible[0] = checkNotNull(registry["A"]).message
        b.finish(System.currentTimeMillis())
        assertEquals("甲的结尾", visible.single().content)
        assertEquals("乙的回答", registry["B"]?.message?.content)
    }
}
