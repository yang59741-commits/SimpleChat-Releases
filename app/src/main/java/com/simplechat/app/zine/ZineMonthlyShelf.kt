package com.simplechat.app.zine

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private val MONTH_GROUP_REGEX = Regex("""(\d{4})\s*年\s*(\d{1,2})\s*月""")

internal data class MonthlyZineGroup(
    val key: String,
    val yearMonth: YearMonth?,
    val fallbackLabel: String,
    val issues: List<ZineIssue>,
) {
    /** 每月最多 5 周；达到 5 期时左下文字说明栏自动替换为第 5 期周报展示卡。 */
    val hasFiveOrMore: Boolean get() = issues.size >= 5

    fun shortHeaderLabel(locale: Locale, showYear: Boolean): String {
        val ym = yearMonth ?: return fallbackLabel
        return if (locale.language == "zh") {
            if (showYear) "${ym.year}年${ym.monthValue}月" else "${ym.monthValue}月"
        } else {
            DateTimeFormatter.ofPattern(if (showYear) "MMM yyyy" else "MMM", locale).format(ym)
        }
    }
}

internal fun parseIssueYearMonth(issue: ZineIssue): YearMonth? {
    runCatching { LocalDate.parse(issue.weekEndIso) }.getOrNull()?.let { return YearMonth.from(it) }
    runCatching { LocalDate.parse(issue.weekStartIso) }.getOrNull()?.let { return YearMonth.from(it) }
    MONTH_GROUP_REGEX.find(issue.monthGroup)?.let { match ->
        val year = match.groupValues[1].toIntOrNull()
        val month = match.groupValues[2].toIntOrNull()
        if (year != null && month != null && month in 1..12) {
            return runCatching { YearMonth.of(year, month) }.getOrNull()
        }
    }
    return null
}

internal fun ZineIssue.monthKey(): String =
    parseIssueYearMonth(this)?.toString() ?: monthGroup.trim().ifBlank { "unknown" }

internal fun buildMonthlyZineGroups(issues: List<ZineIssue>): List<MonthlyZineGroup> {
    if (issues.isEmpty()) return emptyList()
    return issues
        .groupBy { it.monthKey() }
        .map { (key, list) ->
            val ym = list.firstNotNullOfOrNull(::parseIssueYearMonth)
            val fallback = list.firstNotNullOfOrNull { it.monthGroup.trim().ifBlank { null } } ?: key
            val sortedIssues = list.sortedWith(
                compareBy<ZineIssue>({ it.weekStartIso.ifBlank { it.id } }, { it.vol }),
            )
            MonthlyZineGroup(
                key = key,
                yearMonth = ym,
                fallbackLabel = fallback,
                issues = sortedIssues,
            )
        }
        .sortedWith(compareBy<MonthlyZineGroup>({ it.yearMonth ?: YearMonth.of(1970, 1) }, { it.key }))
}

private val MonthlyHeadStickers = intArrayOf(
    R.drawable.splash_head_bliss,
    R.drawable.splash_head_wink,
    R.drawable.splash_head_shy,
    R.drawable.splash_head_sleepy,
    R.drawable.splash_head_pout,
    R.drawable.splash_head_shock,
)

