package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.abs

internal enum class ReadingBookmarkMode {
    FULL, COMPACT, MINI, HIDDEN;

    val abovePill get() = this == FULL || this == COMPACT
    val heightDp get() = ReadingBookmarkPawHeightDp +
        if (this == FULL) ReadingBookmarkFullTextHeightDp else ReadingBookmarkCompactStemHeightDp

    fun fits(space: ReadingBookmarkMode) = when (this) {
        FULL -> space == FULL
        COMPACT -> space.abovePill
        MINI -> space != HIDDEN
        HIDDEN -> false
    }
}

internal enum class ReadingBookmarkPhase { IDLE, GRABBING, HOLDING, RELEASING, RETRACTING }

internal const val ReadingBookmarkStripWidthDp = 23f
internal const val ReadingBookmarkPawWidthDp = 37f
internal const val ReadingBookmarkPawHeightDp = 32f
internal const val ReadingBookmarkFullTextHeightDp = 62f
internal const val ReadingBookmarkCompactStemHeightDp = 15f
internal const val ReadingBookmarkFullRequiredClearanceDp = 98f
internal const val ReadingBookmarkCompactRequiredClearanceDp = 50f
internal const val ReadingBookmarkMinHostWidthDp = 320f
// 纸条外缘位于输入框圆角内，收口和投影完全藏在纸面下。
internal val ReadingBookmarkPillEndInset = 19.dp
internal val ReadingBookmarkPillOverlap = 16.dp
internal const val ReadingBookmarkMinHostEdgeMarginDp = 4f
internal const val ReadingBookmarkHitWidthDp = 44f
internal const val ReadingBookmarkMaxFontScale = 1.15f
internal val ReadingBookmarkGripTug = 2.4.dp
internal val ReadingBookmarkRiseMargin = 3.dp

internal const val ReadingBookmarkGrabMs = 180
internal const val ReadingBookmarkMinHoldMs = 160L
internal const val ReadingBookmarkReleaseMs = 180
internal const val ReadingBookmarkReleasePauseMs = 70L
internal const val ReadingBookmarkRetractMs = 220

/** 面板、气泡和顶栏限制取交集，退让时仍可从输入栏恢复。 */
internal fun resolveReadingBookmarkMode(
    space: ReadingBookmarkMode,
    focusReading: Boolean,
    hasTailSpeechNote: Boolean,
    lowestUserClearanceDp: Float?,
    hasVariants: Boolean = false,
    streaming: Boolean = false,
): ReadingBookmarkMode {
    if (!space.abovePill) return space
    if (hasVariants || focusReading && (hasTailSpeechNote || streaming)) return ReadingBookmarkMode.MINI
    if (lowestUserClearanceDp != null) {
        if (lowestUserClearanceDp < ReadingBookmarkCompactRequiredClearanceDp) return ReadingBookmarkMode.MINI
        if (lowestUserClearanceDp < ReadingBookmarkFullRequiredClearanceDp) return ReadingBookmarkMode.COMPACT
    }
    if (focusReading || hasTailSpeechNote) return ReadingBookmarkMode.COMPACT
    return space
}

/** 输入框上方有横幅、附件或联想条时，竖签需要让位。 */
internal fun isStatsChipUnobstructed(
    composerTopInRoot: Float,
    statsChipTopInRoot: Float,
    tolerancePx: Float,
): Boolean {
    if (composerTopInRoot.isNaN() || statsChipTopInRoot.isNaN()) return false
    return abs(statsChipTopInRoot - composerTopInRoot) <= tolerancePx
}

/** 以真实边界限制偏移量，并给两侧爪尖留出空间。 */
internal fun computeReadingBookmarkStripCenterX(
    chipLeftPx: Float,
    chipRightPx: Float,
    hostWidthPx: Float,
    rightBiasPx: Float,
    minChipEdgeInsetPx: Float,
    halfPawWidthPx: Float,
    minHostEdgeMarginPx: Float,
): Float {
    val chipCenter = (chipLeftPx + chipRightPx) / 2f
    val chipMin = (chipLeftPx + minChipEdgeInsetPx).coerceAtMost(chipCenter)
    val chipMax = (chipRightPx - minChipEdgeInsetPx).coerceAtLeast(chipCenter)
    val biased = (chipCenter + rightBiasPx).coerceIn(chipMin, chipMax)
    val hostMin = halfPawWidthPx + minHostEdgeMarginPx
    val hostMax = (hostWidthPx - halfPawWidthPx - minHostEdgeMarginPx).coerceAtLeast(hostMin)
    return biased.coerceIn(hostMin, hostMax)
}

