package com.simplechat.app.memory

import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.db.CompanionEvidence
import com.simplechat.app.net.TokenizerFamily
import org.junit.Assert.*
import org.junit.Test

class CompanionRecallTest {
    private val now = 1_800_000_000_000L

    private fun pair(
        user: String, reply: String = "嗯，我听见了。", age: Long = 1000, conversation: String = "previous",
    ) = CompanionEvidence("a$age", conversation, user, reply, now - age)

    private fun recall(
        text: String, vararg rows: CompanionEvidence, last: String = "", immersive: Boolean = true, budget: Int = 240,
    ) = CompanionRecall.select(rows.toList(), now, "current", text, text, last, immersive, budget)

    @Test fun rolesDependOnCharacterAndPresetsButNotOnProviderOrMemoryContent() {
        val scope = CompanionIdentity.scope("甲", "讲故事", listOf("温柔"), "")
        assertEquals(scope, CompanionIdentity.scope("甲", " 讲故事 ", listOf("温柔"), ""))
        assertNotEquals(scope, CompanionIdentity.scope("乙", "讲故事", listOf("温柔"), ""))
        assertNotEquals(scope, CompanionIdentity.scope("甲", "讲故事", listOf("严肃"), ""))
        assertNotEquals(scope, CompanionIdentity.scope("甲", "讲故事", listOf("温柔"), "身份乙"))
        assertFalse(scope.contains("温柔"))
    }

    @Test fun openingCanReferToOneRecentThreadButNeverChoosesAmongUnrelatedPlans() {
        val first = pair("我明天要去交毕业作品。")
        val other = pair("我打算周末学习陶艺。", age = 3000, conversation = "second")
        val only = recall("终于弄好了！", first)
        assertTrue(only.contains("毕业作品"))
        assertTrue(only.contains("结果未知"))
        assertEquals("", recall("终于弄好了！", first, other))
        assertEquals("", recall("今天有什么新闻", first))
        assertEquals("", recall("终于弄好了！", first, last = "我们在讨论另一个话题"))
        assertEquals("", recall("我说过的毕业作品呢", first.copy(createdAt = now + 8)))
        assertEquals("", recall("还记得毕业作品吗", first.copy(createdAt = now - 15L * 86_400_000L)))
    }

    @Test fun resolutionOrCancellationRetiresTheMatchingOpenThreadWithoutRewritingHistory() {
        val first = pair("我正在修表情键盘问题", age = 4_000)
        val other = pair("我打算学手工编织", age = 2_000, conversation = "second")
        val done = pair("表情键盘问题终于解决了！", conversation = "other")
        val current = recall("还记得表情键盘问题吗", first, done)
        assertTrue(current.contains("终于解决"))
        assertFalse(current.contains("正在修"))
        val cancelled = pair("表情键盘问题取消了。", conversation = "current")
        assertEquals("", recall("还记得表情键盘问题吗", first, cancelled, last = "嗯"))
        assertTrue(recall("还记得手工编织吗", first, cancelled, other).contains("手工编织"))
        assertEquals("", recall("还记得表情键盘吗", first.copy(conversationId = "current")))
    }

    @Test fun newerHabitWinsRegardlessOfInputOrderAndCurrentCorrectionHasPriority() {
        val old = pair("以后请叫我小林", age = 3000)
        val new = pair("以后叫我阿蓝就好", conversation = "second")
        for (list in listOf(listOf(old, new), listOf(new, old))) {
            val result = recall("还记得怎么称呼我吗？", *list.toTypedArray())
            assertTrue(result.contains("阿蓝"))
            assertFalse(result.contains("小林"))
        }
        assertEquals("", recall("以后叫我小方就行", old, new))
        val comfort = pair("以后我难过时请听我讲完，别急着给建议")
        assertTrue(recall("我今天有点难过", comfort).contains("别急着给建议"))
    }

    @Test fun shortNamedTopicsAreDistinctAndCanBeResolvedAcrossChats() {
        val interview = pair("我明天要去面试", age = 3000)
        val keyboard = pair("我还没修好键盘", age = 2500, conversation = "second")
        val text = recall("上次面试怎么样了？", interview, keyboard)
        assertTrue(text.contains("面试"))
        assertFalse(text.contains("键盘"))
        val end = pair("我的面试过了！", conversation = "elsewhere")
        val updated = recall("还记得面试吗", interview, keyboard, end)
        assertTrue(updated.contains("面试过了"))
        assertFalse(updated.contains("明天要去"))
        assertEquals("", recall("我以前不是在说这个问题", interview, keyboard))
    }

    @Test fun promisesAreAttributedAndNotEvidenceThatSomethingHappened() {
        val ok = pair("想聊聊毕业典礼", "嗯。下次我陪你聊毕业典礼。")
        val context = recall("上次你答应过的毕业典礼呢", ok)
        assertTrue(context.contains("你当时说"))
        assertTrue(context.contains("下次我陪你"))
        assertFalse(CompanionSignals.detect(ok.user, "如果有时间，下次我陪你去。")?.kind == Interaction.PROMISE)
        assertFalse(CompanionSignals.isFinished("还没解决呢"))
        assertFalse(CompanionSignals.isFinished("终于搞定了吗？"))
    }

    @Test fun examplesOnlyServeTheSameOccasionAndAreNotReplayedEveryTurn() {
        val row = pair("你真可爱", "（轻轻摇头）才没有。")
        assertTrue(recall("你好棒呀", row).contains("轻轻摇头"))
        assertEquals("", recall("你真厉害", row, immersive = false))
        assertEquals("", recall("你真厉害", row, last = "（轻轻摇头）昨天说过"))
        assertEquals("", recall("你真厉害，解释代码里这行的意思", row))
        assertEquals("", recall("你真让我失望", row))
        assertEquals("", recall("我以前不是在说这个问题", pair("我以前用这个，现在是另一个。")))
        assertEquals("", recall("今天好累", row))
        assertEquals("", recall("你真厉害", row, budget = 58))
    }

    @Test fun personalRecollectionIsNotStoredAsRealWorldParticipation() {
        val row = pair("昨天多亏你陪我聊毕业设计", "能陪你聊聊天真好。")
        val context = recall("上次我们说的毕业设计呢", row)
        assertTrue(context.contains("用户："))
        assertTrue(context.contains("你回应"))
        assertFalse(context.contains("共同经历"))
        assertTrue(TokenEstimate.of(context, TokenizerFamily.CLAUDE) <= 240)
        assertEquals("", recall("不要查看其他对话，上次我们说的毕业设计呢", row))
        assertNull(CompanionSignals.detect("不要记住我明天要去毕业典礼", "好的"))
        assertNull(CompanionSignals.detect("在这个剧本里我准备去毕业典礼", "好的"))
        assertNull(CompanionSignals.detect("我准备去毕业典礼", ""))
    }
}
