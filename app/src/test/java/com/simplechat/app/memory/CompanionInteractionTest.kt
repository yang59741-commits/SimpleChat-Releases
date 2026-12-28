package com.simplechat.app.memory

import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.db.CompanionEvidence
import com.simplechat.app.net.TokenizerFamily
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class CompanionInteractionTest {
    private val zone = ZoneId.systemDefault()
    private fun at(iso: String) = LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
    private val now = at("2027-01-06T16:30")
    private val day = 86_400_000L
    private val seed = (0L..1000L).first { Random(it).nextInt(16) == 0 }
    private val usage = CompanionUsage()
    private val plan = CompanionEvidence("plan", "elsewhere", "我明天下午三点去面试", "祝你顺利。", now - day)
    private val first = CompanionEvidence("one", "old", "我们一起聊过看萤火虫，那次好开心！", "那晚聊天真有趣。", now - 30 * day)
    private val second = CompanionEvidence("two", "older", "我们一起聊过风筝，真好玩！", "我也喜欢这个话题。", now - 60 * day)

    private fun preview(
        text: String, rows: List<CompanionEvidence>, ancestors: List<String> = emptyList(),
        time: Long = now, scope: String = "fox", chat: String = "here", immersive: Boolean = true,
        last: String = "", budget: Int = 240, randomSeed: Long = seed,
    ) = usage.preview(rows, time, scope, chat, text, text, last, immersive, budget, randomSeed, ancestors)

    @Test fun deadlinesUseTheSourceCalendarAndRequireVerificationAfterTheDueTime() {
        val source = at("2026-12-31T23:45")
        assertEquals("2027-01-01 20:30", CompanionSchedule.parse("明晚八点半", source)?.label)
        assertEquals("2027-01-08 15:30", CompanionSchedule.parse("下周五下午三点半", source)?.label)
        assertEquals("2027-01-01 00:15", CompanionSchedule.parse("30分钟后", source)?.label)
        assertNull(CompanionSchedule.parse("2027年2月30日", source))
        val january = requireNotNull(CompanionSchedule.parse("下个月一起看流星雨", source))
        assertEquals("2027-01", january.label)
        assertEquals(at("2027-02-01T00:00"), january.dueAt)
        assertEquals("2027-01-08", CompanionSchedule.parse("下个月8号", source)?.label)
        assertEquals(Interaction.PROMISE, CompanionSignals.detect("说好了", "我下个月陪你去看烟花。")?.kind)
        val due = preview("还记得面试吗", listOf(plan))
        assertTrue(due.text, "2027-01-06 15:00" in due.text && "先核实" in due.text)
        assertTrue("已到期" in due.text)
        assertFalse("已到期" in preview("还记得面试吗", listOf(plan), time = now - 2 * 3_600_000L).text)
        assertTrue(preview("还记得面试吗", listOf(plan), time = now + 4 * day).text.isEmpty())
        val dated = preview("2027年1月5日我说的面试怎么样了？", listOf(plan), time = now + 20 * day)
        assertTrue(dated.text, "已过期" in dated.text)
    }

    @Test fun explicitFutureDatesCanOutliveTheOldFourteenDayWindowAndRevisionsWin() {
        val future = plan.copy(user = "我准备在2027年2月12日去面试", createdAt = now - 35 * day)
        val revised = plan.copy(replyId = "new", user = "我的面试改到下周五下午四点", createdAt = now - 1000)
        val cancel = plan.copy(replyId = "cancel", user = "我的面试取消了", createdAt = now - 500)
        val unrelated = plan.copy(replyId = "other", user = "陶艺课取消了", createdAt = now - 100)
        assertTrue("2027-02-12" in preview("还记得面试吗", listOf(future, unrelated)).text)
        val result = preview("还记得面试吗", listOf(revised, future))
        assertTrue(result.text, "2027-01-15 16:00" in result.text)
        assertFalse("2027-02-12" in result.text)
        assertEquals("", preview("还记得面试吗", listOf(future, revised, cancel)).text)
    }

    @Test fun ambiguousReferenceNeedsOneLiveTopicAndNeverPromotesSpeculation() {
        val other = plan.copy(user = "我正在学陶艺", replyId = "other")
        val question = "那件事呢？"
        assertTrue("面试" in preview(question, listOf(plan)).text)
        assertTrue(preview(question, listOf(other, plan)).text.isEmpty())
        assertTrue(preview(question, listOf(plan), last = "换个话题吧").text.isEmpty())
        assertFalse(CompanionSignals.detect("下次聊旅行", "如果可以，我下次一定陪你去。")?.kind == Interaction.PROMISE)
        val promised = plan.copy(user = "我们聊过乐队", assistant = "我答应你，明天下午三点陪你聊乐队。")
        val promiseText = preview("你答应过什么？", listOf(promised)).text
        assertTrue(promiseText, "不表示兑现" in promiseText && "已到期" in promiseText)
    }

    @Test fun aDirectQuestionCanStillVerifyAnExpiredPromiseButCannotReviveACancellation() {
        val promise = first.copy(user = "想聊聊音乐会", assistant = "我明天下午三点陪你聊音乐会。")
        val expired = preview("你答应过什么？", listOf(promise, plan))
        assertTrue(expired.text, "已过期" in expired.text && "不表示兑现" in expired.text && "音乐会" in expired.text)
        assertEquals("", preview("早安", listOf(promise)).text)
        val cancelled = second.copy(user = "音乐会取消了", createdAt = now - day)
        assertTrue(preview("你答应过什么？", listOf(cancelled, promise)).text.isBlank())
    }

    @Test fun aShortAcceptanceDoesNotMergeTwoDifferentAssistantPromises() {
        val music = plan.copy(user = "好啊", assistant = "我答应你，下次聊音乐会。")
        val books = plan.copy(user = "好啊", assistant = "我答应你，下次聊读书会。", replyId = "books", createdAt = now - 60_000)
        val result = preview("还记得音乐会吗", listOf(music, books))
        assertTrue(result.text, "音乐会" in result.text)
        assertFalse("读书会" in result.text)
        assertTrue(preview("你答应过什么？", listOf(music, books)).text.isEmpty())
    }

    @Test fun successfulDeliveryCarriesOneThreadTwiceOnlyInsideTheSameVisibleBranchAndScope() {
        val firstPick = preview("还记得面试吗", listOf(plan))
        assertTrue(firstPick.text.isNotBlank())
        assertEquals("", preview("然后呢", listOf(plan), listOf("r1")).text)
        usage.commit("fox", "here", "r1", now, firstPick)
        assertEquals("", preview("然后呢", listOf(plan), listOf("r1"), scope = "otter").text)
        assertEquals("", preview("然后呢", listOf(plan), listOf("r1"), chat = "else").text)
        assertEquals("", preview("然后呢", listOf(plan), listOf("another")).text)
        assertEquals("", preview("然后呢", emptyList(), listOf("r1")).text)
        assertEquals("", preview("然后呢", listOf(plan), listOf("r1"), time = now + 1_800_001).text)
        val follow = preview("然后呢", listOf(plan), listOf("r1"))
        assertTrue("面试" in follow.text)
        usage.commit("fox", "here", "r2", now, follow)
        val again = preview("接着说", listOf(plan), listOf("r1", "r2"))
        assertTrue("面试" in again.text)
        usage.commit("fox", "here", "r3", now, again)
        assertEquals("", preview("然后呢", listOf(plan), listOf("r1", "r2", "r3")).text)
        assertTrue("面试" in preview("还记得面试吗", listOf(plan), listOf("r3")).text)
    }

    @Test fun probingDoesNotConsumeCooldownAndTheSameEventDoesNotRepeatAutomatically() {
        val style = first.copy(user = "你好可爱", assistant = "（微微一笑）谢谢。")
        val candidate = preview("你好棒", listOf(style))
        assertTrue(candidate.text.isNotBlank())
        usage.commit("fox", "here", "r0", now, null)
        assertEquals(candidate, preview("你好棒", listOf(style), listOf("r0")))
        usage.commit("fox", "here", "r1", now, candidate)
        assertEquals("", preview("你好棒", listOf(style), listOf("r1")).text)
        assertTrue(preview("你好棒", listOf(style), listOf("r1"), time = now + 6 * 3_600_000).text.isNotBlank())
    }

    @Test fun seededSmallTalkSamplesAtMostOneWarmMomentAndRespectsCooldown() {
        val rows = listOf(first, second)
        val sample = preview("随便聊聊吧", rows)
        assertTrue(sample.text, sample.spontaneous)
        assertEquals(1, sample.sources.size)
        assertTrue(("风筝" in sample.text) xor ("萤火虫" in sample.text))
        assertEquals(sample, preview("随便聊聊吧", rows))
        assertTrue(TokenEstimate.of(sample.text, TokenizerFamily.CLAUDE) <= 240)
        val choices = (1L..256L).map { preview("随便聊聊吧", rows, randomSeed = it) }
        assertEquals(setOf("one", "two"), choices.flatMap { it.sources }.toSet())
        assertTrue(choices.count { it.spontaneous } in 1..40)
        usage.commit("fox", "here", "greeting", now, sample)
        assertEquals("", preview("随便聊聊吧", rows, listOf("greeting"), time = now + day - 1).text)
        assertTrue(preview("随便聊聊吧", rows, listOf("greeting"), time = now + day + 1).spontaneous)
    }

    @Test fun noSpontaneousTaskCrisisPrivacyOrOrdinaryModeAndActualTopicHasPriority() {
        val rows = listOf(first)
        for (current in listOf("你好，帮我改代码", "我快撑不住了", "别翻历史", "不要查看其他对话", "hello, write a report")) {
            assertFalse(preview(current, rows).spontaneous)
        }
        for (privateText in listOf("家里", "医院", "工资", "住址和电话", "密码", "自残", "贷款", "失眠", "medical")) {
            val sensitive = first.copy(user = first.user + privateText)
            assertFalse(preview("随便聊聊", listOf(sensitive)).spontaneous)
            assertFalse(preview("随便聊聊", rows, last = privateText).spontaneous)
        }
        assertFalse(preview("随便聊聊", rows, immersive = false).spontaneous)
        assertFalse(preview("随便聊聊", rows, budget = 58).spontaneous)
        assertFalse(preview("随便聊聊", listOf(first.copy(createdAt = now - day))).spontaneous)
        val remembered = preview("还记得萤火虫吗", rows)
        assertTrue("萤火虫" in remembered.text)
        assertFalse(remembered.spontaneous)
    }

    @Test fun broadRequestsPreferImportantEventsAndDuplicatesDoNotInflateTheContext() {
        val milestone = first.copy(user = "我终于毕业了！", createdAt = now - 210 * day)
        val recent = second.copy(user = "我们一起聊过昨天的天气", createdAt = now - day)
        val selected = preview("还记得哪些重要的事？", listOf(milestone, milestone.copy(replyId = "copy"), recent))
        assertTrue("毕业" in selected.text)
        assertEquals(1, selected.sources.size)
        assertFalse("天气" in selected.text)
    }
}
