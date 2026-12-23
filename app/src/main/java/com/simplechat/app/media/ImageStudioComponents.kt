package com.simplechat.app.media

import com.simplechat.app.ui.common.lampGlow
import com.simplechat.app.ui.common.favoritePop
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.simplechat.app.ui.settings.pulseSettingIntoView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.transparencyGrid
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.chat.ChatComposerAttachButton
import com.simplechat.app.ui.chat.ChatComposerSendButton
import com.simplechat.app.ui.chat.ChipTextStyle
import com.simplechat.app.ui.chat.ComposerChip
import com.simplechat.app.ui.chat.InputPanel
import com.simplechat.app.ui.chat.PanelSectionTitle
import com.simplechat.app.ui.chat.rememberAttachmentImage
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.AppSwitch
import com.simplechat.app.ui.common.AssistantAvatar
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.ComposerBottomFade
import com.simplechat.app.ui.common.CrayonImageWaiting
import com.simplechat.app.ui.common.CrayonReveal
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.WobblyCircleShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.performToggle
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.TabularNumbers

/** 与聊天顶栏 `ChatTopBar` 同款名字胶囊形状。 */
private val StudioNamePillShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

private val StudioAvatarSize = 96.dp
private val StudioPolaroidMaxHeight = 320.dp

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
            .padding(start = 16.dp, end = 16.dp, bottom = 18.dp),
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

/**
 * 用户本轮生图提示气泡：复用主聊天同款团扇蓝手账气泡，并在气泡内整齐呈现画幅/透明/素材卡小签；
 * 气泡下方收拢成安静的一行「复用 + ⋯」，不再裸露大胶囊和易误触的垃圾桶。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudioUserTurnBubble(
    text: String,
    options: ImageOptions,
    vaultLabels: List<String>,
    referenceNote: String?,
    referenceImages: List<Attachment>,
    enabled: Boolean,
    onOpenReferences: (List<Attachment>, Attachment) -> Unit,
    onReuse: () -> Unit,
    onCopyPrompt: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    var menuOpen by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ConversationMessage(user = true, text = text) {
            val pills = buildList {
                if (options.aspectRatio.isNotBlank()) add(options.aspectRatio)
                if (options.transparent) add("PNG")
                vaultLabels.forEach { add("#$it") }
            }
            if (pills.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    pills.forEach { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onUserBubble.copy(alpha = 0.78f),
                            modifier = Modifier
                                .clip(SketchShapes.Chip)
                                .background(colors.onUserBubble.copy(alpha = 0.10f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            if (referenceImages.isNotEmpty()) {
                if (!referenceNote.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = AppIcons.Image,
                            contentDescription = null,
                            tint = colors.onUserBubble.copy(alpha = 0.62f),
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = referenceNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onUserBubble.copy(alpha = 0.68f),
                        )
                    }
                }
                ReferenceBubbleThumbs(
                    images = referenceImages,
                    onOpen = onOpenReferences,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        ) {
            Row(
                modifier = Modifier
                    .clip(SketchShapes.Chip)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onReuse)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Copy,
                    contentDescription = null,
                    tint = if (enabled) colors.processText else colors.placeholder,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = stringResource(R.string.imagegen_action_reuse_short),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (enabled) colors.processText else colors.placeholder,
                )
            }
            Box {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(enabled = enabled, role = Role.Button, onClick = { menuOpen = true }),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.More,
                        contentDescription = stringResource(R.string.imagegen_history_actions),
                        tint = if (enabled) colors.processText else colors.placeholder,
                        modifier = Modifier.size(16.dp),
                    )
                }
                AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    AppMenuItem(stringResource(R.string.imagegen_history_reuse), AppIcons.Copy) {
                        menuOpen = false
                        onReuse()
                    }
                    AppMenuItem(stringResource(R.string.imagegen_copy_prompt), AppIcons.FileText) {
                        menuOpen = false
                        onCopyPrompt()
                    }
                    AppMenuItem(stringResource(R.string.action_delete), AppIcons.Trash, destructive = true) {
                        menuOpen = false
                        onDelete()
                    }
                }
            }
        }
    }
}

/**
 * 统一后的 V3 手账拍立得作品卡：
 * - 与主聊天页 `PolaroidGeneratedCard` 共用同款纸卡白边、手绘不对称圆角、硬投影与蜡笔细边；
 * - 画面右上角直接提供 1 键星标收藏，右下角安静标注画幅/格式与耗时；
 * - 拍立得下留白区展示像素尺寸 / 素材卡标签与看图提示，告别旧版裸图贴边。
 */
