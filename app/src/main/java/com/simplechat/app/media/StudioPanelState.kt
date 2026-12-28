package com.simplechat.app.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.simplechat.app.data.Attachment

internal const val StudioPrefsName = "image_studio_prefs"
internal const val PrefKeyWatermark = "watermark"
internal const val PrefKeyPersonalInspiration = "personal_inspiration"

internal class ViewerSaveNotice(val text: String, val error: Boolean)

internal class StudioPanelState(
    historyOpen: MutableState<Boolean>,
    vaultOpen: MutableState<Boolean>,
) {
    var showHistory by historyOpen
    var showVaultSheet by vaultOpen
    var batchDeleting by mutableStateOf(emptyList<ImageGeneration>())
    var deleting by mutableStateOf<ImageGeneration?>(null)
    var canvasPanelOpen by mutableStateOf(false)
    var watermarkHighlight by mutableIntStateOf(0)
    var revealRequestId by mutableStateOf<String?>(null)
    var refocusPrompt by mutableIntStateOf(0)
    var notice by mutableStateOf("")
    var noticeError by mutableStateOf(false)
    var noticeTransient by mutableStateOf(false)
    var noticeToken by mutableIntStateOf(0)
    var saving by mutableStateOf<Attachment?>(null)
    var viewing by mutableStateOf<Pair<List<Attachment>, Attachment>?>(null)
    var markupTarget by mutableStateOf<Pair<ImageGeneration?, Attachment>?>(null)
    var stickerTarget by mutableStateOf<Pair<Attachment, String>?>(null)
    var zineTarget by mutableStateOf<Pair<Attachment, String>?>(null)
    var vaultSaveTarget by mutableStateOf<Pair<Attachment, String>?>(null)
    var previewIndex by mutableStateOf<Int?>(null)
    var picking by mutableStateOf(false)
    var preparing by mutableStateOf(false)
    var referenceMenu by mutableStateOf(false)
    val attached = mutableStateListOf<String>()

    fun tell(text: String, error: Boolean = false, transient: Boolean = false) {
        notice = text
        noticeError = error
        noticeTransient = transient
        noticeToken++
    }
}

@Composable
internal fun rememberStudioPanelState(): StudioPanelState {
    val historyOpen = rememberSaveable { mutableStateOf(false) }
    val vaultOpen = rememberSaveable { mutableStateOf(false) }
    return remember { StudioPanelState(historyOpen, vaultOpen) }
}

internal class StudioTimeline(
    val history: List<ImageGeneration>,
    val visibleHistory: List<ImageGeneration>,
    val groups: List<StudioTurnGroup>,
    val selection: StudioSelection,
    val historyReady: Boolean,
    val loading: Boolean,
    val activeRequest: ImageGeneration?,
    val activeGroupIndex: Int,
)

internal class StudioPanelCallbacks(
    val onImageGenerated: (Attachment) -> Unit,
    val onClose: () -> Unit,
    val onGenerateRequest: (MediaPanelGeneratePayload, () -> Unit) -> Unit,
    val onNewConversation: () -> Unit,
    val onOpenConversation: (String) -> Unit,
    val onRetryRequest: ((ImageGeneration, () -> Unit, (String) -> Unit) -> Unit)?,
    val onContinueVariant: ((ImageGeneration, (String?) -> Unit) -> Unit)?,
    val isChatVersion: (ImageGeneration) -> Boolean,
)
