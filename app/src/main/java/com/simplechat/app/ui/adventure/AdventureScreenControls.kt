package com.simplechat.app.ui.adventure

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.chat.AdventureBranchBanner
import com.simplechat.app.ui.chat.AdventureHoney
import com.simplechat.app.ui.chat.AdventureInk
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

@Composable
internal fun AdventureNavigation(
    title: String,
    visitedNodeCount: Int,
    playing: Boolean,
    canLeave: Boolean,
    actionEnabled: Boolean,
    onBack: () -> Unit,
    onOpenTree: () -> Unit,
    onFinish: () -> Unit,
) {
    val dark = LocalIsDarkTheme.current
    val badgeBg = if (dark) Color(0xFF6B4F25) else AdventureHoney
    val badgeInk = if (dark) Color(0xFFFFE5AF) else AdventureInk
    val badgeBorder = if (dark) Color(0xFFE5BA6C) else Color(0xFF8C5B24)

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TopBarCircleButton(
            icon = AppIcons.ChevronLeft,
            contentDescription = stringResource(R.string.action_back),
            onClick = onBack,
            enabled = canLeave,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.5.sp),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box {
            TopBarCircleButton(
                icon = AppIcons.Branch,
                modifier = Modifier.guideAnchor(GuideTarget.TripTree),
                contentDescription = stringResource(R.string.adventure_tree_title),
                onClick = onOpenTree,
                seed = 19,
            )
            if (visitedNodeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 3.dp, y = (-3).dp)
                        .size(18.dp)
                        .background(badgeBg, CircleShape)
                        .crayonBorder(CircleShape, color = badgeBorder, width = 1.dp, seed = 23),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = visitedNodeCount.coerceAtMost(99).toString(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = badgeInk,
                        maxLines = 1,
                    )
                }
            }
        }

        if (playing) {
            AdventureTextLink(
                text = stringResource(R.string.adventure_end_short),
                onClick = onFinish,
                modifier = Modifier.guideAnchor(GuideTarget.TripFinish),
                enabled = actionEnabled,
            )
        }
    }
}

@Composable
internal fun AdventureBottomToast(banner: AdventureBranchBanner) {
    val colors = LocalChatColors.current
    val bg = MaterialTheme.colorScheme.onBackground
    val fg = colors.pageBackground
    Text(
        text = banner.text,
        style = MaterialTheme.typography.bodySmall.copy(fontSize = 14.sp, lineHeight = 20.sp),
        color = fg,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .background(bg, RoundedCornerShape(16.dp, 18.dp, 15.dp, 18.dp))
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

@Composable
internal fun AdventureErrorStrip(
    message: String,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val bg = if (dark) Color(0xFF3D2321) else Color(0xFFFCEBE9)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .background(bg, SketchShapes.Small)
            .crayonBorder(SketchShapes.Small, color = colors.danger.copy(alpha = 0.65f), width = 1.2.dp, seed = 67)
            .clickable(onClick = onDismiss)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = colors.dangerText,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = AppIcons.Close,
            contentDescription = stringResource(R.string.action_close),
            tint = colors.dangerText,
            modifier = Modifier.size(15.dp),
        )
    }
}

/** 回顾态底部半张旧车票：左侧显示结局名，右侧虚线撕口区为「看结局」。 */
@Composable
internal fun AdventureReadOnlyArchiveBar(
    endingTitle: String,
    isHiddenEnding: Boolean,
    onOpenEnding: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current
    val ink = AdventureTicketColors.ink(dark)
    val starColor = if (isHiddenEnding) AdventureTicketColors.hidden(dark) else AdventureTicketColors.seal(dark)

    Row(
        modifier = modifier
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .height(56.dp)
            .adventureTicket(TicketCut.BAR, seed = 71)
            .clickable(enabled = enabled, role = Role.Button, onClick = onOpenEnding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(start = 17.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(
                text = "★",
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp),
                color = starColor,
            )
            Text(
                text = endingTitle,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                fontWeight = FontWeight.Bold,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier.width(TicketBarTail),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.adventure_ending_view_btn),
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                fontWeight = FontWeight.Bold,
                color = if (enabled) colors.sayText else colors.placeholder,
                maxLines = 1,
            )
        }
    }
}
