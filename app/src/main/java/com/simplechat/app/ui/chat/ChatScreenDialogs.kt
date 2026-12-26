package com.simplechat.app.ui.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.memory.MemoryReminderScheduler
import com.simplechat.app.memory.VoiceMemoryExtractor
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AssistantProfile
import kotlinx.coroutines.launch

internal class ChatReviewState {
    var noteProposalsDialogOpen by mutableStateOf(false)
    var reviewingChatSuggestions by mutableStateOf(false)
}

internal class ChatReviews(
    val state: ChatReviewState,
    val chatSuggestions: List<VoiceMemoryExtractor.Candidate>,
    val noteProposals: List<PendingNoteProposal>,
    val confirmNotes: (List<PendingNoteProposal>) -> Unit,
)

@Composable
internal fun rememberChatReviews(vm: ChatViewModel, state: ChatReviewState): ChatReviews {
    val chatSuggestions = vm.pendingMemorySuggestions
    LaunchedEffect(chatSuggestions.isEmpty()) {
        if (chatSuggestions.isEmpty()) state.reviewingChatSuggestions = false
    }
    val noteProposals = vm.pendingNoteProposals
    LaunchedEffect(noteProposals.isEmpty()) {
        if (noteProposals.isEmpty()) state.noteProposalsDialogOpen = false
    }

    val notifications = rememberStickyNoteNotificationPermission()
    val scope = rememberCoroutineScope()
    return ChatReviews(state, chatSuggestions, noteProposals) { selected ->
        state.noteProposalsDialogOpen = false
        vm.confirmStickyNoteProposals(selected) {
            scope.launch { notifications.promptIfNeeded() }
        }
    }
}

@Composable
internal fun ChatAssistantDialogs(
    vm: ChatViewModel,
    assistant: AssistantProfile,
    panels: ChatPanels,
    messageCount: Int,
) {
    if (panels.assistantCardOpen) {
        com.simplechat.app.ui.common.AssistantCardSheet(
            profile = assistant,
            tags = emptyList(),
            rows = buildList {
                add(stringResource(R.string.assistant_card_model) to vm.settings.model.displayName)
                add(
                    stringResource(R.string.assistant_card_messages) to
                        stringResource(R.string.assistant_card_messages_value, messageCount),
                )
                if (vm.supportsWebSearch) {
                    add(
                        stringResource(R.string.web_search) to
                            stringResource(if (vm.webSearch) R.string.web_search_on else R.string.web_search_off),
                    )
                }
            },
            onEditProfile = {
                panels.assistantCardOpen = false
                panels.assistantEditOpen = true
            },
            onDismiss = { panels.assistantCardOpen = false },
            immersiveRoleplay = vm.immersiveRoleplay,
            immersiveTargetKey = vm.immersiveTargetKey,
            switching = vm.switching,
            onEnableImmersiveRoleplay = vm::enableImmersiveRoleplay,
        )
    }
    if (panels.assistantEditOpen) {
        com.simplechat.app.ui.common.AssistantProfileSheet(onDismiss = { panels.assistantEditOpen = false })
    }
}

