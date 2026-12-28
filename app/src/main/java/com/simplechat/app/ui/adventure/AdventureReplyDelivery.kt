package com.simplechat.app.ui.adventure

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.simplechat.app.ui.chat.MessageStatus
import com.simplechat.app.ui.chat.UiMessage
import com.simplechat.app.ui.common.rememberMotionEnabled
import kotlinx.coroutines.delay

/** 只控制当前回复的显示顺序，正文、复制和剧情节点仍使用同一条消息。 */
internal class AdventureReplyDelivery(val initialCount: Int) {
    var visibleCount by mutableIntStateOf(initialCount)
        private set
    private var nextBubbleAt = 0L

    fun waitMillis(now: Long, passages: List<AdventurePassage>): Long {
        if (passages[visibleCount].narration) return 0L
        // 多个气泡同时到达时加快节奏。以先前气泡出现的时间为准，后续增量不重置等待。
        val remaining = passages.size - visibleCount
        return (nextBubbleAt - now).coerceIn(0L, 720L / remaining)
    }

    fun reveal(now: Long, passage: AdventurePassage) {
        if (!passage.narration) nextBubbleAt = now + 210L + 5L * passage.text.length.coerceAtMost(35)
        visibleCount++
    }
}

@Composable
internal fun rememberAdventureDelivery(
    message: UiMessage,
    passages: List<AdventurePassage>,
    onVisibleChange: () -> Unit,
): AdventureReplyDelivery? {
    if (message.status == MessageStatus.ERROR || message.status == MessageStatus.STOPPED) return null
    val motion = rememberMotionEnabled()
    val delivery = remember(message.id, motion) {
        // 已读历史和重新进入屏幕时已经呈现的部分不补播。正常定稿后仍要显示排队中的气泡。
        if (message.streaming && motion) AdventureReplyDelivery(passages.size) else null
    }
    if (delivery != null) {
        if (passages.size < delivery.visibleCount) return null
        val latest by rememberUpdatedState(passages)
        LaunchedEffect(delivery, passages.size) {
            while (delivery.visibleCount < latest.size) {
                delay(delivery.waitMillis(SystemClock.uptimeMillis(), latest))
                delivery.reveal(SystemClock.uptimeMillis(), latest[delivery.visibleCount])
            }
        }
    }
    val count = delivery?.visibleCount ?: passages.size
    if (count > 0 && (message.streaming || delivery != null)) {
        // 旁白可逐字增长。未闭合的角色片段不改变可见内容，也不要求列表重测。
        LaunchedEffect(count, passages[count - 1]) { onVisibleChange() }
    }
    return delivery
}