@Composable
internal fun MonthlyZineShowcase(
    group: MonthlyZineGroup,
    latestIssueId: String?,
    showYear: Boolean,
    canGoPrev: Boolean,
    canGoNext: Boolean,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onOpenIssue: (String) -> Unit,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val context = LocalContext.current
    val drawingFlow = remember(context) {
        (context.applicationContext as? App)?.container?.zineGenerator?.magazineCovers?.drawing
            ?: flowOf(emptySet())
    }
    val drawing by drawingFlow.collectAsStateWithLifecycle(initialValue = emptySet())
    val locale = LocalConfiguration.current.locales[0]
    val monthLabel = remember(group, locale, showYear) { group.shortHeaderLabel(locale, showYear) }
    val paperBg = if (isDark) Color(0xFF2B241E) else Color(0xFFFFFCF4)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 顶部行：左侧当月期数标签，右侧 `< 12月 >` 月份切换器
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, start = 2.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(15.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)),
                )
                Text(
                    text = stringResource(R.string.zine_tab_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                ZineSmallTag(stringResource(R.string.zine_month_count, group.issues.size))
            }

            Row(
                modifier = Modifier
                    .background(colors.card, ZinePillShape)
                    .border(1.dp, colors.outline, ZinePillShape)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canGoPrev, role = Role.Button, onClick = onPrevMonth),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.ChevronLeft,
                        contentDescription = stringResource(R.string.zine_month_prev),
                        tint = if (canGoPrev) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f),
                        modifier = Modifier.size(15.dp),
                    )
                }
                Text(
                    text = monthLabel,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canGoNext, role = Role.Button, onClick = onNextMonth),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.ChevronRight,
                        contentDescription = stringResource(R.string.zine_month_next),
                        tint = if (canGoNext) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f),
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }

        // 三栏手账拼贴展示卡：
        // 左栏：第 1 周 + 文字说明（满 5 期自动切换为第 5 周）
        // 中栏：大头贴表情 + 第 2 周（竖幅）
        // 右栏：第 3 周 + 第 4 周
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .hardShadow(ZineCardShape, offsetX = 2.dp, offsetY = 3.dp)
                .background(paperBg, ZineCardShape)
                .border(1.dp, colors.outline, ZineCardShape)
                .padding(10.dp),
        ) {
            val boardHeight = (maxWidth * 0.90f).coerceIn(262.dp, 322.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(boardHeight),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 左栏：Week 1 + 文字描述（或 Week 5）
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val first = group.issues.getOrNull(0)
                    MonthlyZineSlotTile(
                        issue = first,
                        weekOrdinal = 1,
                        isLatest = first?.id == latestIssueId,
                        drawingMagazine = first?.id in drawing,
                        onOpenIssue = onOpenIssue,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.55f),
                    )
                    if (group.hasFiveOrMore) {
                        val fifth = group.issues[4]
                        MonthlyZineSlotTile(
                            issue = fifth,
                            weekOrdinal = 5,
                            isLatest = fifth.id == latestIssueId,
                            drawingMagazine = fifth.id in drawing,
                            onOpenIssue = onOpenIssue,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(0.45f),
                        )
                    } else {
                        MonthlyZineNoteSlot(
                            group = group,
                            monthLabel = monthLabel,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(0.45f),
                        )
                    }
                }

                // 中栏：大头贴表情 + Week 2（竖版长卡）
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MonthlyHeadStickerSlot(
                        monthKey = group.key,
                        yearMonth = group.yearMonth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.35f),
                    )
                    val second = group.issues.getOrNull(1)
                    MonthlyZineSlotTile(
                        issue = second,
                        weekOrdinal = 2,
                        isLatest = second?.id == latestIssueId,
                        drawingMagazine = second?.id in drawing,
                        onOpenIssue = onOpenIssue,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.65f),
                    )
                }

                // 右栏：Week 3 + Week 4
                Column(
                    modifier = Modifier
                        .weight(1.06f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val third = group.issues.getOrNull(2)
                    MonthlyZineSlotTile(
                        issue = third,
                        weekOrdinal = 3,
                        isLatest = third?.id == latestIssueId,
                        drawingMagazine = third?.id in drawing,
                        onOpenIssue = onOpenIssue,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.47f),
                    )
                    val fourth = group.issues.getOrNull(3)
                    MonthlyZineSlotTile(
                        issue = fourth,
                        weekOrdinal = 4,
                        isLatest = fourth?.id == latestIssueId,
                        drawingMagazine = fourth?.id in drawing,
                        onOpenIssue = onOpenIssue,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.53f),
                    )
                }
            }
        }
        MonthlyMagazineActions(group.issues, latestIssueId)
    }
}

