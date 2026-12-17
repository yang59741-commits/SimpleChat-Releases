package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 朗读前的正文清洗。
 *
 * 判据只有一条：**念出来像人话**。所以 code fence 必须整块消失
 * （逐字符念 `fun main()` 毫无意义），链接要留文字、表格行要整行跳过。
 */
class SpeechTextTest {

    @Test
    fun `read-aloud handles alternate citation spelling and speaks ordinary link labels`() {
        for (stageDirections in listOf(true, false)) {
            assertEquals("正文。普通 M1", prepareForSpeech("正文。[[来源：１；２]]【【３】】普通 [M1](https://example.test)", filterStageDirections = stageDirections))
            assertEquals("读 记忆：举例", prepareForSpeech("读 [记忆：举例](https://example.test)", filterStageDirections = stageDirections))
            assertEquals("例 [M1]。", prepareForSpeech("例 `[M1]`。", filterStageDirections = stageDirections))
        }
    }

    @Test
    fun `web citation badges and legacy markers are not spoken`() {
        assertEquals("消息属实。", prepareForSpeech("消息属实。[1][2][citation:3][⁴](https://example.com)[₅](#cite-5)[ ₆ ](https://example.com)"))
        assertEquals("见 官方文档 第二节", prepareForSpeech("见 [官方文档](https://example.com)[1] 第二节"))
    }

    @Test
    fun `memory and conversation citations are not spoken`() {
        assertEquals("你喜欢猫。之前提过。", prepareForSpeech("你喜欢猫。【记忆：memory-1】之前提过。【会话：养猫；消息：message-1】"))
        assertEquals("内容。", prepareForSpeech("内容。【会话: 标题; 消息: message-1】"))
        assertEquals("后文。", prepareForSpeech("【会话：标题(草稿；消息：m1】后文。"))
    }

    @Test
    fun `fullwidth numeric citations are not spoken`() {
        assertEquals("消息属实。", prepareForSpeech("消息属实。【1】【3】【2、4】"))
    }

    @Test
    fun `citation cleanup preserves literal inline code and ordinary links`() {
        assertEquals("数组 [1]，见 第三节。", prepareForSpeech("数组 `[1]`，见 [第三节](https://example.com)。"))
    }

    @Test
    fun `围栏代码块整块被剥掉`() {
        val text = prepareForSpeech(
            """
            先看这段：

            ```kotlin
            fun main() {
                println("hello")
            }
            ```

            就是这样。
            """.trimIndent(),
        )
        assertFalse(text.contains("fun main"))
        assertFalse(text.contains("```"))
        assertTrue(text.contains("就是这样"))
    }

    @Test
    fun `行内代码去掉反引号但保留内容`() {
        assertEquals("用 remember 就够了", prepareForSpeech("用 `remember` 就够了"))
    }

    @Test
    fun `链接只保留文字`() {
        assertEquals("见 官方文档 第二节", prepareForSpeech("见 [官方文档](https://example.com) 第二节"))
    }

    @Test
    fun `图片整个丢弃`() {
        assertEquals("看图", prepareForSpeech("看图 ![截图](https://example.com/a.png)"))
        assertEquals("", prepareForSpeech("![1](https://example.com/a.png)"))
    }

    @Test
    fun `含转义或尖括号的链接目标不会泄露地址或吞掉后文`() {
        for (target in listOf("""https://example.com/report\)v2?ticket=abc""", "<https://example.com/report(v2>")) {
            assertEquals("见说明后续。", prepareForSpeech("见[说明]($target)后续。").filterNot(Char::isWhitespace))
        }
    }

    @Test
    fun `标题与列表的记号被剥掉`() {
        assertEquals(
            "第一章\n第一条\n第二条",
            prepareForSpeech("## 第一章\n- 第一条\n- 第二条"),
        )
    }

    @Test
    fun `有序列表与引用也剥掉`() {
        assertEquals(
            "引用的话\n第一点",
            prepareForSpeech("> 引用的话\n1. 第一点"),
        )
    }

    @Test
    fun `表格行整行跳过`() {
        val text = prepareForSpeech(
            """
            对照如下：

            | 项 | 值 |
            |---|---|
            | 甲 | 1 |

            完毕。
            """.trimIndent(),
        )
        assertFalse(text.contains("|"))
        assertTrue(text.contains("对照如下"))
        assertTrue(text.contains("完毕"))
    }

    @Test
    fun `强调记号被剥掉`() {
        assertEquals("很重要的一点", prepareForSpeech("**很重要**的一点"))
        assertEquals("斜体文字", prepareForSpeech("*斜体文字*"))
        assertEquals("划掉", prepareForSpeech("~~划掉~~"))
    }

    @Test
    fun `分割线被跳过`() {
        assertEquals("上\n\n下", prepareForSpeech("上\n\n---\n\n下"))
    }

    @Test
    fun `纯文本原样通过`() {
        assertEquals("雨是从傍晚开始下的。", prepareForSpeech("雨是从傍晚开始下的。"))
    }

