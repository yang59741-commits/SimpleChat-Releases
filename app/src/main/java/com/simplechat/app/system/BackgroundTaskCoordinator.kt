package com.simplechat.app.system

import android.content.Context
import android.os.SystemClock
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.media.ImageGenerationController
import com.simplechat.app.media.ImageGenerationStatus
import com.simplechat.app.ui.chat.ReplyClaim
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class BackgroundChatTasks {
    private class Entry(val claim: ReplyClaim, var task: ActiveChatTask, val onStop: () -> Unit)
    private val entries = LinkedHashMap<String, Entry>()

    val tasks get() = entries.values.map { it.task }
    val stopHandlers get() = entries.values.map { it.onStop }
    fun stopHandler(id: String, started: Long) = entries[id]?.takeIf { it.task.startedAtMs == started }?.onStop

    fun start(claim: ReplyClaim, task: ActiveChatTask, onStop: () -> Unit) {
        entries[claim.conversationId] = Entry(claim, task, onStop)
    }

    fun update(claim: ReplyClaim, transform: (ActiveChatTask) -> ActiveChatTask): Boolean {
        val entry = entries[claim.conversationId] ?: return false
        if (entry.claim !== claim) return false
        val next = transform(entry.task)
        if (next == entry.task) return false
        entry.task = next.copy(updatedAtMs = System.currentTimeMillis())
        return true
    }

    fun finish(claim: ReplyClaim): Boolean {
        if (entries[claim.conversationId]?.claim !== claim) return false
        return stop(claim.conversationId)
    }

    fun stop(conversationId: String): Boolean = entries.remove(conversationId) != null
}

/**
 * 统一协调流式对话与后台生图任务的实时活动通知与前台服务保活。
 *
 * - 任一任务在活跃时驱动 [BackgroundTaskService]（`dataSync` 前台服务 + Android 16 实时更新胶囊）；
 * - 所有任务结束时自动退出前台服务，不长期占用系统资源；
 * - 若任务在后台完成，发一条轻量的完成通知，切回前台自动收起。
 */
