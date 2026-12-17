package com.simplechat.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** 附件变化立即提交，连续输入文字时延后写入。 */
@Composable
internal fun ChatDraftEffects(vm: ChatViewModel, composer: ChatComposer, lifecycleOwner: LifecycleOwner) {
    LaunchedEffect(composer) {
        snapshotFlow { composer.draftAttachments }.collect { vm.flushComposer(composer) }
    }
    LaunchedEffect(composer) {
        snapshotFlow { composer.draftText }.collectLatest {
            delay(400L)
            vm.flushComposer(composer)
        }
    }

    // 用 snapshotFlow 订阅草稿与附件变化，避免 ChatScreen 顶层组合期读 composer.input 引发逐字整页重组。
    LaunchedEffect(composer) {
        var lastEditingId: String? = null
        var first = true
        snapshotFlow {
            Triple(composer.input.value, composer.pending.value, composer.editing.value)
        }.collectLatest { (rawInput, pendingAtts, editing) ->
            val editingChanged = editing?.id != lastEditingId
            if (!first && !editingChanged && rawInput.isNotEmpty()) {
                delay(120)
            }
            first = false
            lastEditingId = editing?.id
            vm.updatePendingComposerMetrics(rawInput, pendingAtts, editing)
        }
    }

    DisposableEffect(lifecycleOwner, composer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) vm.flushComposer(composer)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.flushComposer(composer)
        }
    }
}
