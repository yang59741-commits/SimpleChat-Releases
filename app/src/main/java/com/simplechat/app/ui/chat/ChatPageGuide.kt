package com.simplechat.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.notes.StickyNoteReminderEvents
import com.simplechat.app.ui.guide.LocalGuideHost
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter

@Composable
internal fun ChatPageGuide(chapter: TourChapter, ready: Boolean) {
    val host = LocalGuideHost.current ?: return
    var eligible by remember(chapter) { mutableStateOf(ready && host.owner == null) }
    if (!eligible) return
    val app = LocalContext.current.applicationContext as App
    val images by app.container.imageGenerationController.state.collectAsStateWithLifecycle()
    val reminders by StickyNoteReminderEvents.pending.collectAsStateWithLifecycle()
    val idle = ready && reminders.isEmpty() && images.pendingRequests.isEmpty() &&
        images.records.none { it.status == ImageGenerationStatus.RUNNING }
    // 通知或任务中断后等下次打开，避免在用户已开始编辑时补弹。
    if (!idle) SideEffect { eligible = false }
    PageGuide(chapter, ready = idle)
}
