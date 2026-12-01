package com.simplechat.app.ui

import android.view.ViewTreeObserver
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.MotionDurationMs
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors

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
    CHECK_IN(R.string.tab_check_in, { AppIcons.CircleCheck }),
    IMAGE(R.string.tab_image, { AppIcons.TabImage }),
    MORE(R.string.tab_more, { AppIcons.TabMore }),
    // 旧版本 rememberSaveable 会按枚举名称恢复上次打开的页面。
    MEDICATION(R.string.tab_check_in, { AppIcons.CircleCheck }),
    ;

    /** 实际显示哪一页：生图标签显示的还是对话页（打开了生图面板）。 */
    val page: RootTab get() = when (this) {
        IMAGE -> CHAT
        MEDICATION -> CHECK_IN
        else -> this
    }
}

/**
 * 软键盘是否弹着。
 *
 * 只看 Compose 的 [WindowInsets.isImeVisible] 不够：窗口如果退回了"系统替内容让位"
 * （`decorFitsSystemWindows` 实际生效，模拟器上实测会这样），系统直接把内容区缩到键盘上沿，
 * 键盘的 inset 在半路就被消费掉，Compose 这边永远读到 0 —— 标签栏就会顶着键盘露出来。
 * 所以再看一眼窗口的**原始** inset（不受消费影响），每次布局变化时重查一遍。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberKeyboardVisible(): Boolean {
    val fromCompose = WindowInsets.isImeVisible
    val view = LocalView.current
    var fromWindow by remember { mutableStateOf(false) }
    DisposableEffect(view) {
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            fromWindow = ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(listener)
        listener.onGlobalLayout()
        onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
    }
    return fromCompose || fromWindow
}

/** 标签栏本体高度（不含系统导航栏）。 */
private val TabBarHeight = 56.dp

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
            // 生图不占底部标签位：入口在对话页右上角菜单里
            RootTab.entries.filter { it == it.page }.forEach { tab ->
                TabButton(tab = tab, selected = tab == selected, onClick = { onSelect(tab) })
            }
        }
    }
}

@Composable
private fun TabButton(tab: RootTab, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    val tint by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onBackground else colors.inactiveTab,
        animationSpec = tween(MotionDurationMs, easing = MotionEasing),
        label = "tabTint",
    )
    val mark by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(MotionDurationMs, easing = MotionEasing),
        label = "tabMark",
    )
    Column(
        modifier = Modifier
            .size(width = 58.dp, height = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Tab,
                interactionSource = null,
                indication = ripple(),
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = tab.icon(),
            contentDescription = stringResource(tab.labelRes),
            tint = tint,
            modifier = Modifier.size(26.dp),
        )
        Spacer(Modifier.height(5.dp))
        // 选中标记：一道主题色的短蜡笔线，从中间往两边画出来
        Box(
            modifier = Modifier
                .width(22.dp)
                .height(4.dp)
                .graphicsLayer {
                    scaleX = mark
                    alpha = mark
                }
                .clip(RoundedCornerShape(3.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}
