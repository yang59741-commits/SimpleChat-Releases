package com.simplechat.app.media

import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ImageGenerationState(
    val records: List<ImageGeneration> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val loaded: Boolean = false,
    val damagedCount: Int = 0,
    val pendingRequests: List<ImageGeneration> = emptyList(),
)

/** App-owned requests remain alive when either of their presentation pages closes. */
class ImageGenerationController(
    internal val historyStore: ImageHistoryStore,
    private val scope: CoroutineScope,
    private val config: suspend () -> MediaConfig,
    private val materialize: suspend (Attachment) -> Attachment,
    private val generateWithOptions: suspend (MediaConfig, String, List<Attachment>, ImageOptions) -> Attachment,
    private val onChanged: suspend (ImageGeneration) -> Unit = {},
    private val onSucceeded: suspend (ImageGeneration) -> Unit = {},
    private val saveChatSticker: (suspend (Attachment, String) -> Unit)? = null,
    private val filterPendingSync: (suspend (List<ImageGeneration>) -> List<ImageGeneration>)? = null,
) {
    /** 兼容既有 3 参数生图构造（单元测试与无自定义选项调用方）。 */
    constructor(
        historyStore: ImageHistoryStore,
        scope: CoroutineScope,
        config: suspend () -> MediaConfig,
        materialize: suspend (Attachment) -> Attachment,
        generate: suspend (MediaConfig, String, List<Attachment>) -> Attachment,
        onChanged: suspend (ImageGeneration) -> Unit = {},
    ) : this(
        historyStore = historyStore,
        scope = scope,
        config = config,
        materialize = materialize,
        generateWithOptions = { cfg, prompt, refs, _ -> generate(cfg, prompt, refs) },
        onChanged = onChanged,
    )

    private val mutableState = MutableStateFlow(ImageGenerationState())
    val state: StateFlow<ImageGenerationState> = mutableState.asStateFlow()
    private val jobs = mutableMapOf<String, Job>()
    private val historyEdits = Mutex()
    private var loadingJob = load()

    private fun load() = scope.async(Dispatchers.IO) {
        mutableState.update { it.copy(loading = true, error = null) }
        try {
            // New requests await this load, so every persisted RUNNING record belongs to
            // the previous process. Reopening a page never reloads a healthy controller.
            val activeIds = synchronized(jobs) { jobs.keys.toSet() }
            val records = historyStore.load(activeIds)
            val bound = records.filter { it.resultMessageId.isNotBlank() }
            val toSync = if (bound.isEmpty()) {
                emptyList()
            } else if (filterPendingSync != null) {
                try {
                    filterPendingSync.invoke(bound)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    bound
                }
            } else {
                bound
            }
            toSync.forEach { notifyChanged(it) }
            val loadedIds = records.mapTo(mutableSetOf()) { it.id }
            synchronized(jobs) {
                mutableState.update { value ->
                    value.copy(records = records, loading = false, loaded = true, damagedCount = historyStore.damagedCount,
                        pendingRequests = value.pendingRequests.filterNot { it.id in loadedIds })
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            mutableState.update { it.copy(loading = false, loaded = false, error = errorText(error)) }
        }
    }

    /** 当前进程是否存在活跃进行中的生图任务（仅查内存态，不阻塞等待历史图库磁盘加载）。 */
    fun hasActiveJobs(): Boolean = synchronized(jobs) { jobs.isNotEmpty() }

    suspend fun awaitReady() {
        loadingJob.await()
        check(state.value.loaded) { state.value.error ?: "Unable to load image history" }
    }

    fun retryLoad(): Job {
        if (loadingJob.isActive || state.value.loaded) return loadingJob
        return load().also { loadingJob = it }
    }

    /** 备份恢复后刷新内存态（不中断当前进行中的生成任务）。 */
    suspend fun reloadAfterRestore() {
        awaitReady()
        historyEdits.withLock {
            // Restore only inserts missing records. Never recover or overwrite a live request.
            val restored = historyStore.snapshotForBackup()
            mutableState.update { value ->
                val known = value.records.mapTo(HashSet()) { it.id }
                value.copy(records = (value.records + restored.filterNot { it.id in known }).sortedBy { it.createdAt })
            }
        }
    }

    fun submit(
        prompt: String,
        references: List<Attachment> = emptyList(),
        sourceConversationId: String = "",
        sourceMessageId: String = "",
        resultMessageId: String = "",
        managedReply: Boolean = true,
        id: String = UUID.randomUUID().toString(),
        referenceSource: ImageReferenceSource? = if (references.isEmpty()) null else ImageReferenceSource.SELECTED,
        options: ImageOptions = ImageOptions(),
        anchorImage: Attachment? = null,
        sketchNote: String = "",
        vaultLabels: List<String> = emptyList(),
        usageSource: String = if (managedReply) "panel" else "chat",
        effectivePrompt: String = prompt,
        stickerLabel: String = "",
        removeStickerBackground: Boolean = true,
        confirmedSticker: MediaConfig? = null,
    ): String {
        require(prompt.isNotBlank()) { "Image description is empty" }
        val startRequest = synchronized(jobs) {
            if (jobs.containsKey(id) || state.value.records.any { it.id == id }) return id
            val original = ImageGeneration(
                id = id,
                prompt = prompt,
                effectivePrompt = effectivePrompt,
                stickerLabel = stickerLabel,
                referenceImages = references,
                referenceSource = referenceSource,
                sourceConversationId = sourceConversationId,
                sourceMessageId = sourceMessageId,
                resultMessageId = resultMessageId,
                managedReply = managedReply,
                usageSource = usageSource,
                options = options,
                anchorImage = anchorImage,
                sketchNote = sketchNote,
                vaultLabels = vaultLabels,
                estimatedCostFen = -1,
            )
            val start = CompletableDeferred<Unit>()
            jobs[id] = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                execute(original, start, removeStickerBackground, confirmedSticker)
            }
            mutableState.update { it.copy(pendingRequests = it.pendingRequests + original) }
            start
        }
        startRequest.complete(Unit)
        return id
    }

    suspend fun await(id: String): ImageGeneration {
        awaitReady()
        synchronized(jobs) { jobs[id] }?.join()
        return state.value.records.firstOrNull { it.id == id }
            ?: error(state.value.error ?: "Image request does not exist")
    }

    fun stop(id: String) { synchronized(jobs) { jobs[id] }?.cancel() }

    suspend fun toggleFavorite(id: String): ImageGeneration? {
        awaitReady()
        return historyEdits.withLock {
            val updated = historyStore.toggleFavorite(id) ?: return@withLock null
            mutableState.update { value ->
                value.copy(records = value.records.map { if (it.id == id) it.copy(favorite = updated.favorite) else it })
            }
            updated
        }
    }

    suspend fun delete(id: String): ImageHistoryDeletion {
        awaitReady()
        val job = synchronized(jobs) { jobs[id] }
        job?.cancel()
        job?.join()
        return historyEdits.withLock {
            val deletion = historyStore.delete(id)
            mutableState.update { it.copy(records = it.records.filterNot { record -> record.id == id }) }
            deletion
        }
    }

    suspend fun deleteByConversationIds(ids: Set<String>) {
        if (ids.isNotEmpty()) deleteMatching({ it.sourceConversationId in ids }) { historyStore.deleteByConversationIds(ids) }
    }

    suspend fun deleteByMessageIds(ids: Set<String>) {
        if (ids.isNotEmpty()) deleteMatching({ it.resultMessageId in ids || it.sourceMessageId in ids }) {
            historyStore.deleteByMessageIds(ids)
        }
    }

    suspend fun clearAll() = deleteMatching({ true }) { historyStore.clearAll() }

    private suspend fun deleteMatching(matches: (ImageGeneration) -> Boolean, remove: suspend () -> ImageHistoryDeletion) {
        awaitReady()
        val toCancel = synchronized(jobs) {
            val value = state.value
            (value.records + value.pendingRequests).filter(matches).mapNotNull { jobs[it.id] }
        }
        toCancel.forEach { it.cancel() }
        toCancel.forEach { it.join() }
        historyEdits.withLock {
            remove()
            mutableState.update { value ->
                value.copy(records = value.records.filterNot(matches), pendingRequests = value.pendingRequests.filterNot(matches))
            }
        }
    }

    private suspend fun execute(
        original: ImageGeneration,
        start: CompletableDeferred<Unit>,
        removeStickerBackground: Boolean,
        confirmedSticker: MediaConfig?,
    ) {
        var begun = false
        var completed = false
        val started = System.nanoTime()
        try {
            // Register the job before exposing pending state, even if an observer stops it immediately.
            withContext(NonCancellable) { start.await() }
            currentCoroutineContext().ensureActive()
            awaitReady()
            if (state.value.records.any { it.id == original.id }) return
            val snapshot = if (original.isChatSticker) confirmedSticker ?: config().forStickerDrawing() else config()
            // A stop during the write must see that the record was created.
            val record = withContext(NonCancellable) {
                historyStore.begin(original.copy(imageModel = snapshot.imageModel, estimatedCostFen = ImageOptions.estimatedCostFen(
                    original.referenceImages.size, original.options, ImageOptions.pricingModel(snapshot)))).also { begun = true }
            }
            currentCoroutineContext().ensureActive()
            publish(record)
            currentCoroutineContext().ensureActive()
            val references = record.referenceImages.map { materialize(it) }
            val generated = generateWithOptions(snapshot, record.effectivePrompt, references, record.options)
            val seconds = ((System.nanoTime() - started) / 1_000_000_000).toInt().coerceAtLeast(1)
            val costFen = ImageOptions.estimatedCostFen(references.size, record.options, ImageOptions.pricingModel(snapshot), generated)
            withContext(NonCancellable) {
                // 预览和表情库共用结果，抠图失败时保留已付费的原图。
                val image = if (record.isChatSticker && removeStickerBackground) {
                    try {
                        withContext(Dispatchers.Default) { cutOutGeneratedSticker(generated) }
                    } catch (error: Exception) {
                        report(error)
                        generated
                    }
                } else generated
                // 只在这次网络请求成功时入库。历史回放、切换会话、恢复备份都不能重复创建贴纸。
                val stickerSaveFailed = if (record.isChatSticker) {
                    try {
                        checkNotNull(saveChatSticker).invoke(image, record.stickerLabel)
                        false
                    } catch (error: Exception) {
                        report(error)
                        true
                    }
                } else false
                val result = try { historyStore.complete(record.id, image, seconds, costFen, stickerSaveFailed) }
                catch (writeError: Exception) {
                    report(writeError)
                    record.copy(status = ImageGenerationStatus.SUCCEEDED, image = image, seconds = seconds, estimatedCostFen = costFen, stickerSaveFailed = stickerSaveFailed)
                }
                completed = true
                publish(result)
                runCatching { onSucceeded(result) }
            }
        } catch (cancelled: CancellationException) {
            if (!completed) withContext(NonCancellable) {
                try {
                    if (!begun) {
                        awaitReady()
                        if (state.value.records.none { it.id == original.id }) historyStore.begin(original)
                    }
                    historyStore.stop(original.id)?.let { publish(it) }
                }
                catch (error: Exception) { report(error) }
            }
            throw cancelled
        } catch (error: Exception) {
            withContext(NonCancellable) {
                try {
                    if (!begun && state.value.loaded) {
                        historyStore.begin(original)
                        begun = true
                    }
                    if (begun && !completed) publish(historyStore.fail(original.id, errorText(error)))
                    else report(error)
                } catch (writeError: Exception) {
                    report(writeError)
                    if (!begun) publish(original.copy(status = ImageGenerationStatus.FAILED,
                        error = "${errorText(error)}; request could not be saved: ${errorText(writeError)}"))
                }
            }
        } finally {
            synchronized(jobs) {
                jobs.remove(original.id)
                mutableState.update { value ->
                    value.copy(pendingRequests = value.pendingRequests.filterNot { it.id == original.id })
                }
            }
        }
    }

    private suspend fun publish(record: ImageGeneration) {
        // Subscribers may read the corresponding chat row as soon as this state arrives.
        notifyChanged(record)
        mutableState.update { value ->
            val index = value.records.indexOfFirst { it.id == record.id }
            value.copy(
                records = if (index < 0) value.records + record else value.records.toMutableList().also { it[index] = record },
                pendingRequests = value.pendingRequests.filterNot { it.id == record.id },
            )
        }
    }

    private suspend fun notifyChanged(record: ImageGeneration) {
        try { onChanged(record) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { report(error) }
    }

    private fun report(error: Exception) { mutableState.update { it.copy(error = errorText(error)) } }
    private fun errorText(error: Exception): String =
        if (error is AppTextException) error.text.resolve() else error.message ?: "Image generation failed"
}
