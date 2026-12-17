package com.simplechat.app.ui.guide

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.chat.BookmarkAttachMode
import com.simplechat.app.ui.chat.BookmarkRibbonTab
import com.simplechat.app.ui.chat.BookmarkSide
import com.simplechat.app.ui.chat.TextBookmarkAction
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun BookmarkTourDemo() {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    var highlighted by remember { mutableStateOf<TextBookmarkAction?>(null) }
    var replay by remember { mutableIntStateOf(0) }
    val restart: () -> Unit = {
        highlighted = null
        replay++
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 8.dp).widthIn(max = 138.dp).fillMaxWidth().clipToBounds()) {
            TextBookmarkAction.entries.forEachIndexed { index, item ->
                val action = item.action(context) { highlighted = item }
                val progress = remember(motion, replay) { Animatable(if (motion) 0f else 1f) }
                LaunchedEffect(progress) {
                    // 教学时放慢纸条之间的间隔，方便逐个辨认图标。
                    if (motion) progress.animateTo(1f, tween(320, delayMillis = index * 120))
                }
                BookmarkRibbonTab(
                    action = action, index = index, side = BookmarkSide.RIGHT,
                    mode = BookmarkAttachMode.TUCKED_OUTSIDE, seed = 7 + index * 17,
                    motionEnabled = motion, verticalAbove = true, onClick = action.onClick,
                    modifier = Modifier.weight(1f).height(56.dp).semantics { selected = highlighted == item }.graphicsLayer {
                        translationY = size.height * (1f - progress.value)
                        alpha = (progress.value * 2.5f).coerceAtMost(1f)
                    },
                )
            }
        }
        Text(
            stringResource(R.string.tour_hold_sample),
            Modifier.widthIn(min = 154.dp).heightIn(min = 48.dp)
                .background(colors.aiBubble, SketchShapes.AiBubble).crayonBorder(SketchShapes.AiBubble)
                .combinedClickable(role = Role.Button, onClick = restart, onLongClick = restart)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
        )
        TextBookmarkAction.entries.forEach { item ->
            val description = when (item) {
                TextBookmarkAction.CLIP -> R.string.tour_hold_clip
                TextBookmarkAction.REMEMBER -> R.string.tour_hold_remember
                TextBookmarkAction.DRAW -> R.string.tour_hold_draw
            }
            val active = highlighted == item
            val label = stringResource(item.shortLabel)
            val explanation = stringResource(description)
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                    selected = active
                    if (active) liveRegion = LiveRegionMode.Polite
                }.background(
                    if (active) colors.sayText.copy(alpha = 0.14f) else Color.Transparent,
                    RoundedCornerShape(10.dp),
                )
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(item.icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.sayText)
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(label) }
                        append("  ")
                        append(explanation)
                    },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Text(
            stringResource(R.string.tour_hold_tip), Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