@Composable
internal fun StudioPolaroidCard(
    image: Attachment,
    options: ImageOptions,
    seconds: Int,
    vaultLabels: List<String>,
    favorite: Boolean,
    hasOriginal: Boolean,
    reveal: Boolean,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
    variantGroup: StudioTurnGroup? = null,
    variantIndex: Int = 0,
    onVariantChange: (Int) -> Unit = {},
) {
    val colors = LocalChatColors.current
    val bitmap = rememberAttachmentImage(image, 1024)
    val versions = variantGroup?.takeIf { it.variants.size > 1 }
    val previousIndex = versions?.let { group ->
        (variantIndex - 1 downTo 0).firstOrNull {
            val record = group.variants[it]
            record.status == ImageGenerationStatus.SUCCEEDED && record.image != null
        }
    }
    val ratio = when {
        bitmap != null && bitmap.height > 0 -> bitmap.width.toFloat() / bitmap.height
        image.width > 0 && image.height > 0 -> image.width.toFloat() / image.height
        else -> options.placeholderAspectRatio
    }.coerceIn(0.46f, 2.2f)
    val cardWidthFraction = if (ratio < 0.72f) 0.70f else 0.80f
    val shape = SketchShapes.CardNeat

    CrayonReveal(play = reveal) {
        Column(
            modifier = modifier
                .fillMaxWidth(cardWidthFraction)
                .hardShadow(shape, offsetX = 2.dp, offsetY = 3.dp)
                .clip(shape)
                .background(colors.card)
                .crayonBorder(shape, colors.crayonLine.copy(alpha = 0.55f), width = 1.4.dp, seed = 19)
                .clickable(
                    enabled = bitmap != null,
                    onClickLabel = stringResource(R.string.imagegen_view),
                    onClick = onOpen,
                )
                .padding(start = 7.dp, top = 7.dp, end = 7.dp, bottom = 9.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = StudioPolaroidMaxHeight)
                    .aspectRatio(ratio)
                    .clip(SketchShapes.Small)
                    .background(colors.fieldBackground)
                    .transparencyGrid(options.transparent || bitmap?.asAndroidBitmap()?.hasAlpha() == true),
            ) {
                if (bitmap != null && versions != null) {
                    StudioVariantArtwork(bitmap, versions, variantIndex, previousIndex, onVariantChange)
                } else if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = stringResource(R.string.imagegen_image_a11y),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                // 右上角 1 键星标收藏
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .clip(SketchShapes.Chip)
                        .background(Color(0x9E14161E))
                        .clickable(
                            role = Role.Button,
                            onClickLabel = stringResource(if (favorite) R.string.gallery_unfavorite else R.string.gallery_favorite),
                            onClick = onToggleFavorite,
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (favorite) "★" else "☆",
                        modifier = Modifier.favoritePop(favorite),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (favorite) Color(0xFFFFD166) else Color.White,
                    )
                }
                // 右下角轻量格式/画幅 + 耗时角标
                val badgeParts = buildList {
                    if (options.transparent) add("PNG")
                    else if (options.aspectRatio.isNotBlank()) add(options.aspectRatio)
                    else add("2K")
                    if (seconds > 0) add("${seconds}s")
                }
                if (badgeParts.isNotEmpty()) {
                    Text(
                        text = badgeParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumbers),
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(7.dp)
                            .background(Color(0xA614161E), SketchShapes.Chip)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }

            // 拍立得下白边留白区：左尺寸/素材卡，右轻提示
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val leftMeta = buildList {
                    if (image.width > 0 && image.height > 0) add("${image.width}×${image.height}")
                    if (vaultLabels.isNotEmpty()) add(vaultLabels.joinToString(" ") { "#$it" })
                }.joinToString(" · ")
                Text(
                    text = leftMeta,
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumbers),
                    color = colors.processText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = when {
                        previousIndex != null -> stringResource(R.string.studio_variant_hold, previousIndex + 1)
                        versions != null -> stringResource(R.string.studio_variant_swipe)
                        hasOriginal -> stringResource(R.string.studio_peek_hint)
                        else -> stringResource(R.string.imagegen_polaroid_tap_hint)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.placeholder,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 作品卡下方的精简 1 排 V3 胶囊动作栏（告别旧版 5 颗大圆钮堆砌）：
 * `[圈改]` · `[作参考]` · `[重画]` · `[↓ 保存]` · `[⋯ 加入聊天 / 周刊 / 贴纸 / 素材卡 / 复制 / 删除]`
 */
@Composable
internal fun StudioArtworkActionRow(
    referenced: Boolean,
    attachedToChat: Boolean,
    canEditDraft: Boolean,
    canSubmit: Boolean,
    submitting: Boolean,
    onCircleEdit: () -> Unit,
    onToggleReference: () -> Unit,
    onRedraw: () -> Unit,
    onSave: () -> Unit,
    onSaveAs: (() -> Unit)? = null,
    onAttachToChat: () -> Unit,
    onClipToZine: () -> Unit,
    onMintSticker: () -> Unit,
    onSaveToVault: () -> Unit,
    onCopyPrompt: () -> Unit,
    onDelete: () -> Unit,
) {
    var moreOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CapsuleButton(
            text = stringResource(R.string.imagegen_action_circle_short),
            leadingIcon = AppIcons.Edit,
            tintedPaper = true,
            enabled = canSubmit,
            onClick = onCircleEdit,
        )
        CapsuleButton(
            text = stringResource(if (referenced) R.string.imagegen_as_reference_added else R.string.imagegen_as_reference),
            leadingIcon = if (referenced) AppIcons.Check else AppIcons.Image,
            selected = referenced,
            enabled = canEditDraft,
            onClick = onToggleReference,
        )
        CapsuleButton(
            text = stringResource(R.string.imagegen_redo),
            leadingIcon = AppIcons.Refresh,
            enabled = canSubmit,
            onClick = onRedraw,
        )

        Spacer(Modifier.width(2.dp))
        StudioMiniCircleAction(
            icon = AppIcons.Download,
            contentDescription = stringResource(R.string.imagegen_save),
            enabled = canEditDraft,
            seed = 31,
            onClick = onSave,
        )
        Box {
            StudioMiniCircleAction(
                icon = AppIcons.More,
                contentDescription = stringResource(R.string.imagegen_history_actions),
                enabled = canEditDraft || !submitting,
                seed = 37,
                onClick = { moreOpen = true },
            )
            AppMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                if (onSaveAs != null) AppMenuItem(stringResource(R.string.studio_save_as), AppIcons.Download) {
                    moreOpen = false
                    onSaveAs()
                }
                AppMenuItem(
                    label = stringResource(if (attachedToChat) R.string.imagegen_attach_done else R.string.imagegen_attach),
                    icon = if (attachedToChat) AppIcons.Check else AppIcons.PlusCircle,
                    onClick = {
                        moreOpen = false
                        if (!attachedToChat && !submitting) onAttachToChat()
                    },
                )
                AppMenuItem(stringResource(R.string.zine_clip_action), AppIcons.Feather) {
                    moreOpen = false
                    onClipToZine()
                }
                AppMenuItem(stringResource(R.string.sticker_mint_action), AppIcons.Sticker) {
                    moreOpen = false
                    onMintSticker()
                }
                AppMenuItem(stringResource(R.string.vault_save_as_char), AppIcons.Users) {
                    moreOpen = false
                    onSaveToVault()
                }
                AppMenuItem(stringResource(R.string.imagegen_copy_prompt), AppIcons.Copy) {
                    moreOpen = false
                    onCopyPrompt()
                }
                AppMenuItem(stringResource(R.string.action_delete), AppIcons.Trash, destructive = true) {
                    moreOpen = false
                    onDelete()
                }
            }
        }
    }
}

@Composable
private fun StudioMiniCircleAction(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    seed: Int,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .size(36.dp)
            .crayonPressable(
                shape = WobblyCircleShape,
                background = colors.card,
                onClick = onClick,
                shadow = false,
                borderWidth = SoftLineWidth,
                borderColor = if (enabled) colors.softLine else colors.divider,
                seed = seed,
                enabled = enabled,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
            modifier = Modifier.size(17.dp),
        )
    }
}

