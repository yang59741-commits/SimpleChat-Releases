package com.simplechat.app.zine

import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.MagazineCoverChannels
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface MagazineDrawResult {
    data object Attached : MagazineDrawResult
    data object Skipped : MagazineDrawResult
    data class Failed(val message: String?) : MagazineDrawResult
}

// 旧刊没有来源标记，只有用户在补画或重画时核对过的那张图可以上传。
internal fun ZineIssue.magazineSource(confirmedSource: String? = null): String? {
    val source = checkInCover() ?: return null
    if (confirmedSource != null) return source.takeIf { it == confirmedSource }
    return source.takeIf { coverIsArtwork || days.any { it.done && it.rewardFile == source } }
}

internal class ZineMagazineCovers(
    private val scope: CoroutineScope,
    private val store: ZineStore,
    private val config: suspend () -> MagazineCoverChannels?,
    private val loadArtwork: suspend (String) -> Pair<ByteArray, String>?,
    private val loadLayoutReference: suspend (String) -> ByteArray? = { null },
    private val generate: suspend (MagazineCoverChannels, String, ByteArray, String, ByteArray?, suspend () -> Boolean) -> Attachment,
    private val save: suspend (String, Attachment) -> String = store::saveCoverImage,
) {
    private class ActiveDraw(
        val source: String,
        val job: Job?,
        val monthKey: String,
        val template: MagazineCoverTemplate,
    )

    private val inFlight = MutableStateFlow<Map<String, ActiveDraw>>(emptyMap())
    val drawing = inFlight.map { it.keys }

    fun drawMissing(issueId: String, confirmedSource: String? = null, onDone: (MagazineDrawResult) -> Unit) {
        scope.launch { onDone(drawDetailed(issueId, confirmedSource, replace = false)) }
    }

    fun redraw(issueId: String, confirmedSource: String? = null, onDone: (MagazineDrawResult) -> Unit) {
        scope.launch { onDone(drawDetailed(issueId, confirmedSource, replace = true)) }
    }

    fun onCoverChanged(issueId: String, scheduled: Boolean) = scope.launch {
        draw(issueId, scheduled = scheduled)
    }

    private suspend fun drawDetailed(
        issueId: String,
        confirmedSource: String?,
        replace: Boolean,
    ): MagazineDrawResult {
        val result = draw(issueId, scheduled = false, manual = true, replace = replace, confirmedSource = confirmedSource)
        return when {
            result.getOrNull() == true -> MagazineDrawResult.Attached
            result.isSuccess -> MagazineDrawResult.Skipped
            else -> {
                val error = result.exceptionOrNull()
                val message = if (error is AppTextException || error is AppTextIOException) error.userMessage() else null
                MagazineDrawResult.Failed(message)
            }
        }
    }

    // Only issue/cover creation, explicit backfill, and explicit redraw may start a paid request. Opening the shelf never does.
    internal suspend fun draw(
        issueId: String,
        scheduled: Boolean,
        manual: Boolean = false,
        replace: Boolean = false,
        confirmedSource: String? = null,
    ): Result<Boolean> {
        fun eligibleIssue(): ZineIssue? {
            val state = store.read()
            if (!state.settings.allowsCloud(scheduled) || (!manual && !state.settings.autoCover)) return null
            val candidate = state.issues.firstOrNull { it.id == issueId && !it.isFinalized() && (replace || it.magazineCoverFile == null) }
                ?: return null
            return candidate
        }

        val issue = withContext(Dispatchers.IO) { eligibleIssue() } ?: return Result.success(false)
        val approved = confirmedSource.takeIf { manual }
        val source = issue.magazineSource(approved) ?: return Result.success(false)
        val monthKey = issue.monthKey()
        val month = ZineMagazineDesign.resolvedMonth(parseIssueYearMonth(issue)?.monthValue ?: 0, issue.seasonAnimal)
        val currentJob = currentCoroutineContext()[Job]
        val superseded: Job?
        // 同月并行绘制时，正在生成的版式也要算作已用。这里的 store 已经加载。
        val entry = synchronized(inFlight) {
            val current = inFlight.value
            val existing = current[issueId]
            if (existing != null && existing.source == source && existing.job?.isActive != false) {
                return Result.success(false)
            }
            superseded = existing?.job?.takeIf { it !== currentJob }
            val usedDesigns = store.read().issues
                .filter { it.id != issueId && it.magazineCoverFile != null && it.monthKey() == monthKey }
                .mapNotNull { it.magazineDesign } +
                current.values.filter { it !== existing && it.monthKey == monthKey }.map { it.template.code }
            val template = ZineMagazineDesign.pickTemplate(
                month = month,
                volume = issue.vol,
                seasonAnimal = issue.seasonAnimal,
                usedDesigns = usedDesigns,
                excludeDesign = if (replace) issue.magazineDesign else null,
                randomSeed = if (manual || replace) Random.Default.nextInt(1000) else null,
            )
            ActiveDraw(source, currentJob, monthKey, template).also { inFlight.value = current + (issueId to it) }
        }
        superseded?.cancel()
        return try {
            val binding = config() ?: return Result.success(false)
            val (artworkBytes, artworkMime) = withContext(Dispatchers.IO) { loadArtwork(source) }
                ?: throw AppTextException(R.string.media_err_image_unloaded)
            val template = entry.template
            val layoutRef = withContext(Dispatchers.IO) { loadLayoutReference(template.assetPath) }
                ?.takeIf { it.isNotEmpty() }
            if (config() != binding) return Result.success(false)
            val latest = eligibleIssue() ?: return Result.success(false)
            if (latest.magazineSource(approved) != source || latest.magazineCoverFile != issue.magazineCoverFile) {
                return Result.success(false)
            }
            val prompt = ZineMagazineDesign.editorialCoverPrompt(latest, template, month, hasLayoutRef = layoutRef != null)
            currentCoroutineContext().ensureActive()
            val image = generate(binding, prompt, artworkBytes, artworkMime, layoutRef) {
                // 原站返回失败时，用户可能已经换了连接、撤销云端权限或替换了原图。
                currentCoroutineContext().ensureActive()
                config() == binding && eligibleIssue() == latest
            }
            var savedName: String? = null
            val attached = try {
                withContext(Dispatchers.IO) {
                    val name = save(issueId, image)
                    savedName = name
                    ensureActive()
                    store.attachMagazineCover(
                        issueId = issueId,
                        sourceName = source,
                        fileName = name,
                        design = template.code,
                        fullCover = true,
                        replaceExisting = replace,
                    )
                }
            } catch (cancelled: CancellationException) {
                savedName?.let { name ->
                    withContext(NonCancellable + Dispatchers.IO) { store.discardUnusedCover(name) }
                }
                throw cancelled
            } catch (error: Exception) {
                savedName?.let { name ->
                    withContext(NonCancellable + Dispatchers.IO) { store.discardUnusedCover(name) }
                }
                throw error
            }
            Result.success(attached)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A failed editorial render leaves the original or prior cover intact and retryable.
            Result.failure(error)
        } finally {
            synchronized(inFlight) {
                if (inFlight.value[issueId] === entry) inFlight.value -= issueId
            }
        }
    }
}
