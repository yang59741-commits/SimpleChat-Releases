package com.simplechat.app.ui.chat

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.simplechat.app.notes.NoteBoardRevealEvent
import kotlinx.coroutines.delay

internal const val PLAN_IDLE_MS = 10L * 60 * 1000
private const val BOARD_QUIET_MS = 15L * 60 * 1000

/** 用户划走的是全局便签板，换会话或离开聊天页不应重新开始计数。 */
internal class NoteBoardQuietPeriod {
    private var consecutiveSwipes = 0
    private var quietUntil = 0L

    fun recordSwipe(now: Long) {
        if (++consecutiveSwipes == 3) {
            quietUntil = now + BOARD_QUIET_MS
            consecutiveSwipes = 0
        }
    }

    fun resetStreak() {
        consecutiveSwipes = 0
    }

    // 在其他页面停留时积压的事件也不应在返回聊天时补弹。
    fun suppresses(event: NoteBoardRevealEvent) = event.elapsedMs < quietUntil
}

/** 每个会话独立计时。保留最后一次展示内容，避免收起动画途中便签或筛选突然改变。 */
internal class StickyNoteSidebar(private val quietPeriod: NoteBoardQuietPeriod = NoteBoardQuietPeriod()) {
    private var last by mutableStateOf<NoteBoardRevealEvent?>(null)
    private var dismissedTurn: String? = null
    private var interacted = false
    var visible by mutableStateOf(false)
        private set
    val filter get() = last?.filter ?: "active"
    val crossed get() = last?.crossed.orEmpty()
    val deadline get() = if (visible) last?.elapsedMs?.plus(PLAN_IDLE_MS) else null

    fun dismiss() {
        if (!visible) return
        quietPeriod.resetStreak()
        dismissedTurn = last?.turnId
        visible = false
    }

    fun interact() {
        quietPeriod.resetStreak()
        interacted = true
    }

    fun swipeAway(now: Long) {
        expire(now)
        if (!visible) return
        if (!interacted) quietPeriod.recordSwipe(now)
        dismissedTurn = last?.turnId
        visible = false
    }

    fun expire(now: Long) {
        if (deadline?.let { now >= it } == true) {
            quietPeriod.resetStreak()
            visible = false
        }
    }

    fun accept(event: NoteBoardRevealEvent, now: Long): Boolean {
        expire(now)
        if (quietPeriod.suppresses(event) || now - event.elapsedMs >= PLAN_IDLE_MS) return false
        if (!visible && (event.refreshOnly || (event.turnId == dismissedTurn && event.crossed.isEmpty()))) return false
        if (!visible) interacted = false
        dismissedTurn = null
        last = event.copy(
            filter = event.filter ?: if (visible) filter else "active",
            crossed = if (visible) (event.crossed + crossed).distinctBy { it.id } else event.crossed,
        )
        visible = true
        return true
    }
}

@Composable
internal fun rememberStickyNoteSidebar(conversationKey: String, quietPeriod: NoteBoardQuietPeriod): StickyNoteSidebar {
    val board = remember(conversationKey, quietPeriod) { StickyNoteSidebar(quietPeriod) }
    val deadline = board.deadline
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(board, deadline, owner) {
        if (deadline == null) return@LaunchedEffect
        // 休眠时 delay 不保证推进，回到前台按含休眠时间的单调时钟重新核算。
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(deadline - SystemClock.elapsedRealtime())
            board.expire(SystemClock.elapsedRealtime())
        }
    }
    return board
}

/** 只监听消息区未被气泡或滚动消费的轻点，不在输入框上方铺拦截层。 */
internal fun Modifier.dismissSidebarOnBlankTap(board: StickyNoteSidebar): Modifier =
    if (!board.visible) this else pointerInput(board) {
        awaitEachGesture {
            awaitFirstDown()
            if (waitForUpOrCancellation() != null) board.dismiss()
        }
    }