/** 生成中排线占位卡 + 卡下独立「停止」胶囊，避免与编辑下一轮草稿时的发送位混淆。 */
@Composable
internal fun StudioGeneratingCard(
    startedAt: Long,
    aspectRatio: Float,
    sketchNote: String?,
    onStop: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CrayonImageWaiting(
            startedAt = startedAt,
            sketchNote = sketchNote,
            modifier = Modifier
                .fillMaxWidth(0.76f)
                .heightIn(max = StudioPolaroidMaxHeight)
                .aspectRatio(aspectRatio.coerceIn(0.5f, 2.0f)),
        )
        CapsuleButton(
            text = stringResource(R.string.input_stop),
            leadingIcon = AppIcons.Stop,
            onClick = onStop,
        )
    }
}

/**
 * 底部精简单行工具条（与主聊天 `InputBar` 顶部签行完全对齐）：
 * 左边是高频小签（可横滑兜底超大字体）：`[画幅/设置 ⌄]` · `[素材卡]` · *(可选)* `[上一张]`；
 * 右边固定钉住 `约 ¥0.xx` 预估费用，再也不会被裁切到屏幕外。
 */
@Composable
internal fun StudioComposerToolbar(
    aspectPreset: ImageAspectPreset,
    watermark: Boolean,
    transparent: Boolean,
    canvasPanelOpen: Boolean,
    vaultCount: Int,
    showLastReference: Boolean,
    estimatedFen: Int,
    enabled: Boolean,
    onToggleCanvasPanel: () -> Unit,
    onOpenVault: () -> Unit,
    onAttachLastReference: () -> Unit,
    modifier: Modifier = Modifier,
    lastReference: Attachment? = null,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val hasCustomOptions = aspectPreset != ImageAspectPreset.AUTO || transparent || !watermark
    val chevronRotation by animateFloatAsState(
        targetValue = if (canvasPanelOpen) 180f else 0f,
        animationSpec = tween(180, easing = MotionEasing),
        label = "canvasChevron",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            ComposerChip(
                on = canvasPanelOpen || hasCustomOptions,
                modifier = Modifier.guideAnchor(GuideTarget.StudioRatio),
                onClick = onToggleCanvasPanel,
                seed = 21,
                enabled = enabled,
            ) { ink ->
                AspectRatioMiniGlyph(
                    preset = aspectPreset,
                    color = ink,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = if (aspectPreset == ImageAspectPreset.AUTO) {
                        stringResource(R.string.imagegen_ratio_auto)
                    } else {
                        aspectPreset.apiLabel
                    },
                    style = ChipTextStyle,
                    color = ink,
                    maxLines = 1,
                )
                if (transparent || !watermark) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .background(if (enabled) primary else colors.placeholder, CircleShape),
                    )
                }
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier
                        .size(13.dp)
                        .rotate(chevronRotation),
                )
            }

            ComposerChip(
                on = vaultCount > 0,
                onClick = onOpenVault,
                seed = 24,
                enabled = enabled,
            ) { ink ->
                Icon(AppIcons.Palette, contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
                Text(
                    text = if (vaultCount > 0) {
                        stringResource(R.string.imagegen_opt_vault) + " · $vaultCount"
                    } else {
                        stringResource(R.string.imagegen_opt_vault)
                    },
                    style = ChipTextStyle,
                    color = ink,
                    maxLines = 1,
                )
            }

            if (showLastReference) {
                ComposerChip(
                    on = false,
                    onClick = onAttachLastReference,
                    seed = 27,
                    enabled = enabled,
                ) { ink ->
                    val thumb = lastReference?.let { rememberAttachmentImage(it, 96) }
                    if (thumb != null) {
                        Image(thumb, null, Modifier.size(18.dp).clip(SketchShapes.Chip), contentScale = ContentScale.Crop)
                    } else {
                        Icon(AppIcons.StackedImages, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
                    }
                    Text(
                        text = stringResource(R.string.imagegen_reference_last),
                        style = ChipTextStyle,
                        color = ink,
                        maxLines = 1,
                    )
                }
            }
        }

        // 右端常驻预估费用
        Text(
            text = if (estimatedFen < 0) stringResource(R.string.image_cost_unknown)
            else stringResource(R.string.imagegen_est_cost, estimatedFen / 100.0),
            style = MaterialTheme.typography.labelMedium.merge(TabularNumbers),
            color = colors.processText,
            maxLines = 1,
        )
    }
}

