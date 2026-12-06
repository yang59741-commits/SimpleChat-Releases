package com.simplechat.app.ui.common

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

/** demo `.img` 的 `border-radius: 14px 16px 13px 17px`。 */
val ImageTileShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

/**
 * demo `.img.wait`：生图等待中的方块 —— 卡片底上一根根蜡笔排线循环画出来（[CrayonHatch]），
 * 底部一条渐隐的说明：阶段字「构图中 → 上色中 → 细化中」（0 / 6 / 15 秒切换，新字从下面浮上来）
 * + 「已等待 N 秒」。
 *
 * [startedAt] 是请求创建的时间戳（毫秒），计时从它算起，滚出屏幕再回来不会重数。
 * 尺寸由调用方给（方块，有界），所以这里可以放心裁切。
 */
@Composable
fun CrayonImageWaiting(
    startedAt: Long,
    modifier: Modifier = Modifier,
    sketchNote: String? = null,
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    val customNote = sketchNote?.trim().orEmpty()
    val captionScrim = remember(colors.card) {
        Brush.verticalGradient(listOf(Color.Transparent, colors.card.copy(alpha = 0.95f)))
    }
    Box(
        modifier = modifier
            .clip(ImageTileShape)
            .background(colors.card)
            .crayonBorder(ImageTileShape, colors.crayonLine.copy(alpha = 0.5f), width = 1.5.dp, seed = 23),
    ) {
        CrayonHatch(Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(captionScrim)
                .padding(start = 12.dp, end = 12.dp, top = 20.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (customNote.isNotEmpty()) {
                Text(
                    text = customNote,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                ImageWaitingElapsedText(startedAt = startedAt, color = colors.processText)
            } else {
                ImageWaitingStageAndElapsed(
                    startedAt = startedAt,
                    motion = motion,
                    elapsedColor = colors.processText,
                )
            }
        }
    }
}

@Composable
private fun ImageWaitingStageAndElapsed(
    startedAt: Long,
    motion: Boolean,
    elapsedColor: Color,
) {
    val seconds = rememberElapsedSeconds(tickMs = 1000L, startedAt = startedAt)
    val stage = when {
        seconds < 6 -> R.string.imagegen_stage_compose
        seconds < 15 -> R.string.imagegen_stage_color
        else -> R.string.imagegen_stage_refine
    }
    val rise = with(LocalDensity.current) { 6.dp.roundToPx() }
    AnimatedContent(
        targetState = stage,
        transitionSpec = {
            if (motion) {
                (fadeIn(tween(350)) + slideInVertically(tween(350)) { rise }) togetherWith ExitTransition.None
            } else {
                EnterTransition.None togetherWith ExitTransition.None
            }
        },
        label = "imageStage",
    ) { res ->
        Text(
            text = stringResource(res),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
    Text(
        text = stringResource(R.string.imagegen_waited, seconds),
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"),
        color = elapsedColor,
    )
}

@Composable
private fun ImageWaitingElapsedText(startedAt: Long, color: Color) {
    val seconds = rememberElapsedSeconds(tickMs = 1000L, startedAt = startedAt)
    Text(
        text = stringResource(R.string.imagegen_waited, seconds),
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"),
        color = color,
    )
}

/**
 * demo `.img.fail`：没画出来 —— 一张揉过又摊开的纸（米色底 + 几道折痕），
 * 中间淡淡的图片图标、一句原因和「重新生成」。[play] 时皱一下弹出来（[crumpleIn]）。
 */
@Composable
fun CrumpledTile(
    message: String,
    onRetry: (() -> Unit)?,
    play: Boolean,
    modifier: Modifier = Modifier,
) {
    val dark = LocalIsDarkTheme.current
    val colors = LocalChatColors.current
    val paper = if (dark) Color(0xFF3A332C) else Color(0xFFEFE6D5)
    val crease = if (dark) Color(0xFF5A5046) else Color(0xFFC9B89F)
    Box(
        modifier = modifier
            .crumpleIn(play)
            .clip(ImageTileShape)
            .background(paper)
            .paperCreases(crease)
            .crayonBorder(ImageTileShape, colors.crayonLine.copy(alpha = 0.4f), width = 1.5.dp, seed = 29),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = AppIcons.Image,
                contentDescription = null,
                tint = colors.processText.copy(alpha = 0.6f),
                modifier = Modifier.size(28.dp),
            )
            if (message.isNotBlank()) Text(
                text = message,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                color = colors.processText,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            if (onRetry != null) {
                CapsuleButton(text = stringResource(R.string.imagegen_retry_generate), onClick = onRetry)
            }
        }
    }
}