    @Test
    fun `空正文返回空串`() {
        assertEquals("", prepareForSpeech(""))
        assertEquals("", prepareForSpeech("   \n\n  "))
    }

    @Test
    fun `多个空行压成一个段间空行`() {
        assertEquals("甲\n\n乙", prepareForSpeech("甲\n\n\n\n\n乙"))
    }

    @Test
    fun `朗读清洗剥离中英文括号内的动作和心情描写`() {
        assertEquals(
            "今天辛苦你了，先休息一下吧。",
            prepareForSpeech(
                "（轻轻叹了口气）今天辛苦你了（摸摸你的头），先休息一下吧（微笑）。",
                filterStageDirections = true,
                normalizeProsody = true,
            ),
        )
        assertEquals(
            "别担心，明天会好起来的。",
            prepareForSpeech(
                "（把毛绒绒的尾巴卷过来）\n*(轻笑)* 别担心，明天会好起来的（拍了拍你的肩）。",
                filterStageDirections = true,
                normalizeProsody = true,
            ),
        )
        assertEquals(
            "嗯，我觉得可行",
            prepareForSpeech(
                "嗯……（想了想）我觉得可行（认真脸）",
                filterStageDirections = true,
                normalizeProsody = true,
            ),
        )
        assertEquals(
            "Hey there! How are you?",
            prepareForSpeech(
                "(sighs softly) Hey there! (smiles warmly) How are you? (waves)",
                filterStageDirections = true,
                normalizeProsody = true,
            ),
        )
    }

    @Test
    fun `仅跳过短动作并保留长叙述`() {
        assertEquals("「我在！」", prepareForSpeech("（耳朵「唰」地立起来）「我在！」"))
        assertEquals("（「我在！」）", prepareForSpeech("（「我在！」）"))
        val message = """
            （被摸到头的一瞬间，耳朵「唰」地立起来，又慢慢软下去，尾巴在身后不争气地摇来摇去）

            主、主人……在下正在认真练剑的。

            （小声）不过……被摸头，也不是不可以。

            （低头，认真补一句）在下会继续努力，不会辜负主人的期望的。

            尾巴又摇了一下。
        """.trimIndent()
        val spoken = prepareForSpeech(message).lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        assertEquals(
            listOf(
                "（被摸到头的一瞬间，耳朵「唰」地立起来，又慢慢软下去，尾巴在身后不争气地摇来摇去）",
                "主、主人……在下正在认真练剑的。",
                "不过……被摸头，也不是不可以。",
                "在下会继续努力，不会辜负主人的期望的。",
                "尾巴又摇了一下。",
            ),
            spoken,
        )
    }

    @Test
    fun `说明性括注及代码参数在两种模式下都完整保留`() {
        val message = "（1）参考[接口（旧版）](https://example.com/docs)，调用 `foo(sighs)`，状态码 (200)。"
        assertEquals(
            "（1）参考接口（旧版），调用foo(sighs)，状态码(200)。",
            prepareForSpeech(message).filterNot(Char::isWhitespace),
        )
        assertEquals(
            "（1）参考接口（旧版），调用foo(sighs)，状态码(200)。",
            prepareForSpeech(message, filterStageDirections = false).filterNot(Char::isWhitespace),
        )
    }

    @Test
    fun `长括注可跨段并嵌套中英文括号`() {
        val aside = "（" + "漫长的旁白".repeat(50) + "\n\n(细节（补充）)\n结尾）"
        assertEquals("前${aside}后", prepareForSpeech("前${aside}后"))
        assertEquals(aside, prepareForSpeech(aside))
        assertEquals("", prepareForSpeech("（轻声）……", normalizeProsody = true))
    }

    @Test
    fun `未闭合括注和多余右括号都保留后文`() {
        assertEquals("保留。（还在输入\n这段旁白", prepareForSpeech("保留。（还在输入\n这段旁白"))
        assertEquals("散步（饭后）（约 30 分钟）。", prepareForSpeech("散步（饭后）（约 30 分钟）。"))
        assertTrue(prepareForSpeech("前文）后文可读。").endsWith("后文可读。"))
    }

    @Test
    fun spokenMathAndCodeUseTheConfiguredLanguage() {
        val words = SpeechWords("See code on screen.", " to the power of ", " subscript ", " squared", " cubed", "See formula.", listOf("alpha"))
        val source = "Math: \$\\alpha_{1}^2\$\n~~~kt\nfun example() {}\n~~~"
        assertEquals("Math: alpha subscript 1 squared\nSee code on screen.", prepareForSpeech(source, words = words))
    }

    @Test
    fun `韵律清洗收敛省略号和波浪线但保留数字区间`() {
        assertEquals(
            "好呀，明天再聊，温度在 10~20 度。",
            prepareForSpeech(
                "好呀……明天再聊~~~温度在 10~20 度……",
                filterStageDirections = true,
                normalizeProsody = true,
            ),
        )
        assertEquals(
            "早点睡哦！",
            prepareForSpeech("早点睡哦~！", filterStageDirections = true, normalizeProsody = true),
        )
    }
}
