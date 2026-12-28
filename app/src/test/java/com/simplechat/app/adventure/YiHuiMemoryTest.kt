package com.simplechat.app.adventure

import com.simplechat.app.memory.ADVENTURE_MEMORY_TAG
import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryOrigin
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.WarehouseEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YiHuiMemoryTest {
    private val address = MemoryEntry(content = "叫我阿南", category = "profile", updatedAt = 1)
    private val promise = MemoryEntry(
        content = "用户和小云约好每年冬至都给橘猫织一条围巾。", category = "agreement",
        updatedAt = 2, sourceConversationId = "daily",
    )
    private val state = MemoryState(entries = listOf(address, promise))
    private fun find(input: MemoryState, profile: String = "") = YiHuiMemory.find(input, "小云", profile, 10)
        .takeIf { it.line != null }

    @Test fun usesOneGroundedEventAndAnExplicitDailyAddress() {
        val expected = YiHuiMemory("阿南", "“还记得吗？我们约好每年冬至都给橘猫织一条围巾。”")
        assertEquals(expected, find(state))
        assertEquals(expected, find(MemoryState(entries = listOf(promise)), "你叫小云，请叫我「阿南」。"))
        assertEquals("“还记得吗？我们曾一起在海边给那只受伤的小猫包扎过。”",
            find(state.copy(entries = listOf(address, promise.copy(content = "我们曾一起在海边给那只受伤的小猫包扎过。"))))?.line)
    }

    @Test fun doesNotInventAnAddressOrUseFictionUnrelatedPreferencesOrOtherPeoplesEvents() {
        assertNull(find(MemoryState(entries = listOf(promise))))
        assertNull(find(MemoryState(entries = listOf(address))))
        val invalid = listOf(
            promise.copy(content = "用户喜欢吃橙子。"),
            promise.copy(content = "我们一起喜欢上了青柠味的气泡水。"),
            promise.copy(content = "我们想一起去海边看一次日出。"),
            promise.copy(content = "我们没有一起去过海边看日出。"),
            promise.copy(content = "我们一起经历了很多事。"),
            promise.copy(content = "我们一起留下了许多美好的回忆。"),
            promise.copy(content = "用户和小雨约好每年冬至都给橘猫织一条围巾。"),
            promise.copy(content = ADVENTURE_MEMORY_TAG + promise.content),
            promise.copy(origin = MemoryOrigin.ADVENTURE),
            promise.copy(updatedAt = 11),
            promise.copy(evidence = "我们从未约好过。"),
            promise.copy(content = "我们一起看过山里的鸟。还有别的事。"),
            promise.copy(evidence = "Bearer abcdefghijklmnop"),
            promise.copy(topic = "Bearer abcdefghijklmnop"),
        )
        for (item in invalid) assertNull(item.content, find(state.copy(entries = listOf(item, address))))
    }

    @Test fun disabledAndPausedMemoryCannotRevealAChoice() {
        assertNull(find(state.copy(enabled = false)))
        assertNull(find(state.copy(pausedConversationIds = setOf("daily"))))
    }
    @Test fun onlyTheAgreedTitleActuallyUtteredByTheCompanionCanStandAlone() {
        val agreement = promise.copy(content = "用户让小云以后自称「在下」。", category = "preference")
        fun clue(rule: MemoryEntry = agreement, speech: String = "别担心，在下来帮你。") =
            YiHuiMemory.find(MemoryState(entries = listOf(rule)), "小云", "", 10, spoken = listOf(speech))
        val heard = clue()
        assertEquals("在下", heard.selfTitle)
        assertNull(heard.address)
        assertEquals("“等等，刚才那声「在下」……还记得是谁让你这么自称的吗？”", heard.line)
        for (speech in listOf("", "天在下雨。", "你说的是「在下」吗？", "在下雨吗？", "他说：“在下来帮你。”")) {
            assertNull(speech, clue(speech = speech).line)
        }
        for (rule in listOf("用户自称在下", "小云习惯自称在下", "用户要求小云自称我", "用户让小云不要自称在下",
            "用户让小云自称在下，仅限这次扮演", "小鹿与用户约定小鹿自称在下")) {
            assertNull(rule, clue(agreement.copy(content = rule)).selfTitle)
        }
        val assigned = agreement.copy(content = "用户给小云的专属自称是「在下」。")
        assertEquals(heard, clue(assigned, "在下……不记得了。"))
        assertNull(clue(agreement.copy(evidence = "请在临时剧情里自称在下")).line)
        val convention = agreement.copy(content = "助手称呼用户为「阿暖」。", evidence = "以后你用「小生」自称。")
        val pair = clue(convention, "小生愿陪你。")
        assertEquals("阿暖", pair.address)
        assertEquals("小生", pair.selfTitle)
    }

    @Test fun theArchiveRespectsTheOpeningTimePrivacyAndSourcePause() {
        val saved = WarehouseEntry(promise, 8)
        val active = MemoryState(entries = listOf(address))
        fun fromArchive(item: WarehouseEntry, input: MemoryState = active) =
            YiHuiMemory.find(input, "小云", "", 10, warehouse = listOf(item), privateGoal = "拼图").line
        assertEquals(find(state)?.line, fromArchive(saved))
        for (item in listOf(saved.copy(archivedAt = 11), saved.copy(entry = promise.copy(updatedAt = 11)),
            saved.copy(keywords = listOf("拼图")), saved.copy(entry = promise.copy(evidence = "打卡照片")),
            saved.copy(entry = promise.copy(origin = MemoryOrigin.ADVENTURE)))) {
            assertNull(fromArchive(item))
        }
        assertNull(fromArchive(saved, active.copy(pausedConversationIds = setOf("daily"))))
        assertNull(fromArchive(saved, active.copy(enabled = false)))
        assertNull(YiHuiMemory.find(state, "小云", "", 10, privateGoal = "织一条围巾").line)
        assertEquals("阿南", YiHuiMemory.find(active, "小云", "", 10, needEvent = false).address)
    }

    @Test fun concreteArchivedEventIsPreferredToARecentVagueMemory() {
        val general = promise.copy(content = "我们一起过了很开心的一天。", updatedAt = 8)
        val archive = promise.copy(content = "窗外下雪了。那天，助手跟用户一起给窗台上的橘猫织了围巾。后来雪停了。")
        val result = YiHuiMemory.find(MemoryState(entries = listOf(address, general)), "小云", "", 10,
            warehouse = listOf(WarehouseEntry(archive, 7)))
        assertEquals("“还记得吗？我们那天一起给窗台上的橘猫织了围巾。”", result.line)
    }
}
