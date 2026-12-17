package com.simplechat.app.ui.chat

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import kotlinx.coroutines.Dispatchers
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

/** Called once per settled list. Opening still lays out the latest reply first, including a live stream. */
@Composable
internal fun ReadingPositionButton(
    conversationId: String,
    listState: LazyListState,
    vm: ChatViewModel,
    messageCount: Int,
    detached: Boolean,
    explicitNavigation: Boolean,
    onDetachChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("chat_reading", Context.MODE_PRIVATE) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestDetached by rememberUpdatedState(detached)
    DisposableEffect(lifecycle, listState) {
        fun save() {
            if (listState.layoutInfo.visibleItemsInfo.isEmpty()) return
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
    var dismissed by remember { mutableStateOf(false) }
    val superseded = explicitNavigation || detached || vm.isSubmittingChatInput ||
        vm.pathRevision != initialRevision || messageCount != initialCount
    if (superseded) {
        LaunchedEffect(Unit) { dismissed = true }
        return
    }
    if (dismissed) return
    var saved by remember { mutableStateOf<ReadingPosition?>(null) }
    LaunchedEffect(listState) {
        val candidate = withContext(Dispatchers.IO) { prefs.positions().find { it.conversationId == conversationId } }
        saved = candidate?.takeIf { it.indexIn(vm.messages) >= 0 }
    }
    val target = saved ?: return
    CapsuleButton(
        text = stringResource(R.string.chat_resume_reading),
        leadingIcon = AppIcons.ArrowUp,
        modifier = modifier,
        onClick = {
            val index = target.indexIn(vm.messages)
            if (index >= 0 && vm.currentConversationId == conversationId && !vm.switching) {
                dismissed = true
                onDetachChange(true)
                scope.launch {
                    listState.resumeReading(index, target)
                    if (listState.isAtBottom()) onDetachChange(false)
                }
            }
        },
    )
}
