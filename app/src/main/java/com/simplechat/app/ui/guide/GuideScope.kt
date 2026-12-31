package com.simplechat.app.ui.guide

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.flow.first

internal enum class GuideTarget {
    Avatar, History, NewChat, More, Composer, Attach, ThinkingEntry, StatsEntry, Chat, Memory, CheckIn, Settings,
    SettingsSearch, SettingsModels, SettingsChat, SettingsStyle, SettingsBirthday, SettingsBackground, SettingsArchive,
    BirthdayPick, BirthdayPreview,
    QuickProvider, QuickTest, QuickSave, ApiProfile, ApiEndpoint, ApiAuth, ApiProtocol,
    KeyPolicy, KeyPool, ModelSearch, ModelVisibility, BalanceOverview, BalanceLedger,
    ServicesChat, ServicesImage, ServicesSpeech, ServicesSave, NetworkRoutes, McpTools,
    ContextLimit, ContextModel, ContextMode, PresetList, VoiceOffline, VoicePreview, FontSize, FontPreview,
    DataExport, DataArchive, DataDelete, AboutVersion, AboutProject, AboutLicense,
    GlobalPrompt, EditCard, ProfileName, ProfilePhoto, ProfileSave, AssistantInput,
    ChatPreferences, ChatPresets, ChatPrompt, Reasoning, ModelPicker, Usage, Summary,
    CanvasRatio, CanvasSticker, CanvasWatermark,
    RewardSource, RewardStyle, RewardSave, ZineSchedule, ZineStamp, ZineCover,
    MemoryPreference, MemoryAdd, MemorySegments, DailyProgress, DailyReminder, DailyReward,
    StudioComposer, StudioAttach, StudioRatio,
    BrainZones, BrainSearch, BrainHistory, ArchiveDrawer, ArchiveHeader, ArchiveCompress, JournalWeek,
    TripActions, TripBooks, TripBoard, TripTree, TripFinish, YiHuiChoices,
    StickerGrid, StickerGroups, StickerAdjust, NoteAdd, NoteTabs, NoteDue,
}

internal class GuideAnchor {
    val requester = BringIntoViewRequester()
    var bounds by mutableStateOf(Rect.Zero)
}

internal class GuideHost {
    val anchors = mutableStateMapOf<GuideTarget, GuideAnchor>()
    var owner by mutableStateOf<TourPlayback?>(null)
        private set

    // All contenders run on the main thread. Recheck after suspension in case another
    // window acquired the slot in the same frame. Our own dialog will then take focus.
    suspend fun acquire(player: TourPlayback, focused: () -> Boolean) {
        while (owner !== player) {
            snapshotFlow { owner == null && focused() }.first { it }
            if (owner == null && focused()) owner = player
        }
    }

    fun release(player: TourPlayback) {
        if (owner === player) owner = null
    }
}

internal val LocalGuideHost = staticCompositionLocalOf<GuideHost?> { null }
internal val LocalGuideReady = compositionLocalOf { false }
internal val LocalTabTourRequested = compositionLocalOf { false }
internal val LocalGuidePortrait = compositionLocalOf<GuidePose?> { null }

@Composable
internal fun GuideScope(ready: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalGuideHost provides remember { GuideHost() },
        LocalGuideReady provides ready,
        content = content,
    )
}

@Composable
internal fun GuidePortraitOverride(pose: GuidePose?, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalGuidePortrait provides (pose ?: LocalGuidePortrait.current), content = content)
}

internal fun Modifier.guideAnchor(target: GuideTarget): Modifier = composed {
    val host = LocalGuideHost.current ?: return@composed Modifier
    if (host.owner == null) return@composed Modifier
    val anchors = host.anchors
    val anchor = remember(target) { GuideAnchor() }
    DisposableEffect(anchors, target, anchor) {
        anchors[target] = anchor
        // During a transition the replacement may register before the old node leaves.
        onDispose { if (anchors[target] === anchor) anchors.remove(target) }
    }
    Modifier.bringIntoViewRequester(anchor.requester)
        .onGloballyPositioned { anchor.bounds = it.boundsInWindow() }
}