/** 狼爪从输入框背后弹出，握住后还原阅读位置，松手再收回。 */
@Composable
internal fun ReadingPositionBookmark(
    mode: ReadingBookmarkMode,
    onResume: () -> Unit,
    onHitBoundsPositioned: (LayoutCoordinates) -> Unit,
    onHitBoundsCleared: () -> Unit,
    interactive: Boolean,
    gripProvider: () -> Float,
    retractProvider: () -> Float,
) {
    val density = LocalDensity.current
    val dark = LocalIsDarkTheme.current
    val colors = LocalChatColors.current
    val motionEnabled = rememberMotionEnabled()

    val abovePillDp = mode.heightDp.dp
    val pawHeightPx = with(density) { ReadingBookmarkPawHeightDp.dp.toPx() }
    val abovePillPx = with(density) { abovePillDp.roundToPx().toFloat() }
    val overlapPx = with(density) { ReadingBookmarkPillOverlap.roundToPx().toFloat() }

    // 弹出动效：从输入栏后轻弹升起，系统关闭动画时直接就位
    val reveal = remember { Animatable(if (motionEnabled) 0f else 1f) }
    LaunchedEffect(motionEnabled) {
        if (!motionEnabled) {
            reveal.snapTo(1f)
        } else {
            reveal.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.83f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
    }

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressNudgeDp by animateDpAsState(
        targetValue = if (pressed && interactive && motionEnabled) 2.dp else 0.dp,
        animationSpec = tween(90),
        label = "readingBookmarkPress",
    )

    val textColor = MaterialTheme.colorScheme.onSurface
    val shortLabel = stringResource(R.string.chat_resume_reading_short)
    val fullA11yLabel = stringResource(R.string.chat_resume_reading)
    val verticalCjk = remember(shortLabel) { shouldStackVertically(shortLabel) }

    DisposableEffect(Unit) {
        onDispose { onHitBoundsCleared() }
    }

    Box(Modifier.clipToBounds().padding(top = ReadingBookmarkRiseMargin)) {
        fun slidePx() = (1f - reveal.value + retractProvider()) * abovePillPx +
            with(density) { gripProvider() * ReadingBookmarkGripTug.toPx() + pressNudgeDp.toPx() }
        fun opacity() = (reveal.value * 2.4f).coerceIn(0f, 1f) *
            ((1f - retractProvider()) / 0.35f).coerceIn(0f, 1f)

        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = slidePx()
                    alpha = opacity()
                }
                .drawReadingBookmarkPaw(
                    mode = mode,
                    dark = dark,
                    pawHeightPx = pawHeightPx,
                    drawnStripBottomFromCollarPx = abovePillPx - pawHeightPx + overlapPx,
                    strokeColor = colors.crayonLine,
                    textColor = textColor,
                    shadowColor = colors.hardShadow,
                    pressedProvider = { pressed && interactive },
                    pressNudgeDpProvider = { pressNudgeDp.value },
                    gripProvider = gripProvider,
                ),
        )

        // 只有纸条延伸到输入框背后，文字和点击区止于输入框上沿。
        val cappedDensity = Density(
            density = density.density,
            fontScale = density.fontScale.coerceAtMost(ReadingBookmarkMaxFontScale),
        )
        CompositionLocalProvider(LocalDensity provides cappedDensity) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .width(ReadingBookmarkHitWidthDp.dp)
                    .height(abovePillDp)
                    .onGloballyPositioned(onHitBoundsPositioned)
                    .semantics { contentDescription = fullA11yLabel }
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = interactive,
                        role = Role.Button,
                        onClickLabel = fullA11yLabel,
                        onClick = onResume,
                    )
                    .clipToBounds()
                    .graphicsLayer {
                        translationY = slidePx()
                        alpha = opacity()
                    },
                contentAlignment = Alignment.TopCenter,
            ) {
                if (mode == ReadingBookmarkMode.FULL) {
                    Box(
                        modifier = Modifier
                            .padding(top = ReadingBookmarkPawHeightDp.dp)
                            .width(ReadingBookmarkStripWidthDp.dp)
                            .height(ReadingBookmarkFullTextHeightDp.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (verticalCjk) {
                            // 一次排版，避免逐字累加字体留白。预留握爪下沉距离，末字不会贴住小签。
                            Text(
                                text = remember(shortLabel) { shortLabel.toCharArray().joinToString("\n") },
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 12.sp,
                                    lineHeight = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = textColor,
                                textAlign = TextAlign.Center,
                                softWrap = false,
                                modifier = Modifier.offset(y = -ReadingBookmarkGripTug).clearAndSetSemantics {},
                            )
                        } else {
                            Text(
                                text = shortLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.3.sp,
                                ),
                                color = textColor,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip,
                                modifier = Modifier
                                    .wrapContentWidth(unbounded = true)
                                    .graphicsLayer { rotationZ = -90f },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun shouldStackVertically(label: String): Boolean =
    label.isNotEmpty() && label.length <= 5 && label.none { it in 'A'..'Z' || it in 'a'..'z' }
