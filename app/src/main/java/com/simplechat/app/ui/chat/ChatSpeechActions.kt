package com.simplechat.app.ui.chat

import com.simplechat.app.chat.withoutAssistantCitations
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.media.CloudSpeechOutputController
import com.simplechat.app.media.MaxSpeechNotes
import com.simplechat.app.media.SpeechNoteStore
import com.simplechat.app.media.isSpeechEligible
import com.simplechat.app.ui.common.ReadAloudEnabled

internal fun recentSpeechReplies(messages: List<UiMessage>): Set<String> =
    messages.asReversed().asSequence().filter { it.role == MessageRole.ASSISTANT }
        .take(MaxSpeechNotes).map { it.id }.toSet()

@Composable
internal fun rememberSpeechNoteIds(
    vm: ChatViewModel,
    speaker: CloudSpeechOutputController,
    store: SpeechNoteStore,
): Set<String> {
    val all by store.notes.collectAsStateWithLifecycle()
    val conversation = vm.currentConversationId.takeUnless { vm.switching }
    val recent by remember(vm) { derivedStateOf { recentSpeechReplies(vm.messages) } }
    // 切换会话时 ID 先变，消息稍后才替换。只用已加载的路径淘汰本会话的旧断点。
    LaunchedEffect(conversation, recent) {
        if (conversation != null) store.retainRecent(conversation, recent)
    }
    LaunchedEffect(all, speaker.paused) {
        if (speaker.paused && store.notes.value.none { it.messageId == speaker.speakingId }) speaker.stop()
    }
    return remember(all, conversation, recent) {
        all.filter { it.conversationId == conversation && it.messageId in recent }.mapTo(mutableSetOf()) { it.messageId }
    }
}

internal class ChatSpeechActions(
    private val vm: ChatViewModel,
    private val speaker: CloudSpeechOutputController,
    private val store: SpeechNoteStore,
) {
    fun toggle(message: UiMessage) {
        if (!ReadAloudEnabled || vm.switching) return
        if (speaker.speakingId == message.id && !speaker.paused) {
            val conversation = vm.currentConversationId
            if (conversation != null && message.id in recentSpeechReplies(vm.messages) && isSpeechEligible(message.createdAt)) {
                store.save(conversation, message.id, speaker.pauseForNote(), message.createdAt)
            } else {
                speaker.stop()
                store.remove(message.id)
            }
        } else {
            play(message, noteOnly = false)
        }
    }

    fun resume(message: UiMessage) = play(message, noteOnly = true)

    private fun play(message: UiMessage, noteOnly: Boolean) {
        if (!ReadAloudEnabled || vm.switching) return
        store.prune()
        val note = store.notes.value.firstOrNull {
            it.conversationId == vm.currentConversationId && it.messageId == message.id
        }?.takeIf { message.id in recentSpeechReplies(vm.messages) && isSpeechEligible(message.createdAt) }
        if (noteOnly && (note == null || (speaker.speakingId == message.id && !speaker.paused))) return
        val text = message.withoutAssistantCitations(message.visibleStickerText())
        val settings = vm.speechSettingsFor(message)
        if (note != null) {
            speaker.resumeFrom(message.id, text, message.createdAt, settings, note.cursor) {
                store.consume(note)
            }
        } else {
            forget(message)
            speaker.toggle(message.id, text, message.createdAt, settings)
        }
    }

    fun forget(message: UiMessage) {
        if (speaker.speakingId == message.id && speaker.paused) speaker.stop()
        store.remove(message.id)
    }

    fun regenerate(message: UiMessage) {
        if (!ReadAloudEnabled || vm.switching) return
        forget(message)
        speaker.regenerate(
            message.id, message.withoutAssistantCitations(message.visibleStickerText()),
            message.createdAt, vm.speechSettingsFor(message),
        )
    }
}
