package com.simplechat.app.ui.chat

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simplechat.app.ui.common.rememberMotionEnabled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class ReadingPosition(val conversationId: String, val messageId: String, val offsetPx: Int) {
    fun indexIn(messages: List<UiMessage>): Int = messages.indexOfFirst { it.id == messageId }

    // A folded reply or a font change may have made the old offset taller than the entire row.
    fun offsetFor(height: Int): Int = if (offsetPx in 0 until height) offsetPx else 0
}

private const val PositionsKey = "recent"
internal const val MaxReadingPositions = 48
private val ListBottomClearancePad = 12.dp
// 给收趾和向内包拢各留几帧，避免起手几十毫秒内就完成整个形变。
private val ReadingBookmarkGrabEasing = CubicBezierEasing(0.28f, 0.12f, 0.38f, 1f)

internal fun List<ReadingPosition>.withReadingPosition(id: String, position: ReadingPosition?): List<ReadingPosition> =
    (listOfNotNull(position) + filterNot { it.conversationId == id }).take(MaxReadingPositions)

private fun SharedPreferences.positions(): List<ReadingPosition> {
    val value = getString(PositionsKey, null) ?: return emptyList()
    return try {
        Json.decodeFromString<List<ReadingPosition>>(value)
    } catch (_: IllegalArgumentException) {
        emptyList()
    }
}

/** The outgoing list still knows its own keys even after the VM has replaced the active path. */
internal fun LazyListState.readingPosition(id: String, detached: Boolean): ReadingPosition? {
    if (!detached || isAtBottom()) return null
    val row = layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleItemIndex } ?: return null
    return ReadingPosition(id, row.key as String, firstVisibleItemScrollOffset)
}

internal suspend fun LazyListState.resumeReading(index: Int, target: ReadingPosition) {
    // Measure the target itself before applying the old offset. Never scroll through intervening rows.
    scrollToItem(index)
    val row = layoutInfo.visibleItemsInfo.firstOrNull { it.key == target.messageId } ?: return
    val offset = target.offsetFor(row.size)
    if (offset > 0) scrollToItem(index, offset)
}

/** 竖签和输入栏内的迷你爪共用一次恢复和同一组握爪进度。 */
internal class ReadingBookmarkState(
    val mode: ReadingBookmarkMode,
    val animating: Boolean,
    val gripProvider: () -> Float,
    val retractProvider: () -> Float,
    val onResume: () -> Unit,
    val onSpaceChanged: (ReadingBookmarkMode) -> Unit,
)

