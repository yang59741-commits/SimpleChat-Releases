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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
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
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/** 狼爪书签展示形态：完整带字 / 空间不足带 `↑` 短签 / 彻底退让隐藏（退回输入栏内联小签）。 */
internal enum class ReadingBookmarkMode { FULL, COMPACT, HIDDEN }

internal enum class ReadingBookmarkPhase { IDLE, GRABBING, HOLDING, RELEASING, RETRACTING }

internal const val ReadingBookmarkStripWidthDp = 23f
internal const val ReadingBookmarkPawWidthDp = 37f
internal const val ReadingBookmarkPawHeightDp = 32f
internal const val ReadingBookmarkFullTextHeightDp = 62f
internal const val ReadingBookmarkCompactStemHeightDp = 15f
internal const val ReadingBookmarkFullAboveChipDp = ReadingBookmarkPawHeightDp + ReadingBookmarkFullTextHeightDp
internal const val ReadingBookmarkCompactAboveChipDp = ReadingBookmarkPawHeightDp + ReadingBookmarkCompactStemHeightDp
internal const val ReadingBookmarkFullRequiredClearanceDp = 98f
internal const val ReadingBookmarkCompactRequiredClearanceDp = 50f
internal const val ReadingBookmarkMinHostWidthDp = 320f
internal const val ReadingBookmarkRightBiasDp = 8f
internal const val ReadingBookmarkMinChipEdgeInsetDp = 13f
internal const val ReadingBookmarkMinHostEdgeMarginDp = 4f
internal const val ReadingBookmarkPillGapDp = 8f
internal const val ReadingBookmarkPillTuckDp = 6f
internal const val ReadingBookmarkHitWidthDp = 44f
internal const val ReadingBookmarkMaxFontScale = 1.15f
private val ReadingBookmarkGripTug = 2.4.dp

internal const val ReadingBookmarkGrabMs = 180
internal const val ReadingBookmarkMinHoldMs = 160L
internal const val ReadingBookmarkReleaseMs = 180
internal const val ReadingBookmarkReleasePauseMs = 70L
internal const val ReadingBookmarkRetractMs = 220

/**
 * 纯几何/状态裁决：根据屏幕宽度、顶栏净空、专注阅读、末条朗读音符、多版本切换、流式状态
 * 及下方最近用户气泡的垂直净空，决定书签采用完整竖排、带 `↑` 短签还是退让隐藏。
 */
internal fun resolveReadingBookmarkMode(
    hostWidthDp: Float,
    focusReading: Boolean,
    hasTailSpeechNote: Boolean,
    lowestUserClearanceDp: Float?,
    headerClearanceDp: Float? = null,
    hasVariants: Boolean = false,
    streaming: Boolean = false,
    fullRequiredDp: Float = ReadingBookmarkFullRequiredClearanceDp,
    compactRequiredDp: Float = ReadingBookmarkCompactRequiredClearanceDp,
    minHostWidthDp: Float = ReadingBookmarkMinHostWidthDp,
): ReadingBookmarkMode {
    if (hostWidthDp < minHostWidthDp) return ReadingBookmarkMode.HIDDEN
    if (hasVariants) return ReadingBookmarkMode.HIDDEN
    if (focusReading && (hasTailSpeechNote || streaming)) return ReadingBookmarkMode.HIDDEN
    val tightClearance = listOfNotNull(lowestUserClearanceDp, headerClearanceDp).minOrNull()
    if (tightClearance != null) {
        if (tightClearance < compactRequiredDp) return ReadingBookmarkMode.HIDDEN
        if (tightClearance < fullRequiredDp) return ReadingBookmarkMode.COMPACT
    }
    if (focusReading || hasTailSpeechNote) return ReadingBookmarkMode.COMPACT
    return ReadingBookmarkMode.FULL
}

/**
 * 当且仅当 `24%` 小签紧贴 `ChatComposerArea` 顶部时（上方没有横幅、待发附件、斜杠条或展开面板），
 * 书签才适合穿过小签背后向上探出；否则自动暂隐，避免戳穿横幅卡片。
 */
internal fun isStatsChipUnobstructed(
    composerTopInRoot: Float,
    statsChipTopInRoot: Float,
    tolerancePx: Float,
): Boolean {
    if (composerTopInRoot.isNaN() || statsChipTopInRoot.isNaN()) return false
    return abs(statsChipTopInRoot - composerTopInRoot) <= tolerancePx
}

/**
 * 相对 `24%` 小签中心略向外侧偏移（LTR 右偏 / RTL 左偏），使 23dp 纸条整体落在 88% AI 气泡外侧，
 * 37dp 狼爪距正文留出充足余量；同时保证纸条稳稳留在小签背后、狼爪绝不裁出屏幕边缘。
 */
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

/**
 * 暖银灰一体狼爪书签：从输入胶囊上沿伸出、穿过 `24%` 小签背后向上探出；
 * 点击后狼爪四趾错峰向掌心蜷握住用户的手直至还原到上次阅读位置，到位后松开并向下收回输入栏。
 * 点击热区严格截停在 `24%` 小签上沿，不抢小签点击，不拦截右侧消息索引左滑手势。
 */
