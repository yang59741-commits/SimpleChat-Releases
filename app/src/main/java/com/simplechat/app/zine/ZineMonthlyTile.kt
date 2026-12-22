package com.simplechat.app.zine

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.util.Locale

@Composable
internal fun MonthlyZineSlotTile(
    issue: ZineIssue?,
    weekOrdinal: Int,
    isLatest: Boolean,
    drawingMagazine: Boolean = false,
    onOpenIssue: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenIssueAt: ((String, Rect) -> Unit)? = null,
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

    val anchor = remember { ZineIssueAnchor() }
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
    // 原图可作缩略图，但只有完整成品或可合成的旧版封面才算已有杂志封面。
    val hasMagazine = magazine != null && (issue.magazineCoverIsFull || thumbImage != null)
    val needsCover = !hasMagazine && magazineState !is LoadedImage.Loading && thumbState !is LoadedImage.Loading
    val cleanTitle = remember(issue.title) { ZineCompiler.sanitizeDisplayText(issue.title) }
    val tileSurface = if (isDark) Color(0xFF332B24) else Color(0xFFF7F1E4)

    Box(
        modifier = modifier
            .then(anchor.modifier)
            .zinePressable(
                shape = ZineSmallCardShape,
                background = tileSurface,
                onClick = { anchor.open(issue.id, onOpenIssueAt) { onOpenIssue(issue.id) } },
                shadow = true,
                borderWidth = if (needsCover) 2.dp else 1.dp,
                borderColor = when {
                    !needsCover -> colors.outline
                    isDark -> Color(0xFFE7B380)
                    else -> Color(0xFFEDB47C)
                },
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
