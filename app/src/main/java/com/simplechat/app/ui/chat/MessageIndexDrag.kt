package com.simplechat.app.ui.chat

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerInputEventHandler
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 松手落位阈值：露出不到面板宽度的这么多就弹回（§34.2）。 */
private const val OpenThresholdFraction = 0.25f

/** 甩动速度阈值（px/s）：甩得快就不看位移。 */
private const val FlingVelocityPx = 800f

// ── 横滚优先：能横滚的块登记自己 ──────────────────────────────

/**
 * 一块"能横滚"的区域（代码块、宽表格）。[bounds] 是它在根坐标里的位置。
 *
 * 只有 [rect] 参与判断 —— bounds 由布局回调写入，读它的是手势处理器（不是组合），
 * 不需要是快照状态。
 */
internal class HorizontalScrollRegion(
    var active: () -> Boolean = { true },
) {
    /** 没布局过就是 [Rect.Zero]，`contains` 恒假 —— 正是要的。 */
    var bounds: Rect = Rect.Zero

    fun contains(rootPoint: Offset): Boolean = active() && bounds.contains(rootPoint)
}

/** 消息区内所有能横滚的块。手势处理器按落点查它，落在里面就让位（§34.4）。 */
internal val HorizontalScrollRegions = mutableListOf<HorizontalScrollRegion>()

/**
 * 声明"这一块能横滚，横滚优先于消息索引的左滑"（§34.4）。
 *
 * ### 为什么必须显式登记
 *
 * 想当然的做法是靠 Compose 的主事件遍历"从子到父"让内层 `horizontalScroll`
 * 先消费 —— **实测不成立**：父层的手势节点先拿到事件并吃掉分步，内层横滚一次都
 * 试不上（把索引手势一关，代码立刻就能横滚，对照实验见 §34 的实现记录）。
 *
 * 所以改成按**落点**判：手指按下时落在登记过的横滚区域里，这次手势整段让给它。
 * [active] 为 false 时（例如短公式并未溢出、实际不可横滚）不截断消息索引手势。
 */
@Composable
internal fun Modifier.preferHorizontalScroll(active: () -> Boolean = { true }): Modifier {
    val region = remember { HorizontalScrollRegion(active) }
    region.active = active
    DisposableEffect(region) {
        HorizontalScrollRegions.add(region)
        onDispose { HorizontalScrollRegions.remove(region) }
    }
    return onGloballyPositioned { region.bounds = it.boundsInRoot() }
}

// ── 手势 ─────────────────────────────────────────────────

/**
 * 索引的手势（§34）：水平拖动跟手，越过分步才开始认，落点在横滚块上就整段让位。
 *
 * 自己写而不是用 `Modifier.draggable` —— 后者抢内层横滚（见 [preferHorizontalScroll]）。
 * 只认越过分步的水平拖动，所以**不碰**点击（AI＝看元信息、用户＝编辑）与长按菜单。
 */
internal fun Modifier.messageIndexDrag(
    state: MessageIndexDragState,
    canOpen: () -> Boolean = { true },
): Modifier =
    this then MessageIndexDragElement(state, canOpen)

private data class MessageIndexDragElement(
    val state: MessageIndexDragState,
    val canOpen: () -> Boolean,
) : ModifierNodeElement<MessageIndexDragNode>() {
    override fun create(): MessageIndexDragNode = MessageIndexDragNode(state, canOpen)

    override fun update(node: MessageIndexDragNode) {
        node.update(state, canOpen)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "messageIndexDrag"
        properties["state"] = state
    }
}

