package com.simplechat.app.media

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.chat.rememberAttachmentImageState
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.JournalImageViewer
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable

/**
 * 点开一张参考图：大图 + 它在描述里叫什么（图N）+ 引用 / 前移 / 后移 / 移除。
 *
 * [index] 由宿主持有 —— 前移 / 后移之后它跟着那张图走，弹窗不关。
 */
@Composable
internal fun ReferencePreviewDialog(
    images: List<Attachment>,
    index: Int,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onCite: () -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    val image = images.getOrNull(index)
    if (image == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val bitmap = rememberAttachmentImageState(image, 1080)
    val number = index + 1
    JournalImageViewer(
        title = stringResource(R.string.imagegen_reference_preview),
        subtitle = image.name,
        count = "$number/${images.size}",
        onDismiss = onDismiss,
        footer = {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReferenceViewerAction(
                    text = stringResource(R.string.imagegen_reference_cite, number),
                    emphasized = true,
                    enabled = enabled,
                    onClick = onCite,
                )
                ReferenceViewerAction(
                    text = stringResource(R.string.imagegen_reference_move_prev),
                    icon = AppIcons.ChevronLeft,
                    enabled = enabled && index > 0,
                    onClick = { onMove(-1) },
                )
                ReferenceViewerAction(
                    text = stringResource(R.string.imagegen_reference_move_next),
                    icon = AppIcons.ChevronRight,
                    enabled = enabled && index < images.lastIndex,
                    onClick = { onMove(1) },
                )
                ReferenceViewerAction(
                    text = stringResource(R.string.imagegen_reference_drop),
                    icon = AppIcons.Trash,
                    destructive = true,
                    enabled = enabled,
                    onClick = onRemove,
                )
            }
        },
    ) {
        Picture(bitmap, stringResource(R.string.imagegen_reference_label, number))
    }
}

@Composable
private fun ReferenceViewerAction(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    emphasized: Boolean = false,
    destructive: Boolean = false,
) {
    val ink = LocalContentColor.current
    val foreground = when {
        !enabled -> ink.copy(alpha = 0.5f)
        destructive -> Color(0xFFFFB3A5)
        else -> ink
    }
    val background = when {
        destructive && enabled -> Color(0xFF492C27)
        emphasized -> ink.copy(alpha = 0.15f)
        else -> ink.copy(alpha = 0.07f)
    }
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .crayonPressable(
                shape = SketchShapes.Chip,
                background = background,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.dp,
                borderColor = foreground.copy(alpha = if (enabled) 0.7f else 0.32f),
                enabled = enabled,
            )
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = foreground, modifier = Modifier.size(16.dp))
        }
        Text(text, style = MaterialTheme.typography.labelMedium, color = foreground)
    }
}
