package com.simplechat.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.animation.core.snap
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.ui.common.rememberMotionEnabled
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import android.view.View
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.MotionDurationMs
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * 当前页面 / 标签是否处于前台活跃态。
 *
 * Keep-Alive 隐藏态与被全屏浮层（周刊 / 抽屉 / 媒体页 / 语音页）遮盖时为 `false`，
 * 供各页面暂停 `BackHandler` 与非必要轮询。
 */
val LocalTabActive = compositionLocalOf { true }

/**
 * 底部浮层标签栏向内容区传递的布局期留白高度（px，含系统导航栏）。
 *
 * 通过稳定的状态容器传递，子页面只在测量 / 布局阶段读取 [insetPx]，避免状态更新触发整页重组。
 */
@Stable
internal class BottomTabInsetState {
    var insetPx by mutableIntStateOf(0)
    var tabsShown by mutableStateOf(true)
}

internal val LocalBottomTabInset = staticCompositionLocalOf { BottomTabInsetState() }

/**
 * 底层页面是否应屏蔽输入法（IME）高度响应。
 *
 * 当全屏搜索页、全屏周刊或侧拉抽屉覆盖在聊天页上方时置为 `true`，
 * 避免不可见的底层聊天页在背后跟着键盘逐帧重排与滚动。
 */
@Stable
internal class ImeSuppressedState {
    var suppressed by mutableStateOf(false)
}

internal val LocalImeSuppressed = staticCompositionLocalOf { ImeSuppressedState() }

/**
 * 页面标签（design/REDESIGN.md「导航」）。底部标签栏只显示四个：聊天、记忆、打卡、更多。
 *
 * [CHAT] 与 [IMAGE] 是**同一个对话页**的两种状态：生图就是对话页里的生图面板，
 * 切过去不重建对话页，输入框里的草稿、滚动位置都还在。见 [page]。
 * [IMAGE] 不在底部标签栏里 —— 生图面板从对话页右上角「⋯」菜单进入，这里只是它的状态。
 */
internal enum class RootTab(@StringRes val labelRes: Int, val icon: () -> ImageVector) {
    CHAT(R.string.tab_chat, { AppIcons.TabChat }),
    MEMORY(R.string.tab_memory, { AppIcons.TabMemory }),
    MEDICATION(R.string.tab_medication, { AppIcons.TabMedication }),
    IMAGE(R.string.tab_image, { AppIcons.TabImage }),
    MORE(R.string.tab_more, { AppIcons.TabMore }),
    ;

    /** 实际显示哪一页：生图标签显示的还是对话页（打开了生图面板）。 */
    val page: RootTab get() = if (this == IMAGE) CHAT else this
}

/**
 * 软键盘是否弹着。
 *
 * 优先使用 Compose 的 [WindowInsets.isImeVisible]（内部由系统 Insets 回调驱动）。
 * 为兼容窗口退回 `decorFitsSystemWindows`（系统直接缩窄内容区、在半路消费 IME inset）的机型/模拟器，
 * 额外通过轻量 [View.OnLayoutChangeListener] 仅在视图垂直边界真正变化时读取一次根窗口原始 inset，
 * 既不覆盖 `AndroidComposeView` 自身的 `OnApplyWindowInsetsListener`，也不像 `OnGlobalLayoutListener`
 * 那样在每次滚动或局部重排时全树触发。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberKeyboardVisible(): Boolean {
    val fromCompose = WindowInsets.isImeVisible
    val view = LocalView.current
    var fromWindow by remember(view) { mutableStateOf(false) }
    DisposableEffect(view) {
        fun refreshFromRootInsets() {
            fromWindow = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        val listener = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom != oldBottom || top != oldTop) {
                refreshFromRootInsets()
            }
        }
        view.addOnLayoutChangeListener(listener)
        refreshFromRootInsets()
        onDispose { view.removeOnLayoutChangeListener(listener) }
    }
    LaunchedEffect(view, fromCompose) {
        if (!fromCompose && fromWindow) {
            fromWindow = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
    }
    return fromCompose || fromWindow
}

/** 标签栏本体高度（不含系统导航栏）。 */
internal val TabBarHeight = 56.dp

/** 底栏展示的四个主标签（生图入口在对话页菜单里，不占底栏位置）。 */
private val VisibleRootTabs = RootTab.entries.filter { it != RootTab.IMAGE }

/**
 * 合成单一底部留白像素：`max(底栏高度, 导航栏高度, 未被屏蔽的输入法高度)`。
 *
 * 仅在测量 / 布局阶段调用，确保键盘动画与底栏进出期零重组、零双层叠加弹跳。
 */
