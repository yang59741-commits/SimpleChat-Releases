package com.simplechat.app.media

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.chat.MessageRole
import com.simplechat.app.ui.chat.copyToClipboard
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun ColumnScope.VoiceCallCaptions(
    controller: DoubaoVoiceCallController,
    transcriptVisible: MutableState<Boolean>,
) {
    var showTranscript by transcriptVisible
    val colors = LocalChatColors.current
    val status = controller.status
    val userCaption = controller.userLiveText.ifBlank {
        if (controller.assistantLiveText.isBlank() && controller.lastAssistantText.isBlank()) {
            controller.lastUserText
        } else {
            ""
        }
    }
    val assistantCaption = controller.assistantLiveText.ifBlank { controller.lastAssistantText }
    val emptyCaption = stringResource(R.string.voicechat_empty)
    val userPrefix = stringResource(R.string.voicechat_user_prefix)

    // ── 实时字幕区（demo `.sub`）：居中大字，长回复可在框内滚动 ──
    val captionScroll = rememberScrollState()
    val swipeThreshold = with(LocalDensity.current) { 48.dp.toPx() }
    val transcriptGesture = remember(swipeThreshold) {
        object : NestedScrollConnection {
            var pulled = 0f
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    pulled = if (available.y < 0) pulled - available.y else 0f
                    if (pulled >= swipeThreshold) {
                        pulled = 0f
                        showTranscript = true
                    }
                }
                return Offset.Zero
            }
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                pulled = 0f
                return Velocity.Zero
            }
        }
    }
    LaunchedEffect(captionScroll) {
        var wasAtBottom = true
        var previousMax = Int.MAX_VALUE
        androidx.compose.runtime.snapshotFlow {
            Triple(captionScroll.value, captionScroll.maxValue, captionScroll.isScrollInProgress)
        }.collect { (position, max, scrolling) ->
            if (max == Int.MAX_VALUE) return@collect
            if (max != previousMax && wasAtBottom && !scrolling && max < Int.MAX_VALUE) captionScroll.scrollTo(max)
            previousMax = max
            wasAtBottom = captionScroll.value >= max - 2
        }
    }
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.call_transcript)) { showTranscript = true }
            .nestedScroll(transcriptGesture)
            .padding(horizontal = 30.dp, vertical = 14.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .verticalScroll(captionScroll),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (userCaption.isNotEmpty()) {
                Text(
                    text = userPrefix + userCaption,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.5.sp, lineHeight = 23.sp),
                    color = colors.processText,
                    textAlign = TextAlign.Center,
                )
            }
            when {
                assistantCaption.isNotEmpty() -> Text(
                    text = assistantCaption,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 27.sp),
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )
                userCaption.isEmpty() -> {
                    val pulse = if (status == RealtimeCallStatus.CONNECTING) rememberPulse() else null
                    Text(
                        text = emptyCaption,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 27.sp),
                        color = colors.processText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.graphicsLayer { alpha = pulse?.value ?: 1f },
                    )
                }
            }
        }
    }
}

@Composable
internal fun VoiceCallPhotoPreview(controller: DoubaoVoiceCallController) {
    val colors = LocalChatColors.current
    // ── 「拍给 TA 看」缩略图与识别状态芯片 ────────────────────
    val sharedImg = controller.lastSharedImage
    val visionNotice = controller.visionNotice
    if (sharedImg != null || visionNotice != null) {
        val thumbBmp = remember(sharedImg?.data) {
            sharedImg?.data?.takeIf { it.isNotBlank() }?.let { b64 ->
                runCatching {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()
            }
        }
        Row(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 6.dp)
                .widthIn(max = 316.dp)
                .hardShadow(SketchShapes.Card, offsetX = 2.dp, offsetY = 3.dp)
                .background(colors.card, SketchShapes.Card)
                .crayonBorder(SketchShapes.Card, color = colors.softLine, width = SoftLineWidth, seed = 67)
                .padding(start = 10.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (thumbBmp != null) {
                Image(
                    bitmap = thumbBmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .border(1.dp, colors.outline, RoundedCornerShape(9.dp)),
                )
            }
            Text(
                text = visionNotice.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = if (controller.visionError) colors.dangerText else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (controller.visionBusy) {
                CircularProgressIndicator(modifier = Modifier.size(48.dp).padding(16.dp), strokeWidth = 2.dp)
            } else {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(role = Role.Button) { if (!controller.visionBusy) controller.clearVisionPreview() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = colors.processText,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun CallTranscriptSheet(controller: DoubaoVoiceCallController, assistant: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val user = stringResource(R.string.voicechat_user_prefix)
    val lines = controller.transcript
    com.simplechat.app.ui.common.CrayonSheet(onDismiss = onDismiss) {
        Text(stringResource(R.string.call_transcript), style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 450.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(lines.size, key = { i -> lines[i].role.name + "/" + lines[i].providerId }) { i ->
                val line = lines[i]
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (line.role == MessageRole.USER) user else assistant,
                            style = MaterialTheme.typography.labelMedium, color = LocalChatColors.current.processText)
                        Text(line.text, style = MaterialTheme.typography.bodyMedium)
                    }
                    androidx.compose.material3.TextButton(onClick = { copyToClipboard(context, line.text) }) {
                        Text(stringResource(R.string.action_copy))
                    }
                }
            }
            if (controller.userLiveText.isNotBlank()) item { Text(user + controller.userLiveText) }
            if (controller.assistantLiveText.isNotBlank()) item { Text(assistant + " · " + controller.assistantLiveText) }
            if (lines.isEmpty() && controller.userLiveText.isBlank() && controller.assistantLiveText.isBlank()) {
                item { Text(stringResource(R.string.call_transcript_empty), color = LocalChatColors.current.processText) }
            }
        }
    }
}
