package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.lerp
import kotlin.math.roundToInt
import com.simplechat.app.ui.common.rememberMotionEnabled
import android.content.res.Configuration
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AdventureCompass
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.DarkAvatarFilterSoft
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

/** demo `.namepill` 的 `border-radius: 14px 16px 13px 17px`。 */
private val NamePillShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 17.dp to 17.dp)

/** 头像直径（demo `.who .ava` 是 76dp；这里放大了，更醒目）。 */
private val AvatarSize = 104.dp

/**
 * 对话页顶栏（demo 的 `.top`）：左 ☰ 历史；中间助手头像 + 名字胶囊；右 更多（含语音聊天）。
 *
 * **浮在消息列表上面**：背景是纸色往下渐隐（上 78% 实色），正文滚上去会从它底下化开。
 * 本身不拦触摸 —— 只有几个按钮可点，渐隐那一截底下的消息照样点得到。
 *
 * 点头像或名字恢复完整头像，沉浸模式下多显示一个奇遇入口。
 */
@Composable
fun ChatTopBar(
    profile: AssistantProfile,
    onMenu: () -> Unit,
    onOpenCard: () -> Unit,
    onVoiceChat: () -> Unit,
    onNewChat: () -> Unit,
    onGenerateImage: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSettingsAssistant: (() -> Unit)? = null,
    engineerMode: Boolean = false,
    onOpenMessageIndex: (() -> Unit)? = null,
    hasMessages: Boolean = false,
    readingHistory: Boolean = false,
    activity: PortraitActivity = PortraitActivity.Idle,
    journalUnread: Boolean = false,
    onOpenJournal: () -> Unit = {},
    onAvatarExpand: () -> Unit = {},
    onOpenStickyNotes: (() -> Unit)? = null,
    onAvatarMenuOpenChange: (Boolean) -> Unit = {},
    onMoreMenuOpenChange: (Boolean) -> Unit = {},
    onOpenAdventure: (() -> Unit)? = null,
    adventurePlaying: Boolean = false,
    adventureTurns: Int? = null,
) {
    val colors = LocalChatColors.current
    val bg = colors.pageBackground
    val motion = rememberMotionEnabled()
    var hubOpen by remember { mutableStateOf(false) }
    val spread = remember(hubOpen) { Animatable(0f) }
    val openHub = {
        onAvatarExpand()
        hubOpen = true
    }
    val compact = !hubOpen && (readingHistory || LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE)
    val fold by animateFloatAsState(
        if (compact) 1f else 0f, if (motion) tween(220) else snap(), label = "portrait_fold",
    )
    val expandedSize by animateDpAsState(
        if (hasMessages && !hubOpen) 72.dp else AvatarSize, if (motion) tween(220) else snap(), label = "portrait_size",
    )
    val avatarSize = lerp(expandedSize, 46.dp, fold)
    var moreOpen by remember { mutableStateOf(false) }
    val latestOnAvatarMenuOpenChange by rememberUpdatedState(onAvatarMenuOpenChange)
    val latestOnMoreMenuOpenChange by rememberUpdatedState(onMoreMenuOpenChange)
    SideEffect {
        latestOnAvatarMenuOpenChange(hubOpen)
        latestOnMoreMenuOpenChange(moreOpen)
    }
    DisposableEffect(Unit) {
        onDispose {
            latestOnAvatarMenuOpenChange(false)
            latestOnMoreMenuOpenChange(false)
        }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                // 菜单覆盖对话时只延长纸面，不改变消息列表的内容边距和阅读位置。
                val paper = (spread.value * 3f).coerceAtMost(1f)
                val cover = size.height + 152.dp.toPx() * paper
                drawRect(
                    Brush.verticalGradient(
                        0f to bg,
                        (.78f + .1f * paper) to bg,
                        1f to bg.copy(alpha = 0f),
                        endY = cover,
                    ),
                    size = size.copy(height = cover),
                )
            }
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = lerp(22.dp, 15.dp, fold)),
    ) {
        TopBarCircleButton(
            icon = AppIcons.MenuShort,
            contentDescription = stringResource(R.string.topbar_history),
            onClick = onMenu,
            modifier = Modifier.align(Alignment.TopStart).padding(top = 8.dp).guideAnchor(GuideTarget.History),
        )

        // 共用同一对可点击控件，折起时把名牌从头像下沿移到右边。
        Layout(
            modifier = Modifier.align(Alignment.TopCenter)
                .padding(start = 52.dp, end = lerp(52.dp, 104.dp, fold))
                .padding(top = lerp(12.dp, 7.dp, fold)),
            content = {
                val dark = LocalIsDarkTheme.current
                val unreadLabel = stringResource(R.string.journal_unread)
                Box(Modifier.guideAnchor(GuideTarget.Avatar).semantics {
                    if (journalUnread) stateDescription = unreadLabel
                }) {
                    Crossfade(targetState = engineerMode, label = "topbar_engineer_avatar") { isEngineer ->
                        if (isEngineer) {
                            Box(
                                modifier = Modifier
                                    .size(avatarSize)
                                    .crayonPressable(
                                        shape = CircleShape,
                                        background = colors.pageBackground,
                                        onClick = openHub,
                                        borderWidth = 2.4.dp,
                                        seed = 11,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .paper(colors.pageBackground)
                                        .padding(4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.settings_assistant_engineer),
                                        contentDescription = stringResource(R.string.settings_assistant_title),
                                        contentScale = ContentScale.Fit,
                                        colorFilter = if (dark) DarkAvatarFilterSoft else null,
                                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                                    )
                                }
                            }
                        } else {
                            ChatPortrait(profile, activity, avatarSize, openHub, allowWink = !hasMessages && !compact && !hubOpen)
                        }
                    }
                    if (journalUnread) {
                        JournalDot(Modifier.align(Alignment.TopEnd).offset(x = -avatarSize * .08f, y = avatarSize * .06f))
                    }
                    if (hubOpen) {
                        AvatarActions(
                            ready = fold == 0f && expandedSize == AvatarSize,
                            spread = spread,
                            unread = journalUnread,
                            onDismiss = { hubOpen = false },
                            onProfile = onOpenCard,
                            onJournal = onOpenJournal,
                            onDraw = onGenerateImage,
                            onAdventure = onOpenAdventure,
                            adventurePlaying = adventurePlaying,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .crayonPressable(
                            shape = NamePillShape,
                            background = colors.card,
                            onClick = openHub,
                            borderWidth = 1.8.dp,
                            seed = 5,
                            shadowX = 2.dp,
                            shadowY = 3.dp,
                        )
                        .padding(horizontal = 13.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).widthIn(max = 150.dp),
                    )
                    if (adventureTurns != null && onOpenAdventure != null && fold == 0f && !hubOpen) {
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = if (adventurePlaying) stringResource(R.string.adventure_ui_progress, adventureTurns)
                                else stringResource(R.string.adventure_ui_review),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = AdventureInk,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(AdventureHoney)
                                .clickable(onClick = onOpenAdventure)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            },
        ) { measurables, constraints ->
            val avatar = measurables[0].measure(constraints.copy(minWidth = 0, minHeight = 0))
            val gap = 8.dp.roundToPx()
            val nameWidth = constraints.maxWidth - ((avatar.width + gap) * fold).roundToInt()
            val name = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = nameWidth.coerceAtLeast(0)))
            val w = constraints.maxWidth
            val expandedY = avatar.height - 10.dp.roundToPx()
            val nameY = (expandedY * (1 - fold) + (avatar.height - name.height) * .5f * fold).roundToInt()
            layout(w, maxOf(avatar.height, name.height + nameY).coerceAtMost(constraints.maxHeight)) {
                avatar.placeRelative(((w - avatar.width - (name.width + gap) * fold) / 2).roundToInt(), 0)
                name.placeRelative(((w - name.width + (avatar.width + gap) * fold) / 2).roundToInt(), nameY)
            }
        }

        Row(
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TopBarCircleButton(
                AppIcons.MessageSquarePlus, stringResource(R.string.topbar_new_chat), onNewChat,
                modifier = Modifier.guideAnchor(GuideTarget.NewChat),
            )
            Box {
                TopBarCircleButton(AppIcons.More, stringResource(R.string.topbar_more), onClick = { moreOpen = true },
                    modifier = Modifier.guideAnchor(GuideTarget.More))
                AppMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }, width = 184.dp) {
                    AppMenuItem(stringResource(R.string.voice_chat), AppIcons.Phone) {
                        moreOpen = false
                        onVoiceChat()
                    }
                    if (onOpenMessageIndex != null) {
                        AppMenuItem(stringResource(R.string.chat_index_branches), AppIcons.ListChecks) {
                            moreOpen = false
                            onOpenMessageIndex()
                        }
                    }
                    if (onOpenStickyNotes != null) {
                        AppMenuItem(stringResource(R.string.sticky_board_title), AppIcons.Pin) {
                            moreOpen = false
                            onOpenStickyNotes()
                        }
                    }
                    if (onOpenSettingsAssistant != null) {
                        AppMenuItem(
                            label = stringResource(R.string.settings_assistant_title),
                            icon = AppIcons.WrenchScrewdriver,
                            onClick = {
                                moreOpen = false
                                onOpenSettingsAssistant()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun JournalDot(modifier: Modifier) {
    Spacer(modifier.size(13.dp).background(Color(0xFFDC5445), CircleShape)
        .border(2.dp, LocalChatColors.current.card, CircleShape))
}

private val StickerEase = CubicBezierEasing(.32f, .38f, .34f, 1.28f)

@Composable
private fun AvatarActions(
    ready: Boolean,
    spread: Animatable<Float, AnimationVector1D>,
    unread: Boolean,
    onDismiss: () -> Unit,
    onProfile: () -> Unit,
    onJournal: () -> Unit,
    onDraw: () -> Unit,
    onAdventure: (() -> Unit)?,
    adventurePlaying: Boolean,
) {
    val motion = rememberMotionEnabled()
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(ready, closing, motion) {
        if (closing) {
            if (motion && spread.value > 0f) {
                spread.animateTo(0f, tween((170 * spread.value).roundToInt(), easing = LinearEasing))
            }
            onDismiss()
        } else if (ready) {
            if (motion) spread.animateTo(1f, tween(384, easing = LinearEasing))
            else spread.snapTo(1f)
        }
    }

    fun select(action: () -> Unit) {
        if (closing) return
        closing = true
        onDismiss()
        action()
    }

    // 还原头像期间也由 Popup 接管返回键及外部点击。上方额外留出圆钮飞出时的弧线空间。
    val offset = with(LocalDensity.current) { 66.dp.roundToPx() }
    Popup(
        alignment = Alignment.TopCenter,
        offset = IntOffset(0, offset),
        onDismissRequest = { closing = true },
        properties = PopupProperties(focusable = true),
    ) {
        val four = onAdventure != null
        Row(
            Modifier.width(if (four) 344.dp else 318.dp).pointerInput(Unit) {
                detectTapGestures { closing = true }
            }.padding(start = 6.dp, top = 30.dp, end = 6.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (!ready) return@Row
            val slot = if (four) Modifier.weight(1f) else Modifier.width(88.dp)
            AvatarAction(AppIcons.Users, stringResource(R.string.journal_profile), Color(0xFFF7D5A4),
                slot, side = -1f, progress = { spread.value }) { select(onProfile) }
            AvatarAction(AppIcons.JournalBook, stringResource(R.string.journal_button), Color(0xFFBBDDC7),
                slot, side = if (four) -1f / 3f else 0f, progress = { spread.value }, unread = unread) { select(onJournal) }
            if (onAdventure != null) {
                AvatarAction(
                    AppIcons.AdventureCompass,
                    stringResource(if (adventurePlaying) R.string.adventure_ui_guide else R.string.adventure_ui_label),
                    AdventureHoney, slot, side = 1f / 3f, progress = { spread.value },
                ) { select(onAdventure) }
            }
            AvatarAction(AppIcons.Brush, stringResource(R.string.journal_draw), Color(0xFFBBDCF2),
                slot, side = 1f, progress = { spread.value }) { select(onDraw) }
        }
    }
}

@Composable
private fun AvatarAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier,
    side: Float,
    progress: () -> Float,
    unread: Boolean = false,
    onClick: () -> Unit,
) {
    // 中间的入口先落，两个侧钮依次晚 32ms。
    val delay = when (side) {
        -1f -> .1f
        1f -> .2f
        else -> 0f
    }
    fun phase() = (progress() * 1.2f - delay).coerceIn(0f, 1f)
    val drop = if (delay == 0f) 52.dp else 0.dp
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) side else -side
    val sticker = modifier.padding(top = drop).graphicsLayer {
        val t = phase()
        val remaining = 1f - StickerEase.transform(t)
        transformOrigin = TransformOrigin(.5f, 28.dp.toPx() / size.height)
        translationX = -direction * 109.dp.toPx() * remaining
        translationY = -(drop + 18.dp).toPx() * remaining
        if (side != 0f) translationY -= 12.dp.toPx() * 4f * t * (1f - t)
        rotationZ = (if (side == 0f) -7f else direction * 14f) * remaining
        scaleX = 1f - .62f * remaining
        scaleY = scaleX
        alpha = (t * 4f).coerceAtMost(1f)
    }
    val colors = LocalChatColors.current
    Column(sticker, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(56.dp).crayonPressable(CircleShape, tint, { if (phase() > .12f) onClick() }, seed = 23),
            contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(26.dp), tint = Color(0xFF39312B))
            if (unread) JournalDot(Modifier.align(Alignment.TopEnd))
        }
        Text(label, modifier = Modifier.graphicsLayer {
            alpha = ((phase() - .42f) * 2.4f).coerceIn(0f, 1f)
            translationY = -6.dp.toPx() * (1f - alpha)
        }.clickable { if (phase() > .42f) onClick() }.background(colors.card, RoundedCornerShape(18.dp))
            .border(1.dp, colors.outline, RoundedCornerShape(18.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