@Composable
private fun MonthlyZineSlotTile(
    issue: ZineIssue?,
    weekOrdinal: Int,
    isLatest: Boolean,
    drawingMagazine: Boolean = false,
    onOpenIssue: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current

    if (issue == null) {
        val placeholderBg = if (isDark) colors.fieldBackground.copy(alpha = 0.45f)
        else colors.fieldBackground.copy(alpha = 0.65f)
        Box(
            modifier = modifier
                .clip(ZineSmallCardShape)
                .background(placeholderBg, ZineSmallCardShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = 1.2.dp.toPx()
                val corner = 12.dp.toPx()
                drawRoundRect(
                    color = colors.outline.copy(alpha = 0.65f),
                    topLeft = Offset(strokePx / 2f, strokePx / 2f),
                    size = androidx.compose.ui.geometry.Size(size.width - strokePx, size.height - strokePx),
                    cornerRadius = CornerRadius(corner, corner),
                    style = Stroke(
                        width = strokePx,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                    ),
                )
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.stamp_alie_paw),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    colorFilter = ColorFilter.tint(colors.outline),
                    modifier = Modifier
                        .size(20.dp)
                        .alpha(0.32f),
                )
                Text(
                    text = stringResource(R.string.zine_month_slot_placeholder, weekOrdinal),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    maxLines = 1,
                )
            }
        }
        return
    }

    val magazineState = rememberZineImageState(issue.magazineCoverFile, maxEdge = 420)
    val needFallbackThumb = !issue.magazineCoverIsFull || issue.magazineCoverFile == null || magazineState is LoadedImage.Missing
    val thumbState = rememberZineImageState(if (needFallbackThumb) issue.coverFile else null, maxEdge = 420)
    val magazine = magazineState.bitmapOrNull
    val thumbImage = thumbState.bitmapOrNull
    val loadingCover = when {
        issue.magazineCoverFile != null && issue.magazineCoverIsFull ->
            magazineState is LoadedImage.Loading ||
                (magazineState is LoadedImage.Missing && issue.coverFile != null && thumbState is LoadedImage.Loading)
        issue.magazineCoverFile != null && issue.coverFile != null ->
            magazineState is LoadedImage.Loading || thumbState is LoadedImage.Loading
        issue.coverFile != null -> thumbState is LoadedImage.Loading
        else -> false
    }
    val cleanTitle = remember(issue.title) { ZineCompiler.sanitizeDisplayText(issue.title) }
    val tileSurface = if (isDark) Color(0xFF332B24) else Color(0xFFF7F1E4)

    Box(
        modifier = modifier
            .zinePressable(
                shape = ZineSmallCardShape,
                background = tileSurface,
                onClick = { onOpenIssue(issue.id) },
                shadow = true,
                borderWidth = 1.dp,
                borderColor = colors.outline,
                shadowX = 1.5.dp,
                shadowY = 2.dp,
            ),
    ) {
        if (magazine != null && issue.magazineCoverIsFull) {
            MagazineFullCover(issue = issue, cover = magazine, isLatest = isLatest)
        } else if (magazine != null && thumbImage != null) {
            MagazineLayout(issue, magazine, thumbImage, isLatest)
        } else if (!loadingCover) {
            if (thumbImage != null) {
                Image(
                    bitmap = thumbImage,
                    contentDescription = cleanTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.42f to Color.Transparent,
                                1f to Color(0xD41B140F),
                            ),
                        ),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ZineCutoutStamp(
                        animal = ZineSeasonAnimal.fromId(issue.seasonAnimal),
                        tone = ZineStampTone.AUTO,
                        size = 44.dp,
                    )
                }
            }

            // 左上角期号标签
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp)
                    .background(Color(0xB8221A15), RoundedCornerShape(5.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(
                    text = String.format(Locale.US, "V%02d", issue.vol),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 8.5.sp,
                        lineHeight = 11.sp,
                    ),
                    color = Color(0xFFFFF8EC),
                    maxLines = 1,
                )
            }

            // 右上角待拆封 / 最新小角标
            if (issue.sealed || isLatest) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(5.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = stringResource(if (issue.sealed) R.string.zine_badge_unsealed else R.string.zine_badge_latest),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 8.sp,
                            lineHeight = 10.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.onPrimary,
                        maxLines = 1,
                    )
                }
            }

            // 底部标题与日期
            val titleColor = if (thumbImage != null) Color(0xFFFFF8EC) else MaterialTheme.colorScheme.onSurface
            val subColor = if (thumbImage != null) Color(0xD9FFF8EC) else MaterialTheme.colorScheme.onSurfaceVariant
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = cleanTitle,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                    ),
                    color = titleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = issue.dateRange,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 8.5.sp,
                        lineHeight = 10.5.sp,
                    ),
                    color = subColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (drawingMagazine) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(26.dp)
                    .background(Color(0xB8221A15), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 1.8.dp,
                    color = Color(0xFFFFF8EC),
                )
            }
        }
    }
}