class BackgroundTaskCoordinator(
    context: Context,
    private val settingsStore: SettingsStore,
    private val imageGenerationController: ImageGenerationController,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Any()

    private val chatTasks = BackgroundChatTasks()
    private val imageTasks = LinkedHashMap<String, ActiveImageTask>()
    private val knownRunningImages = HashSet<String>()

    @Volatile private var enabled: Boolean = true
    @Volatile private var appInForeground: Boolean = true
    @Volatile private var lastNotification: LiveTaskSummary? = null
    @Volatile private var lastPushAtMs: Long = 0L

    private var imageTickerJob: Job? = null
    private var trailingUpdate: Job? = null

    init {
        scope.launch {
            settingsStore.flow.collect { stored ->
                val changed = enabled != stored.liveUpdatesEnabled
                enabled = stored.liveUpdatesEnabled
                if (changed) syncNow(force = true)
            }
        }
        scope.launch {
            imageGenerationController.state.collect { state ->
                val currentRunning = (state.records + state.pendingRequests)
                    .filter { it.status == ImageGenerationStatus.RUNNING }
                val runningIds = currentRunning.mapTo(HashSet()) { it.id }

                val completedWhileAway = mutableListOf<Pair<ActiveImageTask, Boolean>>()
                synchronized(lock) {
                    val finishedIds = knownRunningImages - runningIds
                    for (finishedId in finishedIds) {
                        val prev = imageTasks.remove(finishedId)
                        val record = state.records.firstOrNull { it.id == finishedId }
                        if (prev != null && record?.status in setOf(ImageGenerationStatus.SUCCEEDED, ImageGenerationStatus.FAILED) && !appInForeground) {
                            completedWhileAway += prev to (record?.status == ImageGenerationStatus.SUCCEEDED)
                        }
                    }
                    knownRunningImages.clear()
                    knownRunningImages.addAll(runningIds)

                    val now = System.currentTimeMillis()
                    for (item in currentRunning) {
                        imageTasks.putIfAbsent(
                            item.id,
                            ActiveImageTask(
                                id = item.id,
                                conversationId = item.sourceConversationId,
                                prompt = item.prompt,
                                startedAtMs = now,
                                resultMessageId = item.resultMessageId.ifBlank { item.sourceMessageId }.takeIf { it.isNotBlank() },
                            ),
                        )
                    }
                }

                syncNow(force = true)
                if (enabled) {
                    for ((task, succeeded) in completedWhileAway) {
                        LiveUpdates.notifyBackgroundCompleted(appContext, LiveTaskKind.IMAGE, task.conversationId, task.prompt, succeeded, task.id, task.resultMessageId)
                    }
                }
            }
        }
    }

    fun setAppForeground(foreground: Boolean) {
        appInForeground = foreground
        if (foreground) {
            BackgroundTaskService.resetTimeout()
            LiveUpdates.dismissCompletedNotification(appContext)
            syncNow(force = true)
        }
    }

    internal fun onChatStarted(
        claim: ReplyClaim,
        title: String,
        phase: ChatStreamPhase = ChatStreamPhase.PREPARING,
        onStop: () -> Unit,
    ) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val task = ActiveChatTask(
                conversationId = claim.conversationId,
                title = title,
                phase = phase,
                startedAtMs = now,
                updatedAtMs = now,
            )
            chatTasks.start(claim, task, onStop)
        }
        syncNow(force = true)
    }

    internal fun updateChatPhase(
        claim: ReplyClaim,
        phase: ChatStreamPhase,
        title: String? = null,
        detail: String? = null,
        searchSourceCount: Int? = null,
    ) {
        val meaningfulChange = synchronized(lock) {
            chatTasks.update(claim) { current ->
                current.copy(
                    title = title ?: current.title,
                    phase = phase,
                    peakProgress = maxOf(current.peakProgress, phase.progress),
                    detail = detail ?: current.detail,
                    searchSourceCount = searchSourceCount ?: current.searchSourceCount,
                )
            }
        }
        if (meaningfulChange) syncNow(force = false)
    }

    internal fun onChatFinished(claim: ReplyClaim, title: String, succeeded: Boolean, stopped: Boolean = false) {
        if (!synchronized(lock) { chatTasks.finish(claim) }) return
        syncNow(force = true)
        if (!stopped && enabled && !appInForeground) {
            LiveUpdates.notifyBackgroundCompleted(appContext, LiveTaskKind.CHAT, claim.conversationId, title, succeeded, claim.messageId, claim.messageId)
        }
    }

    internal fun onChatStopped(conversationId: String) {
        if (synchronized(lock) { chatTasks.stop(conversationId) }) syncNow(force = true)
    }

    fun stopAllActiveTasks() {
        val chatStops: List<() -> Unit>
        val imageIds: List<String>
        synchronized(lock) {
            chatStops = if (enabled) chatTasks.stopHandlers else emptyList()
            imageIds = imageTasks.keys.toList()
        }
        chatStops.forEach { runCatching { it() } }
        imageIds.forEach { runCatching { imageGenerationController.stop(it) } }
    }

    internal fun stopTask(id: String, started: Long, image: Boolean) {
        if (image) {
            if (synchronized(lock) { imageTasks[id]?.startedAtMs == started }) imageGenerationController.stop(id)
        } else synchronized(lock) { chatTasks.stopHandler(id, started) }?.invoke()
    }

    fun currentSummary(nowMs: Long = System.currentTimeMillis()): LiveTaskSummary? = synchronized(lock) {
        LiveUpdatePlanner.summarize(chatTasks.tasks, imageTasks.values, nowMs)?.copy(promoted = enabled)
    }

    private fun syncNow(force: Boolean) {
        val summary = currentSummary()
        if (summary == null) {
            trailingUpdate?.cancel()
            trailingUpdate = null
            stopImageTicker()
            lastNotification = null
            BackgroundTaskService.stop(appContext)
            return
        }

        if (summary.kind == LiveTaskKind.IMAGE) {
            ensureImageTicker()
        } else {
            stopImageTicker()
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val prev = lastNotification
        val sameVisual = prev != null &&
            prev.kind == summary.kind &&
            prev.conversationId == summary.conversationId &&
            prev.taskCount == summary.taskCount &&
            prev.progress == summary.progress &&
            prev.chatPhase == summary.chatPhase &&
            prev.imageStage == summary.imageStage &&
            prev.searchSourceCount == summary.searchSourceCount &&
            prev.title == summary.title &&
            prev.detail == summary.detail
        if (!force && sameVisual) return
        if (!force && prev != null && nowElapsed - lastPushAtMs < UPDATE_THROTTLE_MS &&
            prev.chatPhase == summary.chatPhase && prev.imageStage == summary.imageStage
        ) {
            if (trailingUpdate?.isActive != true) trailingUpdate = scope.launch {
                delay(UPDATE_THROTTLE_MS - (nowElapsed - lastPushAtMs))
                trailingUpdate = null
                syncNow(force = false)
            }
            return
        }

        lastNotification = summary
        lastPushAtMs = nowElapsed
        BackgroundTaskService.startOrUpdate(appContext, summary)
    }

    private fun ensureImageTicker() {
        if (imageTickerJob?.isActive == true) return
        imageTickerJob = scope.launch {
            while (isActive) {
                delay(IMAGE_STAGE_TICK_MS)
                val summary = currentSummary()
                if (summary == null || summary.kind != LiveTaskKind.IMAGE) break
                if (lastNotification?.imageStage != summary.imageStage) {
                    syncNow(force = true)
                }
            }
        }
    }

    private fun stopImageTicker() {
        imageTickerJob?.cancel()
        imageTickerJob = null
    }

    private companion object {
        const val UPDATE_THROTTLE_MS = 900L
        const val IMAGE_STAGE_TICK_MS = 2_000L
    }
}
