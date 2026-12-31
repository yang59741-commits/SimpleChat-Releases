package com.simplechat.app.memory

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.simplechat.app.R
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import com.simplechat.app.ui.theme.TabularNumbers
import kotlin.math.roundToInt

internal val BrainTopPadding = 12.dp
internal val BrainHeadroom = 18.dp
internal val LobeLift = 14.dp
private val HeroBottomPadding = 38.dp
private val MinBranchGap = 22.dp

private class StableDp(var value: Dp)

/** 小屏仍保留可读的拼图尺寸，只在半屏遮住拼图时滚动到所选区域。 */
internal fun MemoryZone.brainScrollOffset(brainHeight: Dp, visibleHeight: Dp): Dp {
    val center = BrainHeadroom + brainHeight * anchorY - LobeLift / 2
    val overflow = (BrainHeadroom + brainHeight - visibleHeight).coerceAtLeast(0.dp)
    return (center - visibleHeight / 2).coerceIn(0.dp, overflow)
}

/**
 * 2.5D storybook diorama for the memory library:
 * - First screen fold: full-size centered 6-lobe brain puzzle + bright fresh-green crayon action leaves
 *   (tidy & search) at lower-left + generous gap + living 3-leaf history branch.
 * - Below the fold (revealed by scrolling down): autumn ground leaves & sideways single-drawer archive box.
 */
