package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalChatColors

@Composable
internal fun ZineBookmarkTabs(
    pagerState: PagerState,
    labels: List<String>,
    onSelectPage: (Int) -> Unit,
) {
    val colors = LocalChatColors.current
    val currentPage = pagerState.currentPage
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        labels.forEachIndexed { idx, label ->
            val selected = currentPage == idx
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) colors.capsuleSelected else colors.fieldBackground)
                    .border(
                        1.3.dp,
                        if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        RoundedCornerShape(10.dp),
                    )
                    .clickable { onSelectPage(idx) }
                    .padding(vertical = 5.dp, horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "${idx + 1}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                        ),
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        ),
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ZinePageCornerFold(
    pagerState: PagerState,
    onNextPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val currentPage = pagerState.currentPage
    if (currentPage >= pagerState.pageCount - 1) return
    Box(
        modifier = modifier
            .size(48.dp)
            .clickable(role = Role.Button) { onNextPage(currentPage + 1) },
        contentAlignment = Alignment.BottomEnd,
    ) {
        Canvas(modifier = Modifier.size(34.dp)) {
            val fold = Path().apply {
                moveTo(size.width, 0f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(fold, color = colors.fieldBackground)
            drawLine(
                color = colors.outline,
                start = Offset(size.width, 0f),
                end = Offset(0f, size.height),
                strokeWidth = 1.4.dp.toPx(),
            )
        }
        Text(
            text = "›",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 6.dp, bottom = 3.dp),
        )
    }
}

@Composable
internal fun ZineBottomPagerBar(
    pagerState: PagerState,
    onScrollToPage: (Int) -> Unit,
    onFinish: () -> Unit,
    sample: Boolean,
) {
    val colors = LocalChatColors.current
    val currentPage = pagerState.currentPage
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val canPrev = currentPage > 0
        Box(
            modifier = Modifier
                .zinePressable(
                    shape = ZinePillShape,
                    background = if (canPrev) colors.card else colors.fieldBackground,
                    onClick = { onScrollToPage((currentPage - 1).coerceAtLeast(0)) },
                    borderWidth = 1.dp,
                    enabled = canPrev,
                )
                .padding(horizontal = 14.dp, vertical = 7.dp),
        ) {
            Text(
                text = stringResource(R.string.zine_prev_page),
                style = MaterialTheme.typography.labelLarge,
                color = if (canPrev) MaterialTheme.colorScheme.onSurface else colors.placeholder,
            )
        }

        // 页码点指示器
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(pagerState.pageCount) { idx ->
                val active = idx == currentPage
                Box(
                    modifier = Modifier
                        .height(8.dp)
                        .width(if (active) 22.dp else 8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (active) MaterialTheme.colorScheme.primary else colors.outline),
                )
            }
        }

        if (currentPage < pagerState.pageCount - 1) {
            Box(
                modifier = Modifier
                    .zinePressable(
                        shape = ZinePillShape,
                        background = MaterialTheme.colorScheme.primary,
                        onClick = { onScrollToPage(currentPage + 1) },
                        borderWidth = 0.dp,
                    )
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_next_page),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .zinePressable(
                        shape = ZinePillShape,
                        background = MaterialTheme.colorScheme.primary,
                        onClick = onFinish,
                        borderWidth = 0.dp,
                    )
                    .padding(horizontal = 13.dp, vertical = 7.dp),
            ) {
                Text(
                    text = stringResource(if (sample) R.string.sample_zine_repeat else R.string.zine_export_poster_short),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

@Composable
internal fun ZineSectionHeader(title: String, minor: String) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(16.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontSize = 15.5.sp),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            text = minor,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun DashedDivider(modifier: Modifier = Modifier) {
    val lineColor = LocalChatColors.current.outline
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(2.dp),
    ) {
        drawLine(
            color = lineColor,
            start = Offset(0f, size.height / 2f),
            end = Offset(size.width, size.height / 2f),
            strokeWidth = 1.2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
        )
    }
}
