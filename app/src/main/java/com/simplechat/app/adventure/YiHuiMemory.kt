package com.simplechat.app.adventure

import com.simplechat.app.memory.MemoryEntry
import com.simplechat.app.memory.MemoryRules
import com.simplechat.app.memory.MemoryState
import com.simplechat.app.memory.WarehouseEntry
import com.simplechat.app.memory.isAdventureMemory

/** 只在本地取出可用于相认的一句话。未选中的经历不进入消息、请求或书签。 */
internal data class YiHuiMemory(
    val address: String? = null,
    val line: String? = null,
    val selfTitle: String? = null,
) {
    companion object {
        private val generalTitles = YiHuiTitles("")
        fun addressIn(text: String): String? = generalTitles.addressIn(text)

        // 公开版保护的是自定义每日事宜，打卡内容也可能只出现在证据或归档关键词中。
        private val checkIn = Regex("每日事宜|每日目标|签到|打卡|\\bcheck[ -]?ins?\\b", RegexOption.IGNORE_CASE)
        private fun String.protectedBy(goal: String?): Boolean =
            goal != null && (checkIn.containsMatchIn(this) || goal.isNotBlank() && contains(goal, ignoreCase = true))

        private fun MemoryEntry.available(state: MemoryState, openedAt: Long, privateGoal: String?): Boolean =
            !isAdventureMemory && updatedAt <= openedAt && sourceConversationId !in state.pausedConversationIds &&
                listOf(content, evidence, topic).none { it.protectedBy(privateGoal) || MemoryRules.containsCredential(it) }

        fun find(
            state: MemoryState?,
            companion: String,
            profile: String,
            openedAt: Long,
            needEvent: Boolean = true,
            warehouse: List<WarehouseEntry> = emptyList(),
            spoken: List<String> = emptyList(),
            privateGoal: String? = null,
        ): YiHuiMemory {
            val titles = YiHuiTitles(companion)
            var address = titles.addressIn(profile)
            var self = titles.selfIn(profile)
            if (state == null || !state.enabled || (!needEvent && address != null && self != null)) {
                return YiHuiMemory(address, selfTitle = self)
            }
            val archived = warehouse.asSequence()
                .filter { it.archivedAt <= openedAt && it.keywords.none { word -> word.protectedBy(privateGoal) } }
                .map { it.entry }
            val entries = (state.entries.asSequence() + archived).filter { it.available(state, openedAt, privateGoal) }
                .sortedByDescending { it.updatedAt }.toList()
            for (entry in entries) {
                if (address != null && self != null) break
                if (address == null) address = titles.addressIn(entry.content) ?: titles.addressIn(entry.evidence)
                if (self == null && !titles.disqualifies(entry.content) && !titles.disqualifies(entry.evidence)) {
                    self = titles.selfIn(entry.content) ?: titles.selfIn(entry.evidence)
                }
            }
            val result = YiHuiMemory(address, selfTitle = self)
            if (!needEvent) return result
            val heard = self != null && YiHuiTitles.usedIn(self, spoken)
            if ((address != null || heard) && companion.isNotBlank()) {
                val event = sharedEvent(entries, companion, address)
                if (event != null) return result.copy(line = "“还记得吗？我们$event。”")
            }
            if (heard) {
                return result.copy(line = "“等等，刚才那声「$self」……还记得是谁让你这么自称的吗？”")
            }
            return result
        }

        private const val time = "(?:上次|当时|那天|那晚|那年|第一次|以前|曾经?|去年(?:冬天)?|昨天|\\d{4}年(?:\\d{1,2}月(?:\\d{1,2}日)?)?)"
        private val leadingTime = Regex("^$time[，,]?")
        private val sharedAction = Regex("^$time?(?:在[^，,]{1,16})?(?:一起|一块儿?|共同|说好|约好|约定)")
        private val occurred = Regex("约定|说好|约好|$time|了|过")
        private val excluded = Regex(
            """从没|并没|没有|没能|不曾|并未|从未|未曾|取消|如果|假如|希望|打算|准备|想要|计划|梦想|可能|偏好|喜欢|讨厌|""" +
                """扮演|虚构|故事里|书中|奇遇|流星雨|瓶盖|气泡水|自称|称呼|[“”「」【】\[\]<>！？?!\r\n]""",
        )
        private val vague = Regex(
            """(?:很多|许多|一些|无数|好多|不少)(?:难忘的?|美好的?)?(?:事情?|回忆|地方|时光|经历|约定)$|""" +
                """(?:开心|快乐|美好|难忘)的(?:一天|一晚|时光)$""",
        )
        private val unreliableContext = Regex("扮演|虚构|故事里|书中|奇遇|剧情|从没|没有一起|并未|从未|未曾|假设|如果")
        private val sentenceBreak = Regex("""[。；;！!\r\n]""")
        private val nonEvents = setOf("profile", "preference", "goal")

        private fun sharedEvent(entries: List<MemoryEntry>, actor: String, name: String?): String? {
            val partner = "(?:${Regex.escape(actor)}|助手|你)"
            val user = if (name == null) "(?:用户|我)" else "(?:${Regex.escape(name)}|用户|我)"
            val pair = Regex("^(?:我们俩?|$partner[和与跟]$user|$user[和与跟]$partner)")
            var fallback: String? = null
            for (entry in entries) {
                if (entry.category in nonEvents || unreliableContext.containsMatchIn(entry.content) ||
                    unreliableContext.containsMatchIn(entry.evidence)) continue
                val content = entry.content.trim().trimEnd('。', '！', '.', '!')
                for (part in content.splitToSequence(sentenceBreak)) {
                    val sentence = part.trim()
                    val prefix = leadingTime.find(sentence)?.value.orEmpty()
                    val body = sentence.drop(prefix.length)
                    val subject = pair.find(body)?.value ?: continue
                    val event = prefix.trimEnd('，', ',') + body.drop(subject.length).trimStart('，', ',', ' ')
                    if (event.length !in 8..60 || (name != null && name in event) || actor in event) continue
                    if (!sharedAction.containsMatchIn(event) || !occurred.containsMatchIn(event)) continue
                    if (excluded.containsMatchIn(event) || vague.containsMatchIn(event)) continue
                    // 多句中的泛指“我们”可能承接其他人，需有时间或明确的双方作锚点。
                    val specific = subject != "我们" || leadingTime.containsMatchIn(event)
                    if (specific) return event
                    if (sentence == content && fallback == null) fallback = event
                }
            }
            return fallback
        }
    }
}
