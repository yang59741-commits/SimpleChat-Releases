package com.simplechat.app.system

import com.simplechat.app.ui.chat.ReplyClaim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundChatTasksTest {
    @Test
    fun stoppedReplyCannotUpdateOrFinishItsContinuationOnTheSameMessage() {
        val tasks = BackgroundChatTasks()
        val original = ReplyClaim("chat", "message")
        val continuation = ReplyClaim("chat", "message")
        val task = ActiveChatTask("chat", "", ChatStreamPhase.PREPARING, startedAtMs = 1L)
        var stopped = false
        tasks.start(original, task) { error("Stopped the old reply") }
        assertTrue(tasks.stop("chat"))
        tasks.start(continuation, task) { stopped = true }

        assertFalse(tasks.update(original) { it.copy(phase = ChatStreamPhase.THINKING) })
        assertFalse(tasks.finish(original))
        assertEquals(task, tasks.tasks.single())
        tasks.stopHandlers.single().invoke()
        assertTrue(stopped)

        assertTrue(tasks.update(continuation) { it.copy(phase = ChatStreamPhase.RESPONDING) })
        assertEquals(ChatStreamPhase.RESPONDING, tasks.tasks.single().phase)
        assertTrue(tasks.finish(continuation))
        assertTrue(tasks.tasks.isEmpty())
    }
}