@Composable
private fun MonthlyZineNoteSlot(
    group: MonthlyZineGroup,
    monthLabel: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val totalStamps = remember(group.issues) { group.issues.sumOf { it.stats.medDone } }
    val totalMemories = remember(group.issues) { group.issues.sumOf { it.stats.newMemories } }
    val latestEpigraph = remember(group.issues) {
        group.issues.asReversed()
            .firstNotNullOfOrNull { ZineCompiler.sanitizeDisplayText(it.epigraph).trim().ifBlank { null } }
    }
    val bodyText = latestEpigraph ?: stringResource(R.string.zine_month_note_fallback, totalStamps, totalMemories)

    Box(
        modifier = modifier
            .clip(ZineSmallCardShape)
            .padding(horizontal = 3.dp, vertical = 2.dp),
    ) {
        // 淡淡的手账横格线（呼应草图中的三道手写横线）
        Canvas(modifier = Modifier.fillMaxSize()) {
            val lineColor = colors.outline.copy(alpha = 0.42f)
            val stroke = 0.9.dp.toPx()
            listOf(0.30f, 0.56f, 0.82f).forEach { frac ->
                val y = size.height * frac
                drawLine(
                    color = lineColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = stroke,
                )
            }
        }
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "$monthLabel · ${stringResource(R.string.zine_month_count, group.issues.size)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                ),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = bodyText,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 10.5.sp,
                    lineHeight = 14.5.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                text = stringResource(R.string.zine_month_note_meta, totalStamps, totalMemories),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.5.sp,
                    lineHeight = 12.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MonthlyHeadStickerSlot(
    monthKey: String,
    yearMonth: YearMonth?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val assistantName = rememberAssistantProfile().name
    val shadowFilter = remember(colors.hardShadow) { ColorFilter.tint(colors.hardShadow) }
    val defaultIndex = remember(monthKey, yearMonth) {
        val seed = yearMonth?.let { it.year * 12 + it.monthValue } ?: monthKey.hashCode()
        Math.floorMod(seed, MonthlyHeadStickers.size)
    }
    var expressionOffset by rememberSaveable(monthKey) { mutableIntStateOf(0) }
    val resId = MonthlyHeadStickers[Math.floorMod(defaultIndex + expressionOffset, MonthlyHeadStickers.size)]
    val popScale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val headDesc = stringResource(R.string.zine_month_head_desc, assistantName)

    Box(
        modifier = modifier
            .clip(ZineSmallCardShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = headDesc,
            ) {
                expressionOffset = (expressionOffset + 1) % MonthlyHeadStickers.size
                scope.launch {
                    popScale.snapTo(0.86f)
                    popScale.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val painter = painterResource(resId)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .graphicsLayer {
                    scaleX = popScale.value
                    scaleY = popScale.value
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = shadowFilter,
                modifier = Modifier
                    .fillMaxSize()
                    .offset(x = 1.5.dp, y = 2.dp)
                    .alpha(0.32f),
            )
            Image(
                painter = painter,
                contentDescription = headDesc,
                contentScale = ContentScale.Fit,
                colorFilter = if (isDark) ZineAlieNightInk else null,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