@Composable
internal fun ChatMessageDialogs(
    vm: ChatViewModel,
    appContainer: AppContainer,
    targets: ChatMessageTargets,
    scroll: ChatScrollState,
    reviews: ChatReviews,
    onOpenMemory: () -> Unit,
) {
    val context = LocalContext.current

    targets.rewriteModelTarget?.let { target ->
        ModelRewriteSheet(
            originalModelId = target.model,
            originalProfileId = remember(target.id) { appContainer.branchLabelStore.replyProfile(target.id) },
            modelGroups = vm.modelGroups,
            activeProfileId = vm.activeProfileId,
            activeModelId = vm.settings.model.id,
            onPick = { profileId, model ->
                scroll.detached = false
                vm.regenerateWithModel(target, profileId, model)
            },
            onDismiss = { targets.rewriteModelTarget = null },
        )
    }

    targets.referenceTarget?.let { source ->
        val title = if (source.kind == "memory") {
            val base = stringResource(R.string.reference_memory)
            if (source.title.isNotBlank()) "$base · ${source.title}" else base
        } else source.title
        AppConfirmDialog(
            title = title,
            message = source.preview,
            confirmText = stringResource(if (source.conversationId.isBlank()) R.string.action_close else R.string.reference_open_conversation),
            onDismiss = { targets.referenceTarget = null },
            onConfirm = {
                targets.referenceTarget = null
                if (source.conversationId.isNotBlank()) {
                    val messageId = when {
                        source.kind == "conversation" -> source.id.takeIf { it.isNotBlank() }
                        else -> source.sourceMessageId.takeIf { it.isNotBlank() }
                    }
                    vm.openConversation(source.conversationId, messageId)
                }
            },
        )
    }

    targets.mutationTarget?.let { mutation ->
        val liveState = resolveMemoryMutationLiveState(
            mutation = mutation,
            liveMemoryUndoOperations = vm.liveMemoryUndoOperations,
            liveMemoryIds = vm.liveMemoryIds,
            undoneOperationIds = vm.memoryMutationUndoneIds,
        )
        MemoryMutationDetailDialog(
            mutation = mutation,
            liveState = liveState,
            notificationsEnabled = MemoryReminderScheduler.canNotify(context),
            onUndo = {
                targets.mutationTarget = null
                vm.undoMemoryMutation(mutation)
            },
            onOpenMemory = {
                targets.mutationTarget = null
                onOpenMemory()
            },
            onDismiss = { targets.mutationTarget = null },
        )
    }

    val voiceSuggestions = vm.voiceMemorySuggestions
    if (voiceSuggestions.isNotEmpty()) {
        MemorySuggestionsDialog(
            title = stringResource(R.string.memory_voice_suggest_title),
            hint = stringResource(R.string.memory_voice_suggest_hint),
            candidates = voiceSuggestions,
            onDismiss = { vm.dismissVoiceMemorySuggestions(voiceSuggestions) },
            onSave = { vm.saveVoiceMemorySuggestions(it, voiceSuggestions) },
        )
    } else if (reviews.state.reviewingChatSuggestions && reviews.chatSuggestions.isNotEmpty()) {
        MemorySuggestionsDialog(
            title = stringResource(R.string.memory_suggest_dialog_title),
            hint = stringResource(R.string.memory_suggest_dialog_hint),
            candidates = reviews.chatSuggestions,
            onDismiss = { reviews.state.reviewingChatSuggestions = false },
            onDismissAll = {
                reviews.state.reviewingChatSuggestions = false
                vm.dismissAllPendingMemorySuggestions(reviews.chatSuggestions)
            },
            onDismissOne = vm::dismissPendingMemorySuggestion,
            onSave = { selected ->
                reviews.state.reviewingChatSuggestions = false
                vm.savePendingMemorySuggestions(selected)
            },
        )
    }

    if (reviews.state.noteProposalsDialogOpen && reviews.noteProposals.isNotEmpty()) {
        StickyNoteProposalsDialog(
            proposals = reviews.noteProposals,
            notes = vm.stickyNotes,
            onDismiss = { reviews.state.noteProposalsDialogOpen = false },
            onConfirm = reviews.confirmNotes,
            onDismissOne = vm::dismissStickyNoteProposal,
            onDismissAll = {
                reviews.state.noteProposalsDialogOpen = false
                vm.dismissAllStickyNoteProposals(reviews.noteProposals)
            },
        )
    }
}

@Composable
internal fun ChatDeleteConfirmation(
    vm: ChatViewModel,
    targets: ChatMessageTargets,
    scroll: ChatScrollState,
    listState: LazyListState,
) {
    targets.deleteTarget?.let { target ->
        AppConfirmDialog(
            title = stringResource(R.string.msg_delete_title),
            message = stringResource(R.string.msg_delete_body),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { targets.deleteTarget = null },
            onConfirm = {
                targets.deleteTarget = null
                // 删除同样重建路径：顶替它的那条会落在同一个位置上，锚住它
                scroll.anchorOnPathChange(vm, listState, target)
                vm.deleteMessage(target)
            },
        )
    }
}
