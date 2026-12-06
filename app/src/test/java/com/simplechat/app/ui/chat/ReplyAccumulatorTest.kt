package com.simplechat.app.ui.chat

import com.simplechat.app.net.Citation
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.StreamEvent
import com.simplechat.app.net.WebSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 块级流式事件的归并。
 *
 * 这一层错了的表现极难定位：界面少一段正文、引用角标错位、
 * 思考计时算成了整轮耗时。所以边界都单独钉一遍。
 */
class ReplyAccumulatorTest {

    private val acc = ReplyAccumulator()

    @Test
    fun `正文增量按 index 累加`() {
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Text("")), 1_000)
        acc.consume(StreamEvent.TextDelta(0, "雨是从"), 1_001)
        acc.consume(StreamEvent.TextDelta(0, "傍晚开始下的"), 1_002)
        assertEquals("雨是从傍晚开始下的", acc.answer)
    }

    @Test
    fun `正文和思考各自复用未变化的文字，重新续写时丢弃旧结果`() {
        val opening = ReplyBlock.Text("前")
        val reasoning = ReplyBlock.Thinking("先想")
        acc.seed(listOf(opening, reasoning))
        assertSame(opening.text, acc.answer)
        assertSame(reasoning.thinking, acc.thinking)

        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Thinking("再想")), 100)
        val thinking = acc.thinking
        assertEquals("先想再想", thinking)
        acc.consume(StreamEvent.BlockStart(1, ReplyBlock.Text("后")), 200)
        assertEquals("前后", acc.answer)
        acc.consume(StreamEvent.TextDelta(1, "续"), 300)
        assertSame(thinking, acc.thinking)
        val answer = acc.answer
        assertEquals("前后续", answer)

        acc.consume(StreamEvent.SignatureDelta(0, "sig"), 400)
        acc.consume(StreamEvent.CitationDelta(1, Citation("https://example.invalid", "来源")), 500)
        assertSame(thinking, acc.thinking)
        acc.consume(StreamEvent.ThinkingDelta(0, "完"), 600)
        assertSame(answer, acc.answer)
        acc.settle(700)
        assertEquals("先想再想完", acc.thinking)

        acc.seed(emptyList())
        assertEquals("", acc.answer)
        assertEquals("", acc.thinking)
    }

    @Test
    fun `未知 index 的增量被忽略，不抛异常`() {
        acc.consume(StreamEvent.TextDelta(9, "幽灵"), 1_000)
        assertTrue(acc.blocks.isEmpty())
    }

    @Test
    fun `思考块记录起止时刻`() {
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Thinking("")), 1_000)
        acc.consume(StreamEvent.ThinkingDelta(0, "先想一下"), 1_100)
        acc.consume(StreamEvent.BlockStop(0), 3_000)
        val block = acc.blocks.single() as ReplyBlock.Thinking
        assertEquals(1_000L, block.startedAt)
        assertEquals(3_000L, block.endedAt)
        assertEquals(2_000L, acc.thinkingMillis(9_999))
    }

    @Test
    fun `未结束的思考按当前时刻计用时`() {
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Thinking("")), 1_000)
        assertEquals(4_000L, acc.thinkingMillis(5_000))
    }

    @Test
    fun `没有思考块时用时为 null`() {
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Text("正文")), 1_000)
        assertNull(acc.thinkingMillis(5_000))
    }

    @Test
    fun `签名为增量拼接`() {
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Thinking("想")), 1_000)
        acc.consume(StreamEvent.SignatureDelta(0, "abc"), 1_100)
        acc.consume(StreamEvent.SignatureDelta(0, "def"), 1_200)
        assertEquals("abcdef", (acc.blocks.single() as ReplyBlock.Thinking).signature)
    }

    @Test
    fun `同一块内引用按 url 去重`() {
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Text("甲")), 1_000)
        val citation = Citation("https://a/1", "标题", "甲")
        acc.consume(StreamEvent.CitationDelta(0, citation), 1_100)
        acc.consume(StreamEvent.CitationDelta(0, citation.copy(citedText = "甲更多")), 1_200)
        assertEquals(1, (acc.blocks.single() as ReplyBlock.Text).citations.size)
    }

    @Test
    fun `多个块保持到达顺序`() {
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Thinking("")), 1_000)
        acc.consume(StreamEvent.BlockStop(0), 2_000)
        acc.consume(
            StreamEvent.BlockStart(
                1,
                ReplyBlock.ToolUse("t1", "deepseek_web_search", "search", "search", listOf("天气")),
            ),
            2_100,
        )
        acc.consume(
            StreamEvent.BlockStart(
                2,
                ReplyBlock.SearchResult("t1", "search", listOf(WebSource("https://a/1", "甲"))),
            ),
            3_000,
        )
        acc.consume(StreamEvent.BlockStart(3, ReplyBlock.Text("")), 3_100)
        acc.consume(StreamEvent.TextDelta(3, "回答"), 3_200)

        assertEquals(4, acc.blocks.size)
        assertTrue(acc.blocks[1] is ReplyBlock.ToolUse)
        assertEquals("回答", acc.answer)
    }

    @Test
    fun `块序号在新一轮里可以重来`() {
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Text("甲")), 1_000)
        acc.consume(StreamEvent.BlockStop(0), 1_100)
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Text("乙")), 1_200)
        acc.consume(StreamEvent.TextDelta(0, "丙"), 1_300)
        assertEquals("甲乙丙", acc.answer)
    }

    @Test
    fun `标题与结束原因被记下`() {
        acc.consume(StreamEvent.Title("新标题"), 1_000)
        acc.consume(StreamEvent.Stopped("max_tokens"), 1_100)
        assertEquals("新标题", acc.title)
        assertEquals("max_tokens", acc.stopReason)
    }

    @Test
    fun `安全拒绝时保留已经收到的正文与思考`() {
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Thinking("")), 1_000)
        acc.consume(StreamEvent.ThinkingDelta(0, "想过"), 1_100)
        acc.consume(
            StreamEvent.BlockStart(1, ReplyBlock.ToolUse("t", "deepseek_web_search", "search", "search")),
            1_200,
        )
        acc.consume(StreamEvent.BlockStart(2, ReplyBlock.Text("已经写出来的字")), 1_300)
        acc.consume(StreamEvent.Stopped("refusal"), 1_400)
        acc.settle(2_000)

        // 第三方客户端不替服务端销毁：拒答只影响"还能不能继续写"，不影响"已经写了什么"
        assertEquals(3, acc.blocks.size)
        assertEquals("已经写出来的字", acc.answer)
        assertEquals("想过", acc.thinking)
        assertEquals("refusal", acc.stopReason)
    }

    @Test
    fun `正常结束时只收口未结束的思考`() {
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Text("正文")), 1_000)
        acc.consume(StreamEvent.BlockStart(1, ReplyBlock.Thinking("")), 1_100)
        acc.consume(StreamEvent.ThinkingDelta(1, "想了"), 1_200)
        acc.consume(StreamEvent.Stopped("end_turn"), 1_300)
        acc.settle(4_000)

        assertEquals(2, acc.blocks.size)
        assertNotNull((acc.blocks[1] as ReplyBlock.Thinking).endedAt)
        assertEquals("正文", acc.answer)
        assertEquals("想了", acc.thinking)
    }

    @Test
    fun `续写时新内容接在已有块之后`() {
        acc.seed(listOf(ReplyBlock.Text("前半段")))
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Text("")), 2_000)
        acc.consume(StreamEvent.TextDelta(0, "后半段"), 2_100)
        acc.consume(StreamEvent.Stopped("end_turn"), 2_200)
        acc.settle(2_300)

        assertEquals(2, acc.blocks.size)
        assertEquals("前半段后半段", acc.answer)
    }

    @Test
    fun `续写遇到安全拒绝时两段正文都在`() {
        val seeded = ReplyBlock.Text("已经写好的半篇")
        acc.seed(listOf(seeded))
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Text("这一轮写出来的")), 2_000)
        acc.consume(StreamEvent.Stopped("refusal"), 2_100)
        acc.settle(2_200)

        // 上一轮与这一轮的字都不动 —— 「继续生成」绝不能变成删稿
        assertEquals(2, acc.blocks.size)
        assertEquals("已经写好的半篇这一轮写出来的", acc.answer)
    }

    @Test
    fun `续写后块序号从 0 重新开始，不覆盖已有块`() {
        acc.seed(listOf(ReplyBlock.Text("甲")))
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Text("乙")), 2_000)
        assertEquals(listOf("甲", "乙"), acc.blocks.map { (it as ReplyBlock.Text).text })
    }

    @Test
    fun `已发布快照与后续正文引用和思考元数据隔离`() {
        val citation = Citation("https://example.invalid/source", "来源")
        acc.consume(StreamEvent.BlockStart(4, ReplyBlock.Text("前")), 1_000)
        acc.consume(StreamEvent.BlockStart(2, ReplyBlock.Thinking("初")), 1_100)
        val first = acc.blocks
        assertSame(first, acc.blocks)

        acc.consume(StreamEvent.TextDelta(4, "后"), 1_200)
        acc.consume(StreamEvent.CitationDelta(4, citation), 1_300)
        acc.consume(StreamEvent.CitationDelta(4, citation.copy(title = "重复")), 1_400)
        acc.consume(StreamEvent.ThinkingDelta(2, "想"), 1_500)
        acc.consume(StreamEvent.SignatureDelta(2, ""), 1_600)
        val second = acc.blocks

        acc.consume(StreamEvent.ThinkingDelta(2, "完"), 1_700)
        acc.consume(StreamEvent.SignatureDelta(2, "sig"), 1_800)
        acc.consume(StreamEvent.BlockStop(2), 1_900)
        assertEquals(
            listOf(ReplyBlock.Text("前后", listOf(citation)), ReplyBlock.Thinking("初想完", "sig", 1_100, 1_900)),
            acc.blocks,
        )
        assertEquals(
            listOf(ReplyBlock.Text("前"), ReplyBlock.Thinking("初", startedAt = 1_100)),
            first,
        )
        assertEquals(
            listOf(ReplyBlock.Text("前后", listOf(citation)), ReplyBlock.Thinking("初想", "", 1_100)),
            second,
        )
    }

    @Test
    fun `续写多批交错增量在序号复用和收尾后都保留`() {
        val historical = ReplyBlock.Thinking("旧想", startedAt = 500)
        val seed = mutableListOf(historical, ReplyBlock.Text("旧答"))
        acc.consume(StreamEvent.Stopped(ReplyAccumulator.MaxTokens), 900)
        acc.seed(seed)
        seed.clear()
        assertNull(acc.stopReason)
        val before = acc.blocks

        acc.consume(StreamEvent.BlockStart(7, ReplyBlock.Text("甲")), 1_000)
        acc.consume(StreamEvent.BlockStart(0, ReplyBlock.Thinking("乙")), 1_100)
        acc.consume(StreamEvent.TextDelta(7, "一"), 1_200)
        acc.consume(StreamEvent.ThinkingDelta(0, "一"), 1_300)
        acc.consume(StreamEvent.TextDelta(7, "二"), 1_400)
        assertEquals("旧答甲一二", acc.answer)

        acc.consume(StreamEvent.ThinkingDelta(0, "二"), 1_500)
        acc.consume(StreamEvent.TextDelta(7, "三"), 1_600)
        assertEquals("旧想乙一二", acc.thinking)

        acc.consume(StreamEvent.TextDelta(7, "四"), 1_700)
        acc.consume(StreamEvent.BlockStart(7, ReplyBlock.Text("丙")), 1_800)
        acc.consume(StreamEvent.ThinkingDelta(7, "错类型"), 1_900)
        acc.consume(StreamEvent.TextDelta(-1, "未知序号"), 2_000)
        acc.consume(StreamEvent.TextDelta(7, "五"), 2_100)
        acc.consume(StreamEvent.ThinkingDelta(0, "三"), 2_200)
        acc.consume(StreamEvent.BlockStop(0), 2_300)
        acc.consume(StreamEvent.ThinkingDelta(0, "已结束"), 2_400)
        acc.consume(StreamEvent.Stopped("end_turn"), 2_500)
        acc.settle(2_600)
        acc.consume(StreamEvent.TextDelta(7, "已收尾"), 2_700)

        assertEquals(
            listOf(
                historical.copy(endedAt = 2_600),
                ReplyBlock.Text("旧答"),
                ReplyBlock.Text("甲一二三四"),
                ReplyBlock.Thinking("乙一二三", startedAt = 1_100, endedAt = 2_300),
                ReplyBlock.Text("丙五"),
            ),
            acc.blocks,
        )
        assertEquals(listOf(historical, ReplyBlock.Text("旧答")), before)
        assertEquals("旧答甲一二三四丙五", acc.answer)
        assertEquals("旧想乙一二三", acc.thinking)
        assertEquals("end_turn", acc.stopReason)
    }
}