@Composable
internal fun BoxScope.ReadingPositionBookmark(
    mode: ReadingBookmarkMode,
    statsChipRectInHost: Rect,
    hostWidthPx: Int,
    onResume: () -> Unit,
    onHitBoundsPositioned: (LayoutCoordinates) -> Unit,
    onHitBoundsCleared: () -> Unit,
    interactive: Boolean = true,
    gripProvider: () -> Float = { 0f },
    retractProvider: () -> Float = { 0f },
) {
    if (mode == ReadingBookmarkMode.HIDDEN) return
    if (statsChipRectInHost.isEmpty || hostWidthPx <= 0) return

    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val dark = LocalIsDarkTheme.current
    val colors = LocalChatColors.current
    val motionEnabled = rememberMotionEnabled()

    val aboveChipDp = if (mode == ReadingBookmarkMode.FULL) {
        ReadingBookmarkFullAboveChipDp.dp
    } else {
        ReadingBookmarkCompactAboveChipDp.dp
    }
    val pawHeightPx = with(density) { ReadingBookmarkPawHeightDp.dp.toPx() }
    val aboveChipPx = with(density) { aboveChipDp.toPx() }
    val chipHeightPx = statsChipRectInHost.height
    val gapAndTuckPx = with(density) { (ReadingBookmarkPillGapDp + ReadingBookmarkPillTuckDp).dp.toPx() }
    val clipBelowChipPx = with(density) { (ReadingBookmarkPillGapDp + 2f).dp.toPx() }
    // 从小签上沿算起：向上留出完整狼爪+字条，向下延伸穿过小签并藏进输入胶囊上沿
    val totalClipHeightPx = (aboveChipPx + chipHeightPx + clipBelowChipPx).roundToInt().coerceAtLeast(1)
    val drawnStripBottomFromCollarPx = (aboveChipPx - pawHeightPx) + chipHeightPx + gapAndTuckPx

    val hitWidthPx = with(density) { ReadingBookmarkHitWidthDp.dp.toPx() }
    val canvasWidthDp = (ReadingBookmarkPawWidthDp + 10f).dp
    val canvasWidthPx = with(density) { canvasWidthDp.toPx() }
    val slotWidthPx = maxOf(hitWidthPx, canvasWidthPx).roundToInt().coerceAtLeast(1)

    val outerBiasSign = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
    val stripCenterX = computeReadingBookmarkStripCenterX(
        chipLeftPx = statsChipRectInHost.left,
        chipRightPx = statsChipRectInHost.right,
        hostWidthPx = hostWidthPx.toFloat(),
        rightBiasPx = with(density) { ReadingBookmarkRightBiasDp.dp.toPx() } * outerBiasSign,
        minChipEdgeInsetPx = with(density) { ReadingBookmarkMinChipEdgeInsetDp.dp.toPx() },
        halfPawWidthPx = with(density) { (ReadingBookmarkPawWidthDp / 2f).dp.toPx() },
        minHostEdgeMarginPx = with(density) { ReadingBookmarkMinHostEdgeMarginDp.dp.toPx() },
    )
    val slotLeftPx = (stripCenterX - slotWidthPx / 2f).roundToInt()
    // 爪尖正好画到顶边。只给裁剪框留出描边和轻微回弹的余量，点击区仍贴着小签。
    val riseMargin = 3.dp
    val slotTopPx = statsChipRectInHost.top.roundToInt() - aboveChipPx.roundToInt() -
        with(density) { riseMargin.roundToPx() }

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

    // 使用物理左上角坐标系（AbsoluteAlignment + absoluteOffset），在 LTR 与 RTL 下都能精准贴齐物理像素小签
    Box(
        modifier = Modifier
            .align(AbsoluteAlignment.TopLeft)
            .absoluteOffset { IntOffset(slotLeftPx, slotTopPx) }
            .width(with(density) { slotWidthPx.toDp() })
            .clipToBounds()
            .padding(top = riseMargin)
            .height(with(density) { totalClipHeightPx.toDp() }),
    ) {
        val enterTravelPx = aboveChipPx + chipHeightPx * 0.4f
        val retractTravelPx = aboveChipPx + chipHeightPx + clipBelowChipPx
        val graphicsModifier = Modifier.graphicsLayer {
            val retract = retractProvider().coerceIn(0f, 1f)
            val grip = gripProvider().coerceIn(0f, 1f)
            val enterSlide = (1f - reveal.value) * enterTravelPx
            val retractSlide = retract * retractTravelPx
            // 握住手时轻微下沉 2.4dp，带出“牵着你往下走”的贴手质感
            val gripTug = grip * ReadingBookmarkGripTug.toPx()
            translationY = enterSlide + retractSlide + gripTug + pressNudgeDp.toPx()
            val enterAlpha = (reveal.value * 2.4f).coerceIn(0f, 1f)
            val retractAlpha = (1f - (retract - 0.65f).coerceAtLeast(0f) / 0.35f).coerceIn(0f, 1f)
            alpha = enterAlpha * retractAlpha
        }

        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .then(graphicsModifier)
                .drawReadingBookmarkPaw(
                    mode = mode,
                    dark = dark,
                    pawHeightPx = pawHeightPx,
                    drawnStripBottomFromCollarPx = drawnStripBottomFromCollarPx,
                    strokeColor = colors.crayonLine,
                    textColor = textColor,
                    shadowColor = colors.hardShadow,
                    pressedProvider = { pressed && interactive },
                    pressNudgeDpProvider = { pressNudgeDp.value },
                    gripProvider = gripProvider,
                ),
        )

        // 文字层 + 点击热区：严格只覆盖 24% 小签上沿以上的区域，绝不吞掉 24% 小签点击
        val cappedDensity = Density(
            density = density.density,
            fontScale = density.fontScale.coerceAtMost(ReadingBookmarkMaxFontScale),
        )
        CompositionLocalProvider(LocalDensity provides cappedDensity) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .width(ReadingBookmarkHitWidthDp.dp)
                    .height(aboveChipDp)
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
                    .then(graphicsModifier),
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