/**
 * 可视化「画幅与画面设置」展开面板（与主聊天 `ThinkingPanel` 共用 `InputPanel` 纸卡壳）：
 * - 3×2 可视化比例卡片（真实按比例画出小画框，一眼看懂竖屏手账/壁纸/横图）；
 * - 两个清爽的 `AppSwitch` 开关行：原生透明贴纸 + 去除 AI 水印。
 */
@Composable
internal fun StudioCanvasSettingsPanel(
    visible: Boolean,
    aspectPreset: ImageAspectPreset,
    watermark: Boolean,
    transparent: Boolean,
    enabled: Boolean,
    onSelectAspect: (ImageAspectPreset) -> Unit,
    onWatermarkChange: (Boolean) -> Unit,
    onTransparentChange: (Boolean) -> Unit,
    transparencySupported: Boolean = true,
    watermarkHighlight: Int = 0,
    onHighlightFinished: () -> Unit = {},
) {
    val colors = LocalChatColors.current
    val haptic = LocalHapticFeedback.current
    val presets = ImageAspectPreset.entries

    InputPanel(visible = visible) {
        PageGuide(TourChapter.CANVAS, ready = watermarkHighlight == 0)
        PanelSectionTitle(text = stringResource(R.string.imagegen_canvas_section_ratio), modifier = Modifier.guideAnchor(GuideTarget.CanvasRatio))
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.chunked(3).forEachIndexed { rowIdx, rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowPresets.forEachIndexed { colIdx, preset ->
                        AspectPresetCard(
                            preset = preset,
                            selected = preset == aspectPreset,
                            enabled = enabled,
                            seed = 61 + rowIdx * 11 + colIdx * 3,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectAspect(preset)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        DashedDivider()
        Spacer(Modifier.height(12.dp))

        PanelSectionTitle(text = stringResource(R.string.imagegen_canvas_section_output))
        Spacer(Modifier.height(6.dp))

        CanvasToggleRow(
            modifier = Modifier.guideAnchor(GuideTarget.CanvasSticker),
            title = stringResource(R.string.imagegen_opt_transparent),
            subtitle = stringResource(if (transparencySupported) R.string.imagegen_canvas_opt_transparent_hint else R.string.media_err_transparent_model),
            checked = transparent && transparencySupported,
            enabled = enabled && transparencySupported,
            onCheckedChange = { on ->
                haptic.performToggle(on)
                onTransparentChange(on)
            },
        )
        CanvasToggleRow(
            modifier = Modifier.guideAnchor(GuideTarget.CanvasWatermark).then(if (watermarkHighlight > 0) {
                // Let InputPanel finish its 200 ms expansion before aligning both nested scroll containers.
                Modifier.pulseSettingIntoView(watermarkHighlight, settleMillis = 240, onFinished = onHighlightFinished)
            } else Modifier),
            title = stringResource(R.string.imagegen_canvas_opt_no_watermark),
            subtitle = stringResource(R.string.imagegen_canvas_opt_no_watermark_hint),
            checked = !watermark,
            enabled = enabled,
            onCheckedChange = { noWatermark ->
                haptic.performToggle(noWatermark)
                onWatermarkChange(!noWatermark)
            },
        )
    }
}

@Composable
private fun AspectPresetCard(
    preset: ImageAspectPreset,
    selected: Boolean,
    enabled: Boolean,
    seed: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val title = if (preset == ImageAspectPreset.AUTO) {
        stringResource(R.string.imagegen_ratio_short_auto)
    } else {
        preset.apiLabel
    }
    val sub = stringResource(
        when (preset) {
            ImageAspectPreset.AUTO -> R.string.imagegen_ratio_sub_auto
            ImageAspectPreset.SQUARE_1_1 -> R.string.imagegen_ratio_sub_1_1
            ImageAspectPreset.PORTRAIT_3_4 -> R.string.imagegen_ratio_sub_3_4
            ImageAspectPreset.WALLPAPER_9_16 -> R.string.imagegen_ratio_sub_9_16
            ImageAspectPreset.LANDSCAPE_4_3 -> R.string.imagegen_ratio_sub_4_3
            ImageAspectPreset.LANDSCAPE_16_9 -> R.string.imagegen_ratio_sub_16_9
        },
    )
    val ink = when {
        !enabled -> colors.placeholder
        selected -> colors.sayText
        else -> MaterialTheme.colorScheme.onSurface
    }

    Column(
        modifier = modifier
            .crayonPressable(
                shape = SketchShapes.Small,
                background = if (selected) colors.capsuleSelected else colors.fieldBackground.copy(alpha = 0.55f),
                onClick = onClick,
                shadow = false,
                borderWidth = if (selected) 1.6.dp else 1.dp,
                borderColor = if (selected) primary else colors.outline,
                wobble = 0.45f,
                seed = seed,
                enabled = enabled,
            )
            .padding(vertical = 9.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        AspectRatioMiniGlyph(
            preset = preset,
            color = if (selected) primary else ink.copy(alpha = 0.78f),
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            color = ink,
            maxLines = 1,
        )
        Text(
            text = sub,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) colors.sayText.copy(alpha = 0.85f) else colors.processText,
            maxLines = 1,
        )
    }
}

@Composable
private fun CanvasToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = if (enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = colors.processText,
            )
        }
        AppSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** 按真实画幅比例绘制的小画框图标（`AUTO` 用虚线小框表示自适应）。 */
@Composable
internal fun AspectRatioMiniGlyph(
    preset: ImageAspectPreset,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val strokePx = (size.minDimension * 0.11f).coerceIn(1.3.dp.toPx(), 2.dp.toPx())
        val maxSpan = size.minDimension - strokePx * 1.4f
        val (wFrac, hFrac) = when (preset) {
            ImageAspectPreset.AUTO -> 0.86f to 0.86f
            ImageAspectPreset.SQUARE_1_1 -> 0.84f to 0.84f
            ImageAspectPreset.PORTRAIT_3_4 -> 0.70f to 0.94f
            ImageAspectPreset.WALLPAPER_9_16 -> 0.56f to 0.98f
            ImageAspectPreset.LANDSCAPE_4_3 -> 0.94f to 0.70f
            ImageAspectPreset.LANDSCAPE_16_9 -> 0.98f to 0.56f
        }
        val rw = maxSpan * wFrac
        val rh = maxSpan * hFrac
        val left = (size.width - rw) / 2f
        val top = (size.height - rh) / 2f
        val corner = CornerRadius((size.minDimension * 0.14f).coerceAtLeast(2.dp.toPx()))
        val stroke = if (preset == ImageAspectPreset.AUTO) {
            Stroke(
                width = strokePx,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(strokePx * 2.2f, strokePx * 1.6f)),
            )
        } else {
            Stroke(width = strokePx)
        }
        drawRoundRect(
            color = color,
            topLeft = Offset(left, top),
            size = Size(rw, rh),
            cornerRadius = corner,
            style = stroke,
        )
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

// ══════════════════════════════════════════════════════════
//  Compose Previews（供真机/侧边栏实时检视视觉效果）
// ══════════════════════════════════════════════════════════

@Composable
private fun rememberPreviewDrawableBitmap(resId: Int): ImageBitmap? {
    val resources = LocalContext.current.resources
    return remember(resources, resId) {
        runCatching { BitmapFactory.decodeResource(resources, resId)?.asImageBitmap() }.getOrNull()
    }
}

@Composable
private fun rememberPreviewAttachment(resId: Int, name: String): Attachment {
    val resources = LocalContext.current.resources
    return remember(resources, resId) {
        val bytes = resources.openRawResource(resId).use { it.readBytes() }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        Attachment(
            kind = Attachment.Kind.IMAGE,
            name = name,
            mime = "image/webp",
            data = Base64.encodeToString(bytes, Base64.NO_WRAP),
            width = opts.outWidth.coerceAtLeast(1024),
            height = opts.outHeight.coerceAtLeast(1024),
        )
    }
}

@Preview(name = "Image Studio Empty · Day", locale = "zh", widthDp = 390, heightDp = 844)
@Preview(name = "Image Studio Empty · Night", locale = "zh", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ImageStudioEmptyPreview() {
    SimpleChatTheme {
        val painter = rememberPreviewDrawableBitmap(R.drawable.assistant_avatar_painter)
        val inspirations = listOf(
            StudioInspiration("画「阿烈」在暖黄台灯下的窗边喝热可可，手账蜡笔水彩风", ImageAspectPreset.PORTRAIT_3_4, PostcardScene.Cocoa, "阿烈"),
            StudioInspiration("为本周手账周刊画一张雨后森林小屋的温暖封面插画", ImageAspectPreset.LANDSCAPE_4_3, PostcardScene.Cover, "雨后森林"),
            StudioInspiration("雨夜霓虹街头，一只橘猫安静地坐在透明雨伞下", ImageAspectPreset.SQUARE_1_1, PostcardScene.Cat),
        )
        Box(Modifier.fillMaxSize().paper()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 136.dp, bottom = 128.dp),
                contentAlignment = Alignment.Center,
            ) {
                StudioEmptyState(inspirations = inspirations, onPickInspiration = {})
            }
            ImageStudioTopBar(
                painterAvatar = painter,
                studioLabel = "阿烈画室",
                artworkCount = 0,
                onBack = {},
                onOpenHistory = {},
                onNewConversation = {},
                historyEnabled = true,
                newChatEnabled = true,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            ComposerBottomFade(modifier = Modifier.align(Alignment.BottomCenter))
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
            ) {
                StudioComposerToolbar(
                    aspectPreset = ImageAspectPreset.AUTO,
                    watermark = true,
                    transparent = false,
                    canvasPanelOpen = false,
                    vaultCount = 0,
                    showLastReference = false,
                    estimatedFen = 23,
                    enabled = true,
                    onToggleCanvasPanel = {},
                    onOpenVault = {},
                    onAttachLastReference = {},
                )
                ConversationComposer(
                    value = TextFieldValue(""),
                    onValueChange = {},
                    placeholder = "描述想要的画面",
                    leading = { ChatComposerAttachButton(expanded = false, onClick = {}) },
                    trailing = { ChatComposerSendButton(stopping = false, enabled = false, onClick = {}) },
                )
            }
        }
    }
}

@Preview(name = "Image Studio Active · Day", locale = "zh", widthDp = 390, heightDp = 844)
@Preview(name = "Image Studio Active · Night", locale = "zh", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ImageStudioActivePreview() {
    SimpleChatTheme {
        val painter = rememberPreviewDrawableBitmap(R.drawable.assistant_avatar_painter)
        val sampleArt = rememberPreviewAttachment(R.drawable.assistant_avatar_night, "art-1.webp")
        val sampleRef = rememberPreviewAttachment(R.drawable.assistant_avatar_default, "ref-1.webp")
        Box(Modifier.fillMaxSize().paper()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 16.dp, end = 16.dp, top = 136.dp, bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StudioUserTurnBubble(
                    text = "把图1画成趴在木桌上打盹的夜间手账水彩风",
                    options = ImageOptions.fromPreset(ImageAspectPreset.SQUARE_1_1, watermark = false),
                    vaultLabels = listOf("阿烈"),
                    referenceNote = "参考了附件图",
                    referenceImages = listOf(sampleRef),
                    enabled = true,
                    onOpenReferences = { _, _ -> },
                    onReuse = {},
                    onCopyPrompt = {},
                    onDelete = {},
                )
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    StudioPolaroidCard(
                        image = sampleArt,
                        options = ImageOptions.fromPreset(ImageAspectPreset.SQUARE_1_1, watermark = false),
                        seconds = 11,
                        vaultLabels = listOf("阿烈"),
                        favorite = true,
                        hasOriginal = true,
                        reveal = false,
                        onOpen = {},
                        onToggleFavorite = {},
                    )
                    StudioArtworkActionRow(
                        referenced = false,
                        attachedToChat = false,
                        canEditDraft = true,
                        canSubmit = true,
                        submitting = false,
                        onCircleEdit = {},
                        onToggleReference = {},
                        onRedraw = {},
                        onSave = {},
                        onAttachToChat = {},
                        onClipToZine = {},
                        onMintSticker = {},
                        onSaveToVault = {},
                        onCopyPrompt = {},
                        onDelete = {},
                    )
                }
            }
            ImageStudioTopBar(
                painterAvatar = painter,
                studioLabel = "阿烈画室",
                artworkCount = 2,
                onBack = {},
                onOpenHistory = {},
                onNewConversation = {},
                historyEnabled = true,
                newChatEnabled = true,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            ComposerBottomFade(modifier = Modifier.align(Alignment.BottomCenter))
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
            ) {
                StudioComposerToolbar(
                    aspectPreset = ImageAspectPreset.PORTRAIT_3_4,
                    watermark = false,
                    transparent = false,
                    canvasPanelOpen = false,
                    vaultCount = 1,
                    showLastReference = true,
                    estimatedFen = 28,
                    enabled = true,
                    onToggleCanvasPanel = {},
                    onOpenVault = {},
                    onAttachLastReference = {},
                )
                ConversationComposer(
                    value = TextFieldValue(""),
                    onValueChange = {},
                    placeholder = "描述想要的画面",
                    leading = { ChatComposerAttachButton(expanded = false, onClick = {}) },
                    trailing = { ChatComposerSendButton(stopping = false, enabled = false, onClick = {}) },
                )
            }
        }
    }
}