internal fun Density.effectiveBottomInsetPx(
    bottomTabInset: BottomTabInsetState,
    imeSuppressed: ImeSuppressedState,
    navBars: WindowInsets,
    ime: WindowInsets,
): Int {
    val tabPx = bottomTabInset.insetPx
    val navPx = navBars.getBottom(this)
    val imePx = if (imeSuppressed.suppressed) 0 else ime.getBottom(this)
    return maxOf(tabPx, navPx, imePx)
}

/**
 * 在测量 / 布局阶段为内容底部让出 [bottomInsetPx] 像素留白，不触发组合期重组。
 */
internal fun Modifier.bottomInsetPadding(
    bottomInsetPx: Density.() -> Int,
): Modifier = layout { measurable, constraints ->
    val bottom = bottomInsetPx().coerceAtLeast(0)
    val placeable = measurable.measure(constraints.offset(vertical = -bottom))
    val width = constraints.constrainWidth(placeable.width)
    val height = constraints.constrainHeight(placeable.height + bottom)
    layout(width, height) {
        placeable.placeRelative(0, 0)
    }
}

/**
 * 标签栏：纸面底、顶上一道细线；只有图标，选中的那个变成墨色、下面一道主题色蜡笔短线。
 *
 * 图标本身已经是蜡笔描边（见 [AppIcons]），这里不再加别的装饰。
 * 文字只给读屏用 —— demo 就是纯图标，几个图标的含义足够直白。
 */
@Composable
internal fun RootTabBar(
    selected: RootTab,
    onSelect: (RootTab) -> Unit,
    modifier: Modifier = Modifier,
    moreHasNotice: Boolean = false,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .paper()
            .navigationBarsPadding(),
    ) {
        if (selected == RootTab.CHAT) {
            DashedDivider(Modifier.align(Alignment.TopCenter).widthIn(max = Space.ContentMaxWidth).padding(horizontal = Space.Screen))
        } else {
            HorizontalDivider(thickness = 2.dp, color = LocalChatColors.current.outline)
        }
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxWidth()
                .height(TabBarHeight)
                .padding(horizontal = 12.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 画室从头像菜单进入，底部保留四个标签
            VisibleRootTabs.forEach { tab ->
                TabButton(tab, selected = tab == selected, hasNotice = tab == RootTab.MORE && moreHasNotice) { onSelect(tab) }
            }
        }
    }
}

@Composable
private fun TabButton(tab: RootTab, selected: Boolean, hasNotice: Boolean, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    val tint by animateColorAsState(
        targetValue = if (selected) colors.sayText else colors.inactiveTab,
        animationSpec = tween(MotionDurationMs, easing = MotionEasing),
        label = "tabTint",
    )
    val memoryTarget = LocalMemoryTarget.current
    val mark = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (rememberMotionEnabled()) tween(MotionDurationMs, easing = MotionEasing) else snap(),
        label = "tabMark",
    )
    Column(
        modifier = Modifier
            .size(width = 58.dp, height = 48.dp)
            .then(when (tab) {
                RootTab.CHAT -> Modifier.guideAnchor(GuideTarget.Chat)
                RootTab.MEMORY -> Modifier.guideAnchor(GuideTarget.Memory)
                RootTab.MEDICATION -> Modifier.guideAnchor(GuideTarget.CheckIn)
                RootTab.MORE -> Modifier.guideAnchor(GuideTarget.Settings)
                else -> Modifier
            })
            .clip(RoundedCornerShape(14.dp))
            .semantics { this.selected = selected }
            .crayonPressable(RoundedCornerShape(14.dp), Color.Transparent, onClick,
                shadow = false, borderWidth = 0.dp, role = Role.Tab),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            if (tab == RootTab.MEMORY && memoryTarget != null) {
                Modifier.onGloballyPositioned { memoryTarget.center = it.boundsInRoot().center }
            } else Modifier,
        ) {
            val daily = tab == RootTab.MEDICATION && LocalMedicationPrivacy.current
            Icon(
                imageVector = if (daily) AppIcons.CircleCheck else tab.icon(),
                contentDescription = stringResource(if (daily) R.string.daily_checkin_title else tab.labelRes),
                tint = tint,
                modifier = Modifier.size(26.dp),
            )
            if (hasNotice) {
                Spacer(Modifier.align(Alignment.TopEnd).size(7.dp)
                    .background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape))
            }
        }
        Spacer(Modifier.height(5.dp))
        // 两笔略微错开的蜡笔线，从左到右露出，切换时不挪动图标。
        val ink = MaterialTheme.colorScheme.primary
        Canvas(Modifier.width(24.dp).height(5.dp)) {
            clipRect(right = size.width * mark.value) {
                val w = size.width
                val h = size.height
                drawLine(ink, Offset(.06f * w, .65f * h), Offset(.94f * w, .32f * h), h * .58f, StrokeCap.Round)
                drawLine(ink.copy(alpha = .62f), Offset(.17f * w, .33f * h), Offset(.87f * w, .74f * h), h * .33f, StrokeCap.Round)
            }
        }
    }
}