private class MessageIndexDragNode(
    private var state: MessageIndexDragState,
    private var canOpen: () -> Boolean,
) : DelegatingNode(), GlobalPositionAwareModifierNode {
    /** 根坐标原点以普通字段维护，避免布局回传写入快照状态。 */
    private var origin: Offset = Offset.Zero

    private val pointerInputNode = delegate(
        SuspendingPointerInputModifierNode(
            PointerInputEventHandler {
                awaitEachGesture {
                    val currentState = state
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!currentState.canDrag(canOpen())) {
                        return@awaitEachGesture
                    }
                    val rootPoint = origin + down.position
                    if (down.position.x >= size.width - 24.dp.toPx()) return@awaitEachGesture

                    if (currentState.revealed <= 0f && HorizontalScrollRegions.any { it.contains(rootPoint) }) {
                        // 这次手势交给底下的横滚 —— **完全不等事件**，别挡着它
                        return@awaitEachGesture
                    }

                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)

                    val slop = viewConfiguration.touchSlop
                    var acc = 0f
                    var vertical = 0f
                    var claimed = false

                    while (true) {
                        val event = awaitPointerEvent()
                        if (claimed && !currentState.isDragging) return@awaitEachGesture
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.changedToUpIgnoreConsumed()) break
                        if (change.isConsumed) break

                        val dx = change.positionChange().x
                        tracker.addPosition(change.uptimeMillis, change.position)

                        if (!claimed) {
                            acc += dx
                            vertical += change.positionChange().y
                            if (abs(vertical) >= slop && abs(acc) <= abs(vertical) * 1.4f) break
                            /*
                             * 面板**收起时只认左滑**。
                             *
                             * 右滑是会话抽屉的（左边缘右滑开抽屉）—— 这里一认就会把抽屉吃掉：
                             * 本层不是 `scrollable`，不参与嵌套滚动，消费了就谁也拿不回去。
                             * 所以右滑整段让出去，一个字节都不消费。
                             */
                            if (currentState.revealed <= 0f && acc > 0f) break
                            if (abs(acc) >= slop && abs(acc) > abs(vertical) * 1.4f) {
                                if (!currentState.beginDrag(canOpen())) {
                                    break
                                }
                                claimed = true
                                change.consume()
                                currentState.onDragDelta(acc - if (acc > 0f) slop else -slop)
                            }
                        } else {
                            change.consume()
                            currentState.onDragDelta(dx)
                        }
                    }

                    /*
                     * 只有**真接管过**才算松手。
                     *
                     * 否则在遮罩上点一下也会走到 `onDragStopped`，而此刻面板是全开的
                     * （位移 0 ≥ 25% 阈值）→ 落位回"留下"，刚被遮罩点掉的面板又被拉回来。
                     * 实测现象就是"点空白处关不掉"。
                     */
                    if (claimed) currentState.onDragStopped(tracker.calculateVelocity().x)
                }
            },
        ),
    )

    fun update(newState: MessageIndexDragState, newCanOpen: () -> Boolean) {
        canOpen = newCanOpen
        if (state !== newState) {
            state = newState
            pointerInputNode.resetPointerInputHandler()
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        origin = coordinates.boundsInRoot().topLeft
    }
}

// ── 状态 ─────────────────────────────────────────────────

/**
 * 索引面板的手势状态（§34）。
 *
 * 开索引是**导航**动作，不碰 `detached`；只有真的跳走（视口离开底部）才停跟随，
 * 回到 `atBottom` 自动恢复（§34.4）。跳转由调用方做。
 */
@Stable
class MessageIndexDragState internal constructor(
    private val scope: CoroutineScope,
) {
    /** 已露出的宽度（px）。0 = 全收起。拖动与落位动画都只写它。 */
    var revealed by mutableFloatStateOf(0f)
        private set

    /**
     * 面板宽度（px）。
     *
     * 全收起时面板不参与组合，所以宽度由外层用约束算出来喂进来 —— 拖动的钳制与
     * 落位阈值都要它。
     */
    var panelWidthPx by mutableFloatStateOf(0f)

    /** 松手后**留下**了。给返回键用 —— 拖动过程中不翻（§34.4）。 */
    var isOpen by mutableStateOf(false)
        private set

    internal var isDragging by mutableStateOf(false)
        private set

    internal val openingOrOpen: Boolean get() = isOpen || (isDragging && revealed > 0f)

    internal fun canDrag(canOpen: Boolean): Boolean =
        ChatEdgeSwipePolicy.shouldAllowMessageIndexDrag(if (isOpen) revealed else 0f, canOpen)

    internal fun beginDrag(canOpen: Boolean): Boolean {
        if (!canDrag(canOpen)) return false
        isDragging = true
        return true
    }

    private var settleJob: Job? = null

    /** 展开度 0..1，给遮罩透明度用。 */
    val progress: Float
        get() = if (panelWidthPx <= 0f) 0f else (revealed / panelWidthPx).coerceIn(0f, 1f)

    /** 手指拖动。`delta` 是手指的水平位移（右为正）；左滑要露出面板，所以取负。 */
    fun onDragDelta(delta: Float) {
        if (!isDragging || panelWidthPx <= 0f) return
        settleJob?.cancel()
        revealed = (revealed - delta).coerceIn(0f, panelWidthPx)
    }

    /** 松手：按位移阈值、以及甩动速度，决定留下还是弹回（§34.2）。 */
    fun onDragStopped(velocity: Float) {
        if (!isDragging) return
        if (panelWidthPx <= 0f) return collapse()
        val open = when {
            velocity <= -FlingVelocityPx -> true
            velocity >= FlingVelocityPx -> false
            else -> revealed >= panelWidthPx * OpenThresholdFraction
        }
        settle(if (open) panelWidthPx else 0f)
    }

    /** 收起（点遮罩 / 右滑到底 / 返回键）。 */
    fun collapse() = settle(0f)

    fun open() = settle(panelWidthPx)

    private fun settle(target: Float) {
        // 便签自动展开、切会话等外部操作拥有最终决定权，旧手势不能在松手时重新展开索引。
        isDragging = false
        settleJob?.cancel()
        isOpen = target > 0f
        settleJob = scope.launch {
            animate(
                initialValue = revealed,
                targetValue = target,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            ) { value, _ -> revealed = value }
        }
    }
}

@Composable
fun rememberMessageIndexDragState(): MessageIndexDragState {
    val scope = rememberCoroutineScope()
    return remember(scope) { MessageIndexDragState(scope) }
}
