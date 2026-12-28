package com.simplechat.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.R
import com.simplechat.app.settings.assistant.SettingsAssistantUiState
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.ui.adventure.AdventureBookshelfScreen
import com.simplechat.app.ui.adventure.AdventureScreen
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppTextInputDialog
import com.simplechat.app.ui.settings.QuickSetupScreen
import com.simplechat.app.ui.settings.SettingsAssistantSheet
import com.simplechat.app.zine.JournalScreen
import com.simplechat.app.zine.ZineGenerateScreen
import com.simplechat.app.zine.ZineMagazinePreview
import com.simplechat.app.zine.ZinePosterScreen
import com.simplechat.app.zine.ZineReaderScreen
import com.simplechat.app.zine.ZineSampleScreen
import com.simplechat.app.zine.ZineSettingsScreen
import com.simplechat.app.zine.journalForDate
import com.simplechat.app.zine.seenKey
import com.simplechat.app.zine.zineReaderEntrance

@Composable
internal fun RootNavigationState.ZineOverlays(
    pageTurn: Animatable<Float, AnimationVector1D>,
    coverReady: MutableState<Boolean>,
    onRequestWeek: (String) -> Unit,
) {
    var coverPreviewReady by coverReady
    // 每周手账周刊沉浸全屏页（阅读器 / 导出长图 / 装订进度 / 设置）
    when (val route = zineRoute) {
        is ZineRoute.Journal -> JournalScreen(
            day = java.time.LocalDate.parse(route.date),
            weekly = route.weekly,
            onBack = { zineRoute = null },
            onOpenShelf = this@ZineOverlays::showShelf,
            onOpenIssue = { openIssue(it) },
            onBind = { lastWeek -> openBinding(lastWeek) },
            onMemory = { id ->
                zineRoute = null
                switchTab(RootTab.MEMORY)
                focusMemoryId = id
                focusMemoryToken++
            },
            onChat = this@ZineOverlays::openJournalSource,
        )
        is ZineRoute.Sample -> ZineSampleScreen(
            onBack = { zineRoute = if (route.fromSettings) ZineRoute.Settings else null },
            onStart = { zineRoute = ZineRoute.Journal(java.time.LocalDate.now().toString(), true) },
        )
        ZineRoute.Setup -> QuickSetupScreen(
            onBack = { zineRoute = null },
            onAdvanced = { navigateToSettingRoute(AppSettingRoute.API, null) },
            onStart = {
                zineRoute = null
                switchTab(RootTab.CHAT)
            },
        )
        is ZineRoute.Reader -> Unit
        is ZineRoute.Poster -> ZinePosterScreen(
            issueId = route.issueId,
            onBack = { zineRoute = ZineRoute.Reader(route.issueId) },
        )
        is ZineRoute.Generate -> ZineGenerateScreen(
            initialLastWeek = route.lastWeek,
            onBack = { zineRoute = null },
            onOpenIssue = { openIssue(it) },
            onRequestGenerate = { week -> onRequestWeek(week.toString()) },
        )
        ZineRoute.Settings -> ZineSettingsScreen(
            onBack = { zineRoute = null },
            onOpenGenerate = openZineBinding,
            onOpenSample = { zineRoute = ZineRoute.Sample(fromSettings = true) },
        )
        null -> Unit
    }

    val reading = zineRoute as? ZineRoute.Reader
    val staged = if (coverPreviewReady) previewIssueId?.let { ZineRoute.Reader(it) } else null
    (reading ?: staged)?.let { route ->
        val preparing = reading == null
        key(route.issueId, route.initialPage) {
            if (!preparing) LaunchedEffect(route.issueId) {
                val publication = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    journalForDate(
                        java.time.LocalDate.now(), container.zineStore.read(), container.medicationStore.read(),
                    ).issue
                }
                if (publication?.id == route.issueId) {
                    journalPrefs.edit().putString("seen_issue", publication.seenKey()).apply()
                }
            }
            // 翻起的纸页下直接显示实际阅读器，翻完后保留同一份分页状态。
            val entrance = if (previewIssueId == route.issueId) {
                Modifier.zineReaderEntrance { pageTurn.value }
            } else Modifier
            Box(if (preparing) entrance.clearAndSetSemantics {} else entrance) {
                ZineReaderScreen(
                    issueId = route.issueId,
                    initialPage = route.initialPage,
                    openingFromPreview = previewIssueId == route.issueId,
                    preparing = preparing,
                    onOpenIssue = { id -> zineRoute = ZineRoute.Reader(id) },
                    onBack = { zineRoute = null },
                    onExportPoster = { id -> zineRoute = ZineRoute.Poster(id) },
                    onChat = this@ZineOverlays::openJournalSource,
                    onOpenMemory = { memoryId ->
                        zineRoute = null
                        switchTab(RootTab.MEMORY)
                        focusMemoryId = memoryId
                        focusMemoryToken++
                    },
                )
            }
        }
    }

    previewIssueId?.let { id ->
        ZineMagazinePreview(
            store = container.zineStore,
            issueId = id,
            origin = previewOrigin,
            pageTurn = pageTurn,
            onCoverSettled = { coverPreviewReady = true },
            onDismiss = { previewIssueId = null },
            onRead = { page -> zineRoute = ZineRoute.Reader(id, page) },
        )
    }

}

