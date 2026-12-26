package com.simplechat.app.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StickyNoteDiscussionTest {
    @Test
    fun plansAndConcreteSchedulesDoNotRequireAnOpenBoardCommand() {
        for (text in listOf(
            "我想聊聊接下来的计划",
            "我打算开始背单词了",
            "我想做一个小程序",
            "下周要出差",
            "下周的安排有变",
            "明天上午九点去图书馆。",
            "周五下午三点开会",
            "今天要做的事有哪些？",
            "把那次见面改到下周一吧",
            "还有哪些待办？",
            "Let's talk about our weekend plans.",
        )) {
            assertEquals(text, StickyNoteDiscussion.PLAN, stickyNoteDiscussion(text, emptyList()))
        }
    }

    @Test
    fun continuingTheTopicCanRefreshAnOpenBoard() {
        for (text in listOf("第二项还没做完", "那就明天下午三点吧", "先做最重要的", "这一项延期了")) {
            assertEquals(text, StickyNoteDiscussion.FOLLOW_UP, stickyNoteDiscussion(text, emptyList()))
        }
    }

    @Test
    fun softerFutureIntentionsAndDeadlinesAreDetectedAsPlans() {
        for (text in listOf(
            "准备下个月考驾照",
            "想学弹吉他",
            "想考今年秋天的雅思",
            "想练字，每天写半小时",
            "想买一台新的显示器",
            "想开始早睡早起",
            "月底前把房租交了",
            "这周内要完成需求评审",
            "周五前要交项目报告",
            "下个月要去医院体检",
            "记得要寄快递",
            "别忘了买牛奶",
            "这个项目的 ddl 是下周二",
            "The deadline for the submission is next Monday",
            "I plan to finish the draft by Friday",
            "Remind me to renew my passport",
        )) {
            assertEquals(text, StickyNoteDiscussion.PLAN, stickyNoteDiscussion(text, emptyList()))
        }
    }

    @Test
    fun casualChatDoesNotStartOrExtendTheTimer() {
        for (text in listOf(
            "", "好呀", "这件衣服是什么颜色的？", "明天天气怎么样？",
            "这周过得好快啊", "今天有点累", "昨天去了图书馆", "什么是计划经济？",
            "Explain how a planet forms.", "这幅画里的云很漂亮",
            "你准备好了吗？", "好想去玩啊", "明天要下雨吗？", "以前想学吉他后来放弃了",
        )) {
            assertNull(text, stickyNoteDiscussion(text, emptyList()))
        }
    }

    @Test
    fun shortTasksNeedAStandaloneMention() {
        val notes = listOf(StickyNote(content = "寄件"))
        assertEquals(StickyNoteDiscussion.PLAN, stickyNoteDiscussion("寄件。", notes))
        assertNull(stickyNoteDiscussion("怎么查看寄件人的地址？", notes))
    }

    @Test
    fun mentioningAnActiveTaskWorksWithoutReadingDeletedNotesOrWritingAnything() {
        val task = StickyNote(content = "归还图书。", locked = true)
        val text = "归还图书这件事还得商量一下"
        assertEquals(StickyNoteDiscussion.PLAN, stickyNoteDiscussion(text, listOf(task)))
        for (status in listOf(StickyNoteStatus.DONE, StickyNoteStatus.DELETED)) {
            assertNull(stickyNoteDiscussion(text, listOf(task.copy(status = status))))
        }
    }
}
