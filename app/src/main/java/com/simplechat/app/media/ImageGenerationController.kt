package com.simplechat.app.media

import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ImageGenerationState(
    val records: List<ImageGeneration> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val loaded: Boolean = false,
    val pendingRequests: List<ImageGeneration> = emptyList(),
)

/** App-owned requests remain alive when either of their presentation pages closes. */
class ImageGenerationController(
    private val historyStore: ImageHistoryStore,
    private val scope: CoroutineScope,
    private val config: suspend () -> MediaConfig,
    private val materialize: suspend (Attachment) -> Attachment,
    private val generate: suspend (MediaConfig, String, List<Attachment>) -> Attachment,
    private val onChanged: suspend (ImageGeneration) -> Unit = {},
) {
    private val mutableState = MutableStateFlow(ImageGenerationState())
    val state: StateFlow<ImageGenerationState> = mutableState.asStateFlow()
    private val jobs = mutableMapOf<String, Job>()
    private var loadingJob = load()

    private fun load() = scope.async {
        mutableState.update { it.copy(loading = true, error = null) }
        try {
            // New requests await this load, so every persisted RUNNING record belongs to
            // the previous process. Reopening a page never reloads a healthy controller.
            val records = historyStore.load()
            records.filter { it.resultMessageId.isNotBlank() }.forEach { notifyChanged(it) }
            val loadedIds = records.mapTo(mutableSetOf()) { it.id }
            synchronized(jobs) {
                mutableState.update { value ->
                    value.copy(records = records, loading = false, loaded = true,
                        pendingRequests = value.pendingRequests.filterNot { it.id in loadedIds })
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            mutableState.update { it.copy(loading = false, loaded = false, error = errorText(error)) }
        }
    }

    suspend fun awaitReady() {
        loadingJob.await()
        check(state.value.loaded) { state.value.error ?: "Unable to load image history" }
    }

    fun retryLoad(): Job {
        if (loadingJob.isActive || state.value.loaded) return loadingJob
        return load().also { loadingJob = it }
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
    ): String {
        require(prompt.isNotBlank()) { "Image description is empty" }
        val startRequest = synchronized(jobs) {
            if (jobs.containsKey(id) || state.value.records.any { it.id == id }) return id
            val original = ImageGeneration(id = id, prompt = prompt, referenceImages = references,
                referenceSource = referenceSource, sourceConversationId = sourceConversationId,
                sourceMessageId = sourceMessageId, resultMessageId = resultMessageId, managedReply = managedReply)
            val start = CompletableDeferred<Unit>()
            jobs[id] = scope.launch(start = CoroutineStart.UNDISPATCHED) { execute(original, start) }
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

    suspend fun delete(id: String): ImageHistoryDeletion {
        awaitReady()
        val job = synchronized(jobs) { jobs[id] }
        job?.cancel()
        job?.join()
        val deletion = historyStore.delete(id)
        mutableState.update { it.copy(records = it.records.filterNot { record -> record.id == id }) }
        return deletion
    }

    private suspend fun execute(original: ImageGeneration, start: CompletableDeferred<Unit>) {
        var begun = false
        var completed = false
        val started = System.nanoTime()
        try {
            // Register the job before exposing pending state, even if an observer stops it immediately.
            withContext(NonCancellable) { start.await() }
            currentCoroutineContext().ensureActive()
            awaitReady()
            if (state.value.records.any { it.id == original.id }) return
            val snapshot = config()
            // A stop during the write must see that the record was created.
            val record = withContext(NonCancellable) {
                historyStore.begin(original.copy(imageModel = snapshot.imageModel)).also { begun = true }
            }
            currentCoroutineContext().ensureActive()
            publish(record)
            currentCoroutineContext().ensureActive()
            val references = record.referenceImages.map { materialize(it) }
            val image = generate(snapshot, record.prompt, references)
            val seconds = ((System.nanoTime() - started) / 1_000_000_000).toInt().coerceAtLeast(1)
            withContext(NonCancellable) {
                val result = try { historyStore.complete(record.id, image, seconds) }
                catch (writeError: Exception) {
                    report(writeError)
                    record.copy(status = ImageGenerationStatus.SUCCEEDED, image = image, seconds = seconds)
                }
                completed = true
                publish(result)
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
