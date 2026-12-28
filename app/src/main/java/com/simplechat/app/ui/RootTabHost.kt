package com.simplechat.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.ui.common.MotionDurationMs
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.guide.LocalGuideReady

/**
 * Keep-Alive 标签页的子生命周期：随宿主 Activity 生命周期与当前标签活跃态同步。
 *
 * 隐藏态退到 [Lifecycle.State.CREATED]（不销毁），自动暂停隐藏页的 `BackHandler`、
 * `repeatOnLifecycle(STARTED)` 轮询与 `collectAsStateWithLifecycle` 订阅；
 * 切回时立即回到宿主状态（通常为 `RESUMED`），实现 0ms 瞬切与零状态丢失。
 */
private class TabLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this).apply {
        currentState = Lifecycle.State.CREATED
    }

    override val lifecycle: Lifecycle get() = registry

    fun sync(parentState: Lifecycle.State, active: Boolean) {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        val target = when {
            parentState == Lifecycle.State.DESTROYED -> Lifecycle.State.DESTROYED
            parentState == Lifecycle.State.INITIALIZED -> Lifecycle.State.CREATED
            active -> parentState
            else -> Lifecycle.State.CREATED
        }
        if (registry.currentState != target) {
            registry.currentState = target
        }
    }

    fun markDestroyed() {
        if (registry.currentState != Lifecycle.State.DESTROYED) {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }
}

/**
 * 懒加载 Keep-Alive 标签容器：
 * - 首次访问某个标签页时挂载并保留在组合树内，切回 `CHAT` 实现 0ms 瞬切与零状态丢失；
 * - 切换动画保持与原 `AnimatedContent` 完全一致的 300ms 交叉淡入淡出（纯 GPU `graphicsLayer`）；
 * - 隐藏稳态通过自定义 `layout` 跳过测量与 `place`，零绘制与触摸开销；
 * - 通过子 [TabLifecycleOwner] 与 [LocalTabActive] 自动暂停隐藏页的 `BackHandler` 与轮询。
 */