@Preview(name = "Image Studio Canvas & Refs · Day", locale = "zh", widthDp = 390, heightDp = 844)
@Composable
private fun ImageStudioControlsPreview() {
    SimpleChatTheme {
        val painter = rememberPreviewDrawableBitmap(R.drawable.assistant_avatar_painter)
        val ref1 = rememberPreviewAttachment(R.drawable.assistant_avatar_1, "ref-1.webp")
        val ref2 = rememberPreviewAttachment(R.drawable.assistant_avatar_2, "ref-2.webp")
        val sampleCard = VaultCard(id = "v1", kind = VaultCardKind.CHARACTER, name = "阿烈", note = "暖棕狼")
        Box(Modifier.fillMaxSize().paper()) {
            ImageStudioTopBar(
                painterAvatar = painter,
                studioLabel = "阿烈画室",
                artworkCount = 0,
                onBack = {},
                onOpenHistory = {},
                onNewConversation = {},
                historyEnabled = true,
                newChatEnabled = true,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            StudioFloatingToast(
                text = "已加入参考图 · 图2",
                error = false,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 136.dp),
            )
            ComposerBottomFade(modifier = Modifier.align(Alignment.BottomCenter))
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
            ) {
                StudioCanvasSettingsPanel(
                    visible = true,
                    aspectPreset = ImageAspectPreset.PORTRAIT_3_4,
                    watermark = false,
                    transparent = true,
                    enabled = true,
                    onSelectAspect = {},
                    onWatermarkChange = {},
                    onTransparentChange = {},
                )
                Spacer(Modifier.height(6.dp))
                StudioComposerToolbar(
                    aspectPreset = ImageAspectPreset.PORTRAIT_3_4,
                    watermark = false,
                    transparent = true,
                    canvasPanelOpen = true,
                    vaultCount = 1,
                    showLastReference = false,
                    estimatedFen = 33,
                    enabled = true,
                    onToggleCanvasPanel = {},
                    onOpenVault = {},
                    onAttachLastReference = {},
                )
                ConversationComposer(
                    value = TextFieldValue("把图1的小狼画成 Q 版贴纸"),
                    onValueChange = {},
                    placeholder = "描述怎么改",
                    header = {
                        ReferenceStrip(
                            images = listOf(ref1, ref2),
                            keep = true,
                            enabled = true,
                            onKeepChange = {},
                            onOpen = {},
                            onRemove = {},
                            onAdd = {},
                            onCite = {},
                            anchorLocked = true,
                            onUnlockAnchor = {},
                            vaultCards = listOf(sampleCard),
                            onRemoveVaultCard = {},
                        )
                    },
                    leading = { ChatComposerAttachButton(expanded = false, onClick = {}) },
                    trailing = { ChatComposerSendButton(stopping = false, enabled = true, onClick = {}) },
                )
            }
        }
    }
}
