package com.simplechat.app.ui.chat

import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationReplyLifecycleTest {

    private val conversation = "conv-1"

    private fun streamingAssistant(id: String, content: String = ""): UiMessage =
        UiMessage(id = id, role = MessageRole.ASSISTANT, content = content, status = MessageStatus.STREAMING)

    @Test
    fun `settled reply unlocks controls and provides terminal content while its database write is pending`() = runBlocking {
        withTimeout(5_000) {
            val registry = ReplyRegistry()
            val initial = streamingAssistant("reply-1")
            val messages = mutableStateListOf(initial)
            val reply = ConversationReply(initial, listOf(initial))
            val claim = registry.claim(conversation, initial.id)
            registry.begin(claim, reply)
            assertTrue(registry.isStreaming(conversation))
            assertSame(reply.pathAtSend, registry.statsPath(conversation, messages))
            assertFalse(canSelectChatModel(registry.isStreaming(conversation), false, false, false))

            val terminal = initial.copy(status = MessageStatus.STOPPED, content = "已显示的半段回答")
            registry.settle(claim, conversation, messages) { terminal }
            val finishWrite = CompletableDeferred<Unit>()
            reply.job = launch(start = CoroutineStart.UNDISPATCHED) {
                registry.writeIfOwned(claim) { finishWrite.await() }
                registry.release(claim)
            }
            try {
                assertFalse(registry.isStreaming(conversation))
                assertTrue(canSelectChatModel(registry.isStreaming(conversation), false, false, false))
                assertSame(messages, registry.statsPath(conversation, messages))
                assertEquals(terminal, messages.single())
                assertEquals(terminal, registry.pendingReplies(conversation)[initial.id]?.message)

                // A different message can start while the first one's Room write is pending.
                val next = streamingAssistant("reply-2")
                messages += next
                val nextClaim = registry.claim(conversation, next.id)
                registry.begin(nextClaim, ConversationReply(next, messages.toList()))
                assertEquals(terminal, registry.pendingReplies(conversation)[initial.id]?.message)
                assertTrue(registry.owns(claim))
                finishWrite.complete(Unit)
                reply.job?.join()
                assertFalse(initial.id in registry.pendingReplies(conversation))
                assertTrue(registry.isStreaming(conversation))
                registry.release(nextClaim)
            } finally {
                finishWrite.complete(Unit)
            }
        }
    }

    @Test
    fun `a continued message waits for an in-flight write and permanently rejects the older writer`() = runBlocking {
        withTimeout(5_000) {
            val registry = ReplyRegistry()
            val initial = streamingAssistant("same-id", "第一段")
            val messages = mutableStateListOf(initial)
            val first = registry.claim(conversation, initial.id)
            registry.begin(first, ConversationReply(initial, listOf(initial)))
            registry.settle(first, conversation, messages) { it.copy(status = MessageStatus.STOPPED) }

            val writes = mutableListOf<String>()
            val finishOldWrite = CompletableDeferred<Unit>()
            val oldWrite = async(start = CoroutineStart.UNDISPATCHED) {
                registry.writeIfOwned(first) {
                    writes += "old-entered"
                    finishOldWrite.await()
                    writes += "old-finished"
                }
            }
            val second = registry.claim(conversation, initial.id)
            val reset = async(start = CoroutineStart.UNDISPATCHED) {
                registry.writeIfOwned(second) { writes += "new-reset" }
            }

            try {
                assertFalse(registry.owns(first))
                assertFalse(reset.isCompleted)
                assertEquals(listOf("old-entered"), writes)
            } finally {
                finishOldWrite.complete(Unit)
            }
            assertTrue(oldWrite.await())
            assertTrue(reset.await())
            assertEquals(listOf("old-entered", "old-finished", "new-reset"), writes)

            val resumed = initial.copy(content = "续写中")
            messages[0] = resumed
            registry.updateMessage(first, conversation, messages) { it.copy(content = "过期覆盖") }
            assertEquals(resumed, messages.single())
            registry.begin(second, ConversationReply(resumed, messages.toList()))
            assertTrue(registry.isStreaming(conversation))
            val terminal = resumed.copy(status = MessageStatus.DONE, content = "完整续写")
            registry.settle(second, conversation, messages) { terminal }
            assertTrue(registry.writeIfOwned(second) { writes += "new-final" })
            registry.release(second)

            suspend fun assertOldWriteRejected() {
                assertFalse(registry.owns(first))
                assertFalse(registry.writeIfOwned(first) { writes += "old-overwrite" })
                registry.settle(first, conversation, messages) { it.copy(status = MessageStatus.STOPPED, content = "过期覆盖") }
                assertEquals(terminal, messages.first())
            }

            assertOldWriteRejected()
            val next = streamingAssistant("another-id")
            messages += next
            val third = registry.claim(conversation, next.id)
            registry.begin(third, ConversationReply(next, messages.toList()))
            assertOldWriteRejected()
            registry.release(first)
            assertEquals(listOf("old-entered", "old-finished", "new-reset", "new-final"), writes)
            assertEquals(next, messages.last())
            assertTrue(registry.isStreaming(conversation))
            registry.release(third)
        }
    }

    @Test
    fun `watchdog finalizes the stopped snapshot while a different message is streaming`() = runBlocking {
        checkWatchdogHandoff(reuseMessageId = false)
    }

    @Test
    fun `watchdog skips the stopped snapshot after a continuation claims the same ID`() = runBlocking {
        checkWatchdogHandoff(reuseMessageId = true)
    }

    private suspend fun checkWatchdogHandoff(reuseMessageId: Boolean) = withTimeout(5_000) {
        val writeLock = Mutex()
        val registry = ReplyRegistry(writeLock)
        val initial = streamingAssistant("reply-hung", "半截回答")
        val messages = mutableStateListOf(initial)
        val claim = registry.claim(conversation, initial.id)
        val reply = ConversationReply(initial, listOf(initial)).apply { imageToolId = "image-1" }
        registry.begin(claim, reply)
        val finishHungJob = CompletableDeferred<Unit>()
        reply.job = launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { finishHungJob.await() }
        }
        val stopped = initial.copy(status = MessageStatus.STOPPED)
        val next = streamingAssistant(if (reuseMessageId) initial.id else "reply-2", "新的回答")
        val finalized = mutableListOf<UiMessage>()
        val stoppedImages = mutableListOf<String>()
        try {
            coroutineScope {
                writeLock.withLock {
                    assertTrue(registry.stop(
                        conversationId = conversation,
                        currentConversationId = conversation,
                        messages = messages,
                        scope = this,
                        graceMs = 0L,
                        onStopImage = { stoppedImages += it },
                        onHungFinalize = { finalized += it },
                    ))
                    assertFalse(registry.isStreaming(conversation))
                    assertEquals(stopped, messages.single())
                    assertEquals(listOf("image-1"), stoppedImages)
                    val nextClaim = registry.claim(conversation, next.id)
                    if (reuseMessageId) messages[0] = next else messages += next
                    registry.begin(nextClaim, ConversationReply(next, messages.toList()))
                    assertTrue(finalized.isEmpty())
                }
            }
            assertEquals(if (reuseMessageId) emptyList() else listOf(stopped), finalized)
            assertEquals(setOf(next.id), registry.pendingReplies(conversation).keys)
            assertEquals(next, messages.last())
            assertTrue(registry.isStreaming(conversation))
        } finally {
            finishHungJob.complete(Unit)
            reply.job?.join()
        }
    }

    @Test
    fun `watchdog saves the final buffered text and freezes it until persistence returns`() = runBlocking {
        withTimeout(5_000) {
            val writeLock = Mutex()
            val registry = ReplyRegistry(writeLock)
            val initial = streamingAssistant("reply-buffered", "已显示")
            val messages = mutableStateListOf(initial)
            val claim = registry.claim(conversation, initial.id)
            val reply = ConversationReply(initial, listOf(initial))
            registry.begin(claim, reply)

            val flushBufferedText = CompletableDeferred<Unit>()
            val saveStarted = CompletableDeferred<UiMessage>()
            val finishSave = CompletableDeferred<Unit>()
            val expected = initial.copy(content = "已显示及最后一段", status = MessageStatus.STOPPED)
            reply.job = launch(start = CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) {
                    flushBufferedText.await()
                    registry.updateMessage(claim, conversation, messages) { it.copy(content = expected.content) }
                }
            }

            coroutineScope {
                try {
                    writeLock.withLock {
                        assertTrue(registry.stop(
                            conversation, conversation, messages, this,
                            graceMs = 5_000L,
                            onHungFinalize = { snapshot ->
                                saveStarted.complete(snapshot)
                                finishSave.await()
                            },
                        ))
                        assertEquals(initial.content, messages.single().content)
                        flushBufferedText.complete(Unit)
                        reply.job?.join()
                        assertEquals(expected, reply.message)
                        assertFalse(saveStarted.isCompleted)
                    }

                    assertEquals(expected, saveStarted.await())
                    registry.updateMessage(claim, conversation, messages) { it.copy(content = "迟到覆盖") }
                    registry.release(claim)
                    assertEquals(expected, reply.message)
                    assertEquals(expected, messages.single())
                    assertEquals(expected, registry.pendingReplies(conversation)[initial.id]?.message)
                } finally {
                    flushBufferedText.complete(Unit)
                    finishSave.complete(Unit)
                }
            }

            assertFalse(registry.owns(claim))
            assertFalse(registry.writeIfOwned(claim) { error("Old reply wrote after stop") })
            assertTrue(registry.pendingReplies(conversation).isEmpty())
        }
    }

    @Test
    fun `stop cleans up a reply with no job`() = runBlocking {
        val registry = ReplyRegistry()
        val initial = streamingAssistant("dead")
        val messages = mutableStateListOf(initial)
        val claim = registry.claim(conversation, initial.id)
        registry.begin(claim, ConversationReply(initial, listOf(initial)))
        coroutineScope { assertTrue(registry.stop(conversation, conversation, messages, this)) }
        assertFalse(registry.isStreaming(conversation))
        assertTrue(registry.pendingReplies(conversation).isEmpty())
    }

    @Test
    fun `canSelectChatModel blocks while any lifecycle phase is active and unlocks when all clear`() {
        assertTrue(canSelectChatModel(isStreaming = false, compacting = false, submitting = false, selectingModel = false))
        assertFalse(canSelectChatModel(isStreaming = true, compacting = false, submitting = false, selectingModel = false))
        assertFalse(canSelectChatModel(isStreaming = false, compacting = true, submitting = false, selectingModel = false))
        assertFalse(canSelectChatModel(isStreaming = false, compacting = false, submitting = true, selectingModel = false))
        assertFalse(canSelectChatModel(isStreaming = false, compacting = false, submitting = false, selectingModel = true))
    }
}