@Composable
internal fun rememberReadingBookmark(
    conversationId: String,
    listState: LazyListState,
    vm: ChatViewModel,
    messageCount: Int,
    detached: Boolean,
    explicitNavigation: Boolean,
    focusReading: Boolean,
    speechNoteIds: Set<String>,
    speakingId: String?,
    obstructed: Boolean,
    onDetachChange: (Boolean) -> Unit,
): ReadingBookmarkState? {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("chat_reading", Context.MODE_PRIVATE) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestDetached by rememberUpdatedState(detached)
    var offered by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    var phase by remember { mutableStateOf(ReadingBookmarkPhase.IDLE) }
    DisposableEffect(lifecycle, listState) {
        fun save() {
            if (listState.layoutInfo.visibleItemsInfo.isEmpty()) return
            // 初始贴底和握爪等待期间都还没真正恢复，切走时保留此前的阅读位置。
            if (!latestDetached && ((!offered && !dismissed) || phase == ReadingBookmarkPhase.GRABBING)) return
            val position = listState.readingPosition(conversationId, latestDetached)
            val previous = prefs.positions()
            val updated = previous.withReadingPosition(conversationId, position)
            if (updated != previous) prefs.edit().putString(PositionsKey, Json.encodeToString(updated)).apply()
        }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) save() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            save()
        }
    }

    val initialRevision = remember { vm.pathRevision }
    val initialCount = remember { messageCount }
    val scope = rememberCoroutineScope()
    val motionEnabled = rememberMotionEnabled()
    var lockedMode by remember { mutableStateOf(ReadingBookmarkMode.HIDDEN) }
    var space by remember { mutableStateOf(ReadingBookmarkMode.HIDDEN) }
    val gripAnim = remember { Animatable(0f) }
    val retractAnim = remember { Animatable(0f) }

    val animating = phase != ReadingBookmarkPhase.IDLE
    // 真正提交跳转之前的拖动属于用户，之后 detached 由书签自身设置。
    val manualScroll = detached && (phase == ReadingBookmarkPhase.IDLE || phase == ReadingBookmarkPhase.GRABBING)
    val superseded = explicitNavigation || manualScroll || vm.isSubmittingChatInput ||
        vm.pathRevision != initialRevision || messageCount != initialCount
    if (superseded) {
        LaunchedEffect(Unit) { dismissed = true }
        return null
    }
    if (dismissed) return null

    var saved by remember { mutableStateOf<ReadingPosition?>(null) }
    LaunchedEffect(listState) {
        val candidate = withContext(Dispatchers.IO) { prefs.positions().find { it.conversationId == conversationId } }
        saved = candidate?.takeIf { it.indexIn(vm.messages) >= 0 }
    }
    val target = saved ?: return null

    fun resumeImmediately() {
        val index = target.indexIn(vm.messages)
        if (index >= 0 && vm.currentConversationId == conversationId && !vm.switching) {
            dismissed = true
            onDetachChange(true)
            scope.launch {
                listState.resumeReading(index, target)
                if (listState.isAtBottom()) onDetachChange(false)
            }
        }
    }

    val density = LocalDensity.current

    // 仅在待机停靠底部期间采样净空；点击进入握爪动画后停采并锁定形态，防止跳转落点改变导致书签骤隐
    var layoutSettled by remember(listState) { mutableStateOf(false) }
    var lowestUserClearanceDp by remember(listState) { mutableStateOf<Float?>(null) }
    val listBottomPadPx = with(density) { ListBottomClearancePad.toPx() }
    LaunchedEffect(listState, target, messageCount, listBottomPadPx, animating) {
        if (animating) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo
            if (visible.isEmpty()) {
                false to null
            } else {
                val contentBottomOffset = info.viewportEndOffset - info.afterContentPadding
                val lowestUser = visible.asReversed().firstOrNull { item ->
                    vm.messages.getOrNull(item.index)?.role == MessageRole.USER
                }
                val clearanceDp = lowestUser?.let { item ->
                    ((contentBottomOffset + listBottomPadPx) - (item.offset + item.size)) / density.density
                }
                true to clearanceDp
            }
        }.collect { (settled, clearance) ->
            layoutSettled = settled
            lowestUserClearanceDp = clearance
        }
    }

    val lastMessage = vm.messages.lastOrNull()
    val hasTailSpeechNote = lastMessage != null && lastMessage.id in speechNoteIds && speakingId != lastMessage.id
    val hasVariants = (lastMessage?.variantCount ?: 0) > 1
    val streaming = vm.isStreaming || lastMessage?.streaming == true

    val mode = when {
        obstructed || !layoutSettled || space == ReadingBookmarkMode.HIDDEN -> ReadingBookmarkMode.HIDDEN
        // 锁定发起恢复的形态，不能把正在收回的爪爪切换到另一个入口。
        animating -> lockedMode.takeIf { it.fits(space) } ?: ReadingBookmarkMode.HIDDEN
        else -> resolveReadingBookmarkMode(
            space = space,
            focusReading = focusReading,
            hasTailSpeechNote = hasTailSpeechNote,
            lowestUserClearanceDp = lowestUserClearanceDp,
            hasVariants = hasVariants,
            streaming = streaming,
        )
    }
    if (mode != ReadingBookmarkMode.HIDDEN) SideEffect { offered = true }

    // 新导航或切换会话会移除这个 effect，连同尚未执行的跳转一起取消。
    LaunchedEffect(animating) {
        if (!animating) return@LaunchedEffect
        try {
            gripAnim.animateTo(1f, tween(ReadingBookmarkGrabMs, easing = ReadingBookmarkGrabEasing))
            if (latestDetached || listState.isScrollInProgress || vm.switching ||
                vm.currentConversationId != conversationId || vm.pathRevision != initialRevision ||
                vm.messages.size != initialCount || vm.isSubmittingChatInput || vm.messageJump != null ||
                !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            ) return@LaunchedEffect
            val index = target.indexIn(vm.messages)
            if (index < 0) return@LaunchedEffect

            phase = ReadingBookmarkPhase.HOLDING
            val holdStartMs = SystemClock.elapsedRealtime()
            onDetachChange(true)
            listState.resumeReading(index, target)
            withFrameNanos { }
            if (listState.isAtBottom()) onDetachChange(false)
            delay((ReadingBookmarkMinHoldMs - (SystemClock.elapsedRealtime() - holdStartMs)).coerceAtLeast(0L))

            phase = ReadingBookmarkPhase.RELEASING
            gripAnim.animateTo(0f, tween(ReadingBookmarkReleaseMs, easing = FastOutSlowInEasing))
            delay(ReadingBookmarkReleasePauseMs)
            phase = ReadingBookmarkPhase.RETRACTING
            retractAnim.animateTo(1f, tween(ReadingBookmarkRetractMs, easing = FastOutLinearInEasing))
        } finally {
            // 手势也可以取消 scrollToItem；此时仍要让出回底按钮。
            dismissed = true
        }
    }

    val onResume = {
        if (phase == ReadingBookmarkPhase.IDLE && !dismissed) {
            if (!motionEnabled) {
                resumeImmediately()
            } else {
                lockedMode = mode
                phase = ReadingBookmarkPhase.GRABBING
            }
        }
    }

    return ReadingBookmarkState(
        mode = mode,
        animating = animating,
        gripProvider = { gripAnim.value },
        retractProvider = { retractAnim.value },
        onResume = onResume,
        onSpaceChanged = { space = it },
    )
}
