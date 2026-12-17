package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteStatus
import com.simplechat.app.ui.common.rememberMotionEnabled

@Composable
internal fun CrossedStickyNoteContent(note: StickyNote, boardOpen: Boolean, onRestore: () -> Unit) {
    val motion = rememberMotionEnabled()
    val strike = remember(note) { Animatable(if (motion) 0f else 1f) }
    var layout by remember(note) { mutableStateOf<TextLayoutResult?>(null) }
    val ink = MaterialTheme.colorScheme.onSurface
    LaunchedEffect(strike, boardOpen, motion) {
        if (!motion) strike.snapTo(1f)
        else if (boardOpen && strike.value < 1f) strike.animateTo(1f, tween(550, easing = LinearEasing))
    }
    Text(
        text = note.content,
        style = MaterialTheme.typography.bodyMedium,
        color = ink,
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { layout = it },
        modifier = Modifier.drawWithContent {
            drawContent()
            val lines = layout ?: return@drawWithContent
            // 按实际换行位置逐行划去，短行只划过文字。
            for (i in 0 until lines.lineCount) {
                val fraction = (strike.value * lines.lineCount - i).coerceIn(0f, 1f)
                if (fraction == 0f) break
                val x = lines.getLineLeft(i)
                val y = (lines.getLineTop(i) + lines.getLineBottom(i)) / 2f
                val end = x + (lines.getLineRight(i) - x) * fraction
                if (end > x) drawLine(ink, Offset(x, y), Offset(end, y), 1.6.dp.toPx(), StrokeCap.Round)
            }
        },
    )
    val status = stringResource(
        if (note.status == StickyNoteStatus.DELETED) R.string.sticky_manage_deleted_by_model
        else R.string.sticky_proposal_status_done,
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = status,
            style = MaterialTheme.typography.labelMedium,
            color = ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).clearAndSetSemantics {},
        )
        Text(
            text = stringResource(R.string.sticky_manage_restore),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .semantics { stateDescription = status }
                .clickable(role = Role.Button, onClick = onRestore)
                .padding(8.dp),
        )
    }
}
