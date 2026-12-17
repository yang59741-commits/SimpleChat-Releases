package com.simplechat.app.ui.chat

import com.simplechat.app.R
import com.simplechat.app.net.ReplyBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChatPortraitTest {
    private val active = UiMessage("assistant", MessageRole.ASSISTANT, "", status = MessageStatus.STREAMING)
    private val search = ReplyBlock.ToolUse("1", "search", "web", "search", queries = listOf("topic"))

    @Test fun liveToolsOnlyChangeTheActiveReply() {
        val searching = active.copy(timeline = listOf(search))
        assertEquals(PortraitActivity.Searching, portraitActivity(searching, false, false))
        assertEquals(PortraitActivity.Reading, portraitActivity(searching.copy(memoryToolStatus = "reading"), false, false))
        assertEquals(PortraitActivity.Reading, portraitActivity(active.copy(historyLookupStatus = "reading"), false, false))
        assertEquals(PortraitActivity.Idle, portraitActivity(searching.copy(status = MessageStatus.STOPPED), false, false))
        val answer = searching.copy(content = "done", reasoningDone = true, timeline = listOf(search, ReplyBlock.Text("done")))
        assertEquals(PortraitActivity.Idle, portraitActivity(answer, false, false))
    }

    @Test fun celebrateOnlySuccessfulCheckInsAndResumeTheOriginalPose() {
        assertEquals(PortraitActivity.Idle, portraitActivity(null, false, false))
        assertEquals(PortraitActivity.Thinking, portraitActivity(active, false, false))
        assertEquals(PortraitActivity.Happy, portraitActivity(active, true, true))
        assertEquals(PortraitActivity.Painting, portraitActivity(active, true, false))
        assertEquals(PortraitActivity.Sad, portraitActivity(active.copy(status = MessageStatus.ERROR), false, false))
    }

    @Test fun nonIdleActivitiesMapToDistinctDedicatedPortraitDrawables() {
        assertNull(portraitDrawableRes(PortraitActivity.Idle))
        val nonIdle = PortraitActivity.entries.filter { it != PortraitActivity.Idle }
        val drawables = nonIdle.map { activity ->
            val res = portraitDrawableRes(activity)
            assertNotNull("Missing portrait drawable for $activity", res)
            res!!
        }
        assertEquals(7, nonIdle.size)
        assertEquals(nonIdle.size, drawables.toSet().size)
        assertEquals(R.drawable.portrait_alie_wink, portraitDrawableRes(PortraitActivity.Wink))
        assertEquals(R.drawable.portrait_alie_thinking, portraitDrawableRes(PortraitActivity.Thinking))
        assertEquals(R.drawable.portrait_alie_reading, portraitDrawableRes(PortraitActivity.Reading))
        assertEquals(R.drawable.portrait_alie_searching, portraitDrawableRes(PortraitActivity.Searching))
        assertEquals(R.drawable.portrait_alie_painting, portraitDrawableRes(PortraitActivity.Painting))
        assertEquals(R.drawable.portrait_alie_happy, portraitDrawableRes(PortraitActivity.Happy))
        assertEquals(R.drawable.portrait_alie_sad, portraitDrawableRes(PortraitActivity.Sad))
    }
}