@Composable
internal fun KeepAliveTabHost(
    activePage: RootTab,
    overlayBlocked: Boolean,
    zineOpen: Boolean,
    pageStates: SaveableStateHolder,
    bottomTabInset: BottomTabInsetState,
    modifier: Modifier = Modifier,
    content: @Composable (RootTab) -> Unit,
) {
    val initialPage = remember { activePage }
    var mountedPages by remember { mutableStateOf(listOf(activePage)) }
    val pages = if (activePage in mountedPages) mountedPages else mountedPages + activePage
    SideEffect { if (pages !== mountedPages) mountedPages = pages }

    Box(modifier = modifier) {
        pages.forEach { page ->
            key(page) {
                KeepAliveTabSlot(
                    page = page,
                    initialPage = initialPage,
                    selected = page == activePage,
                    lifecycleActive = page == activePage && !zineOpen,
                    tabActive = page == activePage && !overlayBlocked,
                    pageStates = pageStates,
                    bottomTabInset = bottomTabInset,
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun KeepAliveTabSlot(
    page: RootTab,
    initialPage: RootTab,
    selected: Boolean,
    lifecycleActive: Boolean,
    tabActive: Boolean,
    pageStates: SaveableStateHolder,
    bottomTabInset: BottomTabInsetState,
    content: @Composable (RootTab) -> Unit,
) {
    val alphaAnim = remember { Animatable(if (page == initialPage) 1f else 0f) }
    LaunchedEffect(selected) {
        alphaAnim.animateTo(
            targetValue = if (selected) 1f else 0f,
            animationSpec = tween(MotionDurationMs, easing = MotionEasing),
        )
    }
    val fadingVisible by remember { derivedStateOf { alphaAnim.value > 0.001f } }
    val animating by remember { derivedStateOf { alphaAnim.value < 0.999f } }
    val settled by remember { derivedStateOf { alphaAnim.value == 1f && !alphaAnim.isRunning } }
    val placed = selected || fadingVisible

    val parentLifecycle = LocalLifecycleOwner.current.lifecycle
    val tabLifecycleOwner = remember { TabLifecycleOwner() }
    DisposableEffect(tabLifecycleOwner) {
        onDispose { tabLifecycleOwner.markDestroyed() }
    }
    DisposableEffect(parentLifecycle, tabLifecycleOwner, lifecycleActive) {
        tabLifecycleOwner.sync(parentLifecycle.currentState, lifecycleActive)
        val observer = LifecycleEventObserver { source, _ ->
            tabLifecycleOwner.sync(source.lifecycle.currentState, lifecycleActive)
        }
        parentLifecycle.addObserver(observer)
        onDispose { parentLifecycle.removeObserver(observer) }
    }

    val slotModifier = Modifier
        .fillMaxSize()
        .zIndex(if (selected) 1f else 0f)
        .layout { measurable, constraints ->
            if (!placed) {
                layout(0, 0) {}
            } else {
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) {
                    placeable.place(0, 0)
                }
            }
        }
        .then(
            if (animating) Modifier.graphicsLayer { alpha = alphaAnim.value } else Modifier,
        )

    Box(modifier = slotModifier) {
        CompositionLocalProvider(
            LocalLifecycleOwner provides tabLifecycleOwner,
            LocalTabActive provides tabActive,
            LocalGuideReady provides (LocalGuideReady.current && tabActive && settled),
        ) {
            pageStates.SaveableStateProvider(page.name) {
                if (page == RootTab.CHAT) {
                    content(page)
                } else {
                    StandardTabInsetBox(bottomTabInset = bottomTabInset) {
                        content(page)
                    }
                }
            }
        }
    }
}

/**
 * 非聊天标签页（设置 / 记忆 / 打卡）的底部避让壳：
 * 底栏显示时让出等高留白并消费系统导航栏 inset，保持与原 `Column(weight(1f))` 完全一致的几何对齐。
 */
@Composable
private fun StandardTabInsetBox(
    bottomTabInset: BottomTabInsetState,
    content: @Composable () -> Unit,
) {
    val tabsShown = bottomTabInset.tabsShown
    Box(
        modifier = Modifier
            .fillMaxSize()
            .bottomInsetPadding { if (bottomTabInset.tabsShown) bottomTabInset.insetPx else 0 }
            .then(
                if (tabsShown) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier,
            ),
    ) {
        content()
    }
}

/**
 * 独立隔离底栏可见性与键盘高度协调，避免键盘动画期间触发 [RootNavigation] 重组。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RootBottomTabHost(
    selected: RootTab,
    moreHasNotice: Boolean,
    onSelect: (RootTab) -> Unit,
    voiceChatOpen: Boolean,
    zineOpen: Boolean,
    mediaOpen: Boolean,
    bottomTabInset: BottomTabInsetState,
    imeSuppressed: ImeSuppressedState,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val navBars = WindowInsets.navigationBars
    val ime = WindowInsets.ime
    val imeTarget = WindowInsets.imeAnimationTarget
    val keyboardVisible = rememberKeyboardVisible()
    val suppressed = imeSuppressed.suppressed
    val effectiveKeyboardVisible = keyboardVisible && !suppressed
    val tabsShown = !voiceChatOpen && !zineOpen && !mediaOpen && !effectiveKeyboardVisible

    val navBottomPx by remember(density, navBars) {
        derivedStateOf { navBars.getBottom(density) }
    }
    var measuredBarPx by remember(density, navBottomPx) { mutableIntStateOf(-1) }
    val resolvedBarPx = if (measuredBarPx > 0) {
        measuredBarPx
    } else {
        with(density) { TabBarHeight.roundToPx() } + navBottomPx
    }
    val dockedImePresent by remember(density, ime, imeTarget) {
        derivedStateOf {
            imeTarget.getBottom(density) > 0 || ime.getBottom(density) > 0
        }
    }
    val targetInsetPx = when {
        voiceChatOpen || zineOpen || mediaOpen -> 0
        tabsShown -> resolvedBarPx
        // 停靠键盘弹出/收起期间保留底栏高度作为下限，使 max(tabBar, navBar, ime) 零下沉、零回弹。
        dockedImePresent -> resolvedBarPx
        // 悬浮键盘或系统消费 IME 的兼容模式：底栏已收起，不再保留 56dp 空白。
        else -> 0
    }
    SideEffect {
        if (bottomTabInset.tabsShown != tabsShown) bottomTabInset.tabsShown = tabsShown
        if (bottomTabInset.insetPx != targetInsetPx) bottomTabInset.insetPx = targetInsetPx
    }

    RootTabBarOverlay(
        visible = tabsShown,
        selected = selected,
        moreHasNotice = moreHasNotice,
        onSelect = onSelect,
        onMeasuredHeightPx = { height -> if (height > 0 && measuredBarPx != height) measuredBarPx = height },
        modifier = modifier,
    )
}

@Composable
private fun RootTabBarOverlay(
    visible: Boolean,
    selected: RootTab,
    moreHasNotice: Boolean,
    onSelect: (RootTab) -> Unit,
    onMeasuredHeightPx: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(MotionDurationMs, easing = MotionEasing),
        label = "tabBarSlide",
    )
    val settledHidden by remember { derivedStateOf { progress.value <= 0.001f } }
    val placed = visible || !settledHidden
    val animating by remember { derivedStateOf { progress.value < 0.999f } }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                if (!placed) {
                    layout(0, 0) {}
                } else {
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) {
                        placeable.place(0, 0)
                    }
                }
            }
            .then(
                if (animating) {
                    Modifier.graphicsLayer {
                        val p = progress.value
                        translationY = size.height * (1f - p)
                        alpha = p
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        RootTabBar(
            selected = selected,
            moreHasNotice = moreHasNotice,
            onSelect = onSelect,
            modifier = Modifier.onSizeChanged { onMeasuredHeightPx(it.height) },
        )
    }
}