@Composable
internal fun MemoryBrainMap(
    entries: List<MemoryEntry>,
    warehouseState: MemoryWarehouseState,
    selectedZone: MemoryZone?,
    sheetExpanded: Boolean,
    staleGoalCount: Int,
    compressingWarehouse: Boolean,
    capacityMessage: String?,
    history: List<MemoryUndoSnapshot>,
    canUndo: Boolean,
    onUndo: (MemoryUndoSnapshot) -> Unit,
    canConsolidate: Boolean,
    consolidating: Boolean,
    onConsolidate: () -> Unit,
    scrollState: ScrollState,
    onSelectZone: (MemoryZone) -> Unit,
    onClearSelection: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: MemoryArtwork = rememberMemoryArtwork(),
    showSearchLeaf: Boolean = false,
    searchOpen: Boolean = false,
    onOpenSearch: () -> Unit = {},
    foldHeightOverride: Dp? = null,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val motion = rememberMotionEnabled()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val counts = remember(entries, warehouseState) {
        MemoryZone.entries.associateWith { MemoryZone.countFor(it, entries, warehouseState) }
    }
    val warehouseCount = counts[MemoryZone.WAREHOUSE] ?: 0

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val availW = maxWidth.coerceAtMost(448.dp)
        val availH = foldHeightOverride ?: maxHeight
        val imeOpen = WindowInsets.ime.getBottom(density) > 0
        val stableAvailH = remember(availW) { StableDp(0.dp) }
        val effectiveAvailH = when {
            !searchOpen && !imeOpen -> availH
            stableAvailH.value > 0.dp -> stableAvailH.value
            else -> availH
        }
        if (!searchOpen && !imeOpen) {
            SideEffect { stableAvailH.value = availH }
        }

        val halfOpen = selectedZone != null && !sheetExpanded
        val timelineStageW = (availW - 6.dp).coerceAtLeast(0.dp)
        val timelineHeight = memoryTimelineHeight(history.size, timelineStageW)

        val heroPadding = BrainTopPadding + BrainHeadroom + HeroBottomPadding
        val availableBrainH = effectiveAvailH - heroPadding - timelineHeight - MinBranchGap - 12.dp
        val idleBrainW = minOf(
            (availW - 44.dp).coerceIn(248.dp, 356.dp),
            availableBrainH.coerceAtLeast(164.dp) * MemoryZone.BRAIN_ASPECT_RATIO,
        )
        val halfHeight = memoryZoneHalfHeight(availH)
        val visibleHeight = availH - halfHeight
        val halfBrainW = minOf(
            idleBrainW,
            (visibleHeight - BrainTopPadding - BrainHeadroom - 8.dp).coerceAtLeast(164.dp) * MemoryZone.BRAIN_ASPECT_RATIO,
        )
        val brainWidth = animateDpAsState(
            targetValue = if (halfOpen && selectedZone.isBrainLobe) halfBrainW else idleBrainW,
            animationSpec = if (motion) spring(dampingRatio = 0.78f, stiffness = 360f) else snap(),
            label = "brainWidth",
        )
        val freeHeight = effectiveAvailH - heroPadding - idleBrainW / MemoryZone.BRAIN_ASPECT_RATIO - timelineHeight
        val brainToBranchGap = (freeHeight * 0.45f).coerceIn(MinBranchGap, 72.dp)
        // 先补齐首屏，再留出一段卷动距离。落叶和抽屉一起从屏幕下方进入。
        val drawerRevealGap = (freeHeight - brainToBranchGap).coerceAtLeast(48.dp) + 112.dp
        val hintTop = freeHeight - brainToBranchGap - 24.dp

        var cabinetTopPx by remember { mutableIntStateOf(0) }
        var cabinetHeightPx by remember { mutableIntStateOf(0) }
        val target = with(density) {
            when {
                !halfOpen -> 0
                selectedZone == MemoryZone.WAREHOUSE ->
                    (cabinetTopPx - (visibleHeight.toPx() - cabinetHeightPx) * 0.5f).roundToInt().coerceAtLeast(0)
                else -> {
                    val lobeOffset = selectedZone.brainScrollOffset(
                        halfBrainW / MemoryZone.BRAIN_ASPECT_RATIO,
                        visibleHeight,
                    )
                    if (lobeOffset > 0.dp) (BrainTopPadding + lobeOffset).roundToPx() else 0
                }
            }
        }
        LaunchedEffect(selectedZone, sheetExpanded, target) {
            if (scrollState.value != target) {
                if (motion) scrollState.animateScrollTo(target) else scrollState.scrollTo(target)
            }
        }

        val groundWidth = availW.coerceAtMost(420.dp)
        val bottomPad = if (halfOpen) halfHeight + 12.dp else 28.dp
        val currentBrainW = brainWidth.value
        val currentBrainH = currentBrainW / MemoryZone.BRAIN_ASPECT_RATIO
        val brainTop = BrainTopPadding + BrainHeadroom
        val heroH = brainTop + currentBrainH + HeroBottomPadding
        val adventureCount = remember(entries) { entries.count { it.isAdventureMemory } }
        val ordinaryCount = entries.size - adventureCount
        val showTidyLeaf = selectedZone == null && ordinaryCount >= 2
        val showSearchLeafButton = showSearchLeaf && selectedZone == null && !searchOpen
        val treeLayout = computeMemoryTreeLayout(
            availWidth = availW,
            brainTop = brainTop,
            brainWidth = currentBrainW,
            brainHeight = currentBrainH,
            heroHeight = heroH,
            brainToBranchGap = brainToBranchGap,
            timelineHeight = timelineHeight,
            drawerRevealGap = drawerRevealGap,
            groundWidth = groundWidth,
            showTidyLeaf = showTidyLeaf,
            showSearchLeaf = showSearchLeafButton,
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .drawWithContent { if (artwork.ready) drawContent() }
                .clickable(interactionSource = null, indication = null, enabled = selectedZone != null, onClick = onClearSelection)
                // 保留整行滚动和空白点按，树干、树枝与抽屉共用居中的场景坐标。
                .wrapContentWidth(Alignment.CenterHorizontally)
                .width(availW),
        ) {
            MemoryTreeTrunk(
                artwork = artwork,
                layout = treeLayout,
                dark = dark,
                modifier = Modifier
                    .matchParentSize()
                    .zIndex(0f),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BrainHeroStage(
                    artwork = artwork,
                    brainWidth = currentBrainW,
                    heroHeight = heroH,
                    leafLayout = treeLayout.leaves,
                    counts = counts,
                    selectedZone = selectedZone,
                    staleGoalCount = staleGoalCount,
                    showTidyLeaf = showTidyLeaf,
                    canConsolidate = canConsolidate,
                    consolidating = consolidating,
                    onConsolidate = onConsolidate,
                    showSearchLeaf = showSearchLeafButton,
                    onOpenSearch = onOpenSearch,
                    dark = dark,
                    motion = motion,
                    onSelectZone = onSelectZone,
                    onTapEmpty = { if (selectedZone != null) onClearSelection() },
                )
                Spacer(Modifier.height(brainToBranchGap))
                MemoryHistoryTimeline(
                    artwork = artwork,
                    history = history,
                    enabled = canUndo,
                    onUndo = onUndo,
                    modifier = Modifier.padding(end = 6.dp).guideAnchor(GuideTarget.BrainHistory),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(drawerRevealGap),
                ) {
                    val firstScreenBottom = (freeHeight - brainToBranchGap).coerceAtLeast(0.dp)
                    if (selectedZone == null && !searchOpen && hintTop >= 4.dp) {
                        val hintText = stringResource(R.string.memory_zone_tap_hint)
                        val hintStyle = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                        )
                        val hintMaxW = with(density) { (availW - 36.dp).coerceAtLeast(1.dp).roundToPx() }
                        val hintHeightDp = with(density) {
                            rememberTextMeasurer()
                                .measure(hintText, hintStyle, constraints = Constraints(maxWidth = hintMaxW))
                                .size.height.toDp()
                        }
                        if (hintHeightDp + 12.dp <= firstScreenBottom) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(firstScreenBottom),
                            ) {
                                Text(
                                    text = hintText,
                                    style = hintStyle,
                                    color = colors.placeholder,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(start = 18.dp, end = 18.dp, bottom = 8.dp),
                                )
                            }
                        }
                    }
                }
                ArchiveDrawerStage(
                    artwork = artwork.drawer,
                    groundWidth = groundWidth,
                    count = warehouseCount,
                    selected = selectedZone == MemoryZone.WAREHOUSE,
                    dimmed = selectedZone != null && selectedZone != MemoryZone.WAREHOUSE,
                    showActivityDot = warehouseState.pending.isNotEmpty() || compressingWarehouse,
                    dark = dark,
                    motion = motion,
                    onSelect = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectZone(MemoryZone.WAREHOUSE)
                    },
                    modifier = Modifier.onGloballyPositioned { coords ->
                        cabinetTopPx = coords.positionInParent().y.roundToInt()
                        cabinetHeightPx = coords.size.height
                    },
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(
                        R.string.memory_zone_capacity_line,
                        ordinaryCount, MemoryRules.MAX_ENTRIES, warehouseCount,
                        adventureCount, MemoryRules.MAX_ADVENTURE_ENTRIES,
                    ),
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumbers).copy(fontFamily = FontFamily.Monospace),
                    color = colors.processText,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
                if (selectedZone == null && capacityMessage != null) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = capacityMessage,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = colors.warningText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 18.dp),
                    )
                }
                Spacer(Modifier.height(bottomPad))
            }
        }
    }
}