@Composable
internal fun RootNavigationState.AdventureOverlay(adventureDrafts: SaveableStateHolder) {
    when (val route = adventureRoute) {
        AdventureRoute.Bookshelf -> {
            val assistant = com.simplechat.app.ui.common.rememberAssistantProfile()
            val allConversations by historyViewModel.conversations.collectAsStateWithLifecycle()
            AdventureBookshelfScreen(
                adventure = chatViewModel.adventure,
                adventureStore = container.adventureStore,
                conversations = allConversations,
                companionName = assistant.name,
                onOpenAdventurePlay = { convId ->
                    if (adventureRoute == AdventureRoute.Bookshelf) adventureRoute = AdventureRoute.Play(convId)
                },
                onBack = this@AdventureOverlay::exitAdventureToChat,
            )
        }
        is AdventureRoute.Play -> {
            val assistant = com.simplechat.app.ui.common.rememberAssistantProfile()
            LaunchedEffect(route.conversationId) {
                // 仅进程恢复时路由才可能先于会话到达。
                if (chatViewModel.currentConversationId != route.conversationId) {
                    val row = container.chatRepository.findConversation(route.conversationId)
                    if (row?.adventureState in setOf("active", "ended", "returned")) {
                        chatViewModel.openConversation(route.conversationId, route.messageId)
                    } else {
                        adventureRoute = AdventureRoute.Bookshelf
                    }
                }
            }
            if (chatViewModel.currentConversationId == route.conversationId &&
                !chatViewModel.switching && chatViewModel.adventure.isAdventure
            ) {
                key(route.conversationId) {
                    AdventureScreen(
                        vm = chatViewModel,
                        settingsStore = container.settingsStore,
                        adventureStore = container.adventureStore,
                        assistant = assistant,
                        drafts = adventureDrafts,
                        initialMessageId = route.messageId,
                        onBackToShelf = { adventureRoute = AdventureRoute.Bookshelf },
                        onReturnedToDaily = {
                            if (adventureRoute == route) {
                                preAdventureConversationId = null
                                adventureRoute = null
                                switchTab(RootTab.CHAT, willOpenExplicitConversation = true)
                            }
                        },
                        onConversationChanged = { nextId ->
                            if (adventureRoute == route) adventureRoute = AdventureRoute.Play(nextId)
                        },
                    )
                }
            } else {
                BackHandler { adventureRoute = AdventureRoute.Bookshelf }
                androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
                    Box(contentAlignment = Alignment.Center) {
                        androidx.compose.material3.CircularProgressIndicator()
                    }
                }
            }
        }
        null -> Unit
    }
}

@Composable
internal fun RootNavigationState.RootDialogs(
    assistantState: SettingsAssistantUiState,
    weekState: MutableState<String?>,
) {
    val resources = LocalResources.current
    var requestedWeek by weekState
    if (settingsAssistantOpen) {
        SettingsAssistantSheet(
            onRecipe = { recipe, label -> assistantController.offerRecipe(recipe, label) },
            state = assistantState,
            onSend = { text ->
                assistantController.sendMessage(text, currentAssistantContext)
            },
            onStop = { assistantController.stopStreaming() },
            onClear = { assistantController.clearConversation() },
            onDismiss = this@RootDialogs::closeSettingsAssistant,
            onLocalSearchChange = { assistantController.updateLocalSearch(it) },
            onApplyProposal = { proposal, selectedIds ->
                assistantController.applyProposal(proposal.id, selectedIds)
            },
            onDismissProposal = { proposalId ->
                assistantController.dismissProposal(proposalId)
            },
            onUndoProposal = { proposalId, _ ->
                assistantController.undoProposal(proposalId)
            },
            onNavigate = this@RootDialogs::navigateToSettingRoute,
            onRollbackConnectivity = {
                assistantController.undoLastConnectivityChange()
                chatViewModel.showTransientNotice(
                    resources.getString(R.string.settings_assistant_rollback_done),
                )
            },
            onDismissPrefilledError = { assistantController.dismissPrefilledError() },
            containsCredential = { assistantController.containsCredential(it) },
        )
    }

    renameTarget?.let { target ->
        AppTextInputDialog(
            title = stringResource(R.string.hist_rename_title),
            initial = target.title,
            onDismiss = { renameTarget = null },
            onConfirm = { value ->
                historyViewModel.rename(target.id, value)
                renameTarget = null
            },
        )
    }

    requestedWeek?.let { week ->
        AppConfirmDialog(
            title = stringResource(R.string.zine_generate_confirm_title),
            message = stringResource(R.string.zine_generate_confirm_message) +
                "\n\n" + stringResource(R.string.zine_sticky_manual_notice),
            confirmText = stringResource(R.string.zine_generate_confirm_start),
            icon = AppIcons.Info,
            onDismiss = { requestedWeek = null },
            onConfirm = {
                requestedWeek = null
                if (!container.zineGenerator.progress.value.isRunning) {
                    container.zineGenerator.generate(java.time.LocalDate.parse(week))
                }
            },
        )
    }

    fun deleteHistory(ids: List<String>) {
        historyViewModel.delete(ids) { committedIds ->
            committedIds.forEach(chatViewModel::stopConversation)
            if (chatViewModel.currentConversationId in committedIds) chatViewModel.newConversation()
        }
    }
    deleteTarget?.let { target ->
        AppConfirmDialog(
            title = stringResource(R.string.hist_delete_title),
            message = stringResource(R.string.hist_delete_body),
            confirmText = stringResource(R.string.hist_delete_confirm),
            destructive = true,
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteHistory(listOf(target.id))
                deleteTarget = null
            },
        )
    }

    if (confirmBatchDelete) {
        val count = historyViewModel.selectedIds.size
        AppConfirmDialog(
            title = stringResource(R.string.hist_delete_selected_title, count),
            message = stringResource(R.string.hist_delete_selected_body),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { confirmBatchDelete = false },
            onConfirm = {
                deleteHistory(historyViewModel.selectedIds.toList())
                confirmBatchDelete = false
            },
        )
    }
}
