package com.simplechat.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.system.ExternalShareParser
import com.simplechat.app.system.PreparedExternalShare
import com.simplechat.app.system.ShareOrigin
import com.simplechat.app.system.ShareQuickAction
import kotlinx.coroutines.flow.first

internal class ChatShareState {
    var activeShareSheet by mutableStateOf<PreparedExternalShare?>(null)
    var submittingShareId by mutableStateOf<String?>(null)
}

private fun applyShareToComposer(
    vm: ChatViewModel,
    draft: ChatScreenDraft,
    share: PreparedExternalShare,
    startNewChat: Boolean,
) {
    if (startNewChat) {
        vm.insertSharedContentIntoNewChat(share.text, share.attachments)
    } else {
        vm.insertSharedContent(draft.composer, share.text, share.attachments)
    }
    if (share.notes.isNotEmpty()) {
        draft.attachError = share.notes.joinToString("\n")
    }
}

@Composable
internal fun ChatIncomingShareEffect(
    vm: ChatViewModel,
    draft: ChatScreenDraft,
    controls: ChatInteractions,
    shareState: ChatShareState,
    incomingShare: PreparedExternalShare?,
    onIncomingShareConsumed: () -> Unit,
    mediaPanelOpen: Boolean,
    onMediaPanelOpenChange: (Boolean) -> Unit,
) {
    val composer = draft.composer

    LaunchedEffect(incomingShare?.id, composer) {
        val share = incomingShare ?: return@LaunchedEffect
        snapshotFlow { composer.loaded }.first { it }
        controls.dismissBookmark(immediate = true)
        controls.sidebar.dismiss()
        controls.panels.close()
        if (mediaPanelOpen) onMediaPanelOpenChange(false)
        if (share.isEmpty) {
            draft.attachError = share.notes.firstOrNull() ?: Res.get(R.string.attach_read_failed)
        } else if (share.origin == ShareOrigin.SHARE &&
            vm.currentConversationId == null &&
            vm.messages.isEmpty() &&
            composer.input.value.isEmpty() &&
            composer.editing.value == null &&
            composer.pending.value.isEmpty()
        ) {
            applyShareToComposer(vm, draft, share, startNewChat = false)
        } else {
            shareState.activeShareSheet = share
        }
        onIncomingShareConsumed()
    }
}

@Composable
internal fun ChatShareDialog(
    vm: ChatViewModel,
    draft: ChatScreenDraft,
    controls: ChatInteractions,
    shareState: ChatShareState,
    shareError: MutableState<String?>,
    checkIn: ChatCheckInState,
    scroll: ChatScrollState,
    messageCount: Int,
) {
    val composer = draft.composer

    fun quickAskShare(share: PreparedExternalShare, action: ShareQuickAction, startNewChat: Boolean) {
        val prefix = when (action) {
            ShareQuickAction.EXPLAIN -> Res.get(R.string.share_prompt_explain)
            ShareQuickAction.TRANSLATE -> Res.get(R.string.share_prompt_translate)
            ShareQuickAction.SUMMARIZE -> Res.get(R.string.share_prompt_summarize)
        }
        val prompt = ExternalShareParser.buildQuickPrompt(action, share.text, prefix)
        if (share.notes.isNotEmpty()) {
            draft.attachError = share.notes.joinToString("\n")
        }
        controls.dismissBookmark()
        controls.sidebar.dismiss()
        controls.panels.close()
        if (vm.shouldHoldForMedication()) {
            applyShareToComposer(vm, draft, share.copy(text = prompt), startNewChat)
            checkIn.medicationGateOpen = true
            shareState.activeShareSheet = null
            return
        }
        if (shareState.submittingShareId == share.id) return
        shareState.submittingShareId = share.id
        shareError.value = null
        vm.sendFromShare(
            prompt = prompt,
            attachments = share.attachments,
            startNewChat = startNewChat,
            onStored = {
                if (shareState.submittingShareId == share.id) shareState.submittingShareId = null
                if (shareState.activeShareSheet?.id == share.id) shareState.activeShareSheet = null
            },
            onFailure = { error ->
                if (shareState.submittingShareId == share.id) shareState.submittingShareId = null
                if (shareState.activeShareSheet?.id == share.id) shareError.value = error
            },
        )
    }

    shareState.activeShareSheet?.let { share ->
        val canAppend = !vm.isStreaming && (
            vm.currentConversationId != null ||
                messageCount > 0 ||
                splitDraft(composer.input.value).first.isNotBlank() ||
                composer.pending.value.isNotEmpty()
            )
        val defaultNew = messageCount > 0 || vm.isStreaming || share.origin == ShareOrigin.PROCESS_TEXT
        IncomingShareSheet(
            share = share,
            canAppendToCurrent = canAppend,
            defaultToNewChat = defaultNew,
            submitting = shareState.submittingShareId == share.id,
            submitError = shareError.value,
            onInsert = { startNew ->
                shareState.activeShareSheet = null
                applyShareToComposer(vm, draft, share, startNewChat = startNew)
            },
            onQuickAsk = { action, startNew ->
                scroll.detached = false
                quickAskShare(share, action, startNewChat = startNew)
            },
            onDismiss = { shareState.activeShareSheet = null },
        )
    }
}
