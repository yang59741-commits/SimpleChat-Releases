package com.simplechat.app.media

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.AssistantAvatar
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.lampGlow
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors

/** 与聊天顶栏 `ChatTopBar` 同款名字胶囊形状。 */
private val StudioNamePillShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

private val StudioAvatarSize = 96.dp

internal data class StudioInspiration(
    val prompt: String,
    val preset: ImageAspectPreset,
    val scene: PostcardScene,
    val subject: String? = null,
    @androidx.annotation.StringRes val sourceLabel: Int? = null,
)

/**
 * 生图画室浮顶栏（与主聊天 `ChatTopBar` 同一套视觉基因）：
 * - 左：返回聊天；
 * - 中：戴画家帽的小狼头像 + 叠压在头像下沿的「画室名」胶囊（轻点直接展开手账画册）；
 * - 右：画册历史 + 新建画室会话；
 * - 纸面往下渐隐，列表作品向上滚时从顶栏下自然化开，不再硬切。
 */
@Composable
internal fun ImageStudioTopBar(
    painterAvatar: ImageBitmap?,
    studioLabel: String,
    artworkCount: Int,
    costLabel: String = "",
    onBack: () -> Unit,
    onOpenHistory: () -> Unit,
    onNewConversation: () -> Unit,
    historyEnabled: Boolean,
    newChatEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val bg = colors.pageBackground
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val avatarSize = if (landscape) 54.dp else StudioAvatarSize

    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                drawRect(
                    Brush.verticalGradient(
                        0f to bg,
                        0.76f to bg,
                        1f to bg.copy(alpha = 0f),
                    ),
                )
            }
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .layout { measurable, constraints ->
                // 横屏键盘升起后，底部渐隐留白只占剩余高度，避免先把画室名挤成半行。
                val bar = measurable.measure(constraints)
                val height = (bar.height + 18.dp.roundToPx()).coerceAtMost(constraints.maxHeight)
                layout(bar.width, height) { bar.placeRelative(0, 0) }
            },
    ) {
        TopBarCircleButton(
            icon = AppIcons.ChevronLeft,
            contentDescription = stringResource(R.string.action_back),
            onClick = onBack,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(top = 8.dp),
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 8.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            AssistantAvatar(
                avatar = painterAvatar,
                size = avatarSize,
                contentDescription = studioLabel,
                onClick = if (historyEnabled) onOpenHistory else null,
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = avatarSize - 10.dp)) {
            Row(
                modifier = Modifier
                    .crayonPressable(
                        shape = StudioNamePillShape,
                        background = colors.card,
                        onClick = onOpenHistory,
                        enabled = historyEnabled,
                        borderWidth = 1.8.dp,
                        seed = 5,
                        shadowX = 2.dp,
                        shadowY = 3.dp,
                    )
                    .padding(horizontal = 12.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Palette,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = if (artworkCount > 0) "$studioLabel · $artworkCount" else studioLabel,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = 168.dp)
                        .semantics { heading() },
                )
            }
            if (costLabel.isNotEmpty()) Text(costLabel, style = MaterialTheme.typography.labelSmall)
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TopBarCircleButton(
                icon = AppIcons.StackedImages,
                contentDescription = stringResource(R.string.imagegen_history_open),
                onClick = onOpenHistory,
                enabled = historyEnabled,
                seed = 9,
            )
            TopBarCircleButton(
                icon = AppIcons.MessageSquarePlus,
                contentDescription = stringResource(R.string.topbar_new_chat),
                onClick = onNewConversation,
                enabled = newChatEnabled,
                seed = 13,
            )
        }
    }
}

/**
 * 生图页空态：中央展示手绘立体「Painting」字标（画板 a + 画笔 i + 小兽爪 i），
 * 下方配一句安静引导与 3 张带比例小签的手账灵感卡片（点击同时填入提示词并联动画幅）。
 */
@Composable
internal fun StudioEmptyState(
    inspirations: List<StudioInspiration>,
    onPickInspiration: (StudioInspiration) -> Unit,
    onShuffle: (() -> Unit)? = null,
    personalInspiration: Boolean = true,
    onPersonalChange: ((Boolean) -> Unit)? = null,
    canPick: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PaintingHero(modifier = Modifier.padding(horizontal = 4.dp).lampGlow())
        Text(
            text = stringResource(R.string.imagegen_studio_empty_sub),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            color = colors.processText,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 380.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onPersonalChange != null) {
                    Row(
                        Modifier.weight(1f).toggleable(
                            value = personalInspiration,
                            role = Role.Switch,
                            onValueChange = onPersonalChange,
                        ).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppSwitch(checked = personalInspiration, onCheckedChange = null)
                        Text(stringResource(R.string.inspiration_personal), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (onShuffle != null) CapsuleButton(
                    text = stringResource(R.string.studio_shuffle), onClick = onShuffle,
                )
            }
            Text(
                stringResource(R.string.inspiration_draft_hint),
                color = colors.processText,
                style = MaterialTheme.typography.bodySmall,
            )
            inspirations.forEachIndexed { idx, item ->
                StudioInspirationCard(
                    inspiration = item,
                    seed = 51 + idx * 7,
                    enabled = canPick,
                    onClick = { onPickInspiration(item) },
                )
            }
        }
    }
}

@Composable
private fun StudioInspirationCard(
    inspiration: StudioInspiration,
    enabled: Boolean,
    seed: Int,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.CardNeat
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .crayonPressable(
                shape = shape,
                background = colors.card.copy(alpha = 0.84f),
                enabled = enabled,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.2.dp,
                borderColor = colors.outline,
                wobble = 0.45f,
                seed = seed,
            )
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        InspirationPostcard(inspiration.scene, tiltedLeft = seed % 2 != 0)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = inspiration.subject?.let { stringResource(inspiration.scene.caption, it) }
                    ?: stringResource(inspiration.scene.caption),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 14.sp, lineHeight = 19.sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.align(Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                inspiration.sourceLabel?.let { source ->
                    Text(
                        stringResource(source),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.sayText,
                    )
                }
                AspectRatioMiniGlyph(preset = inspiration.preset, color = colors.processText, modifier = Modifier.size(12.dp))
                Text(
                    text = if (inspiration.preset == ImageAspectPreset.AUTO) {
                        stringResource(R.string.imagegen_ratio_short_auto)
                    } else inspiration.preset.apiLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}
/** 悬浮轻提示胶囊（叠在画布上，不改变底部输入区高度，彻底告别跳动）。 */
@Composable
internal fun StudioFloatingToast(
    text: String,
    error: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    AnimatedVisibility(
        visible = text.isNotBlank(),
        enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 3 },
        exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { it / 3 },
        modifier = modifier,
    ) {
        val shape = SketchShapes.Chip
        Row(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .hardShadow(shape, offsetX = 1.5.dp, offsetY = 2.dp)
                .background(colors.card, shape)
                .crayonBorder(
                    shape = shape,
                    color = if (error) colors.danger else colors.softLine,
                    width = SoftLineWidth,
                    wobble = 0.45f,
                    seed = 41,
                )
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (error) {
                Icon(
                    imageVector = AppIcons.Info,
                    contentDescription = null,
                    tint = colors.danger,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = if (error) colors.dangerText else MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
