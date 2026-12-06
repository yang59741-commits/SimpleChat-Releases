package com.simplechat.app.media.offline

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import com.simplechat.app.net.NetworkRouting
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface OfflineAsrModelState {
    data object NotDownloaded : OfflineAsrModelState
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : OfflineAsrModelState
    data class Ready(val sizeBytes: Long) : OfflineAsrModelState
    data class Error(val message: String) : OfflineAsrModelState
}

data class OfflineAsrPrefs(
    val enabled: Boolean = false,
    val includeEmotionHint: Boolean = true,
)

/**
 * SenseVoice INT8 离线语音模型按需下载与存储管理器。
 *
 * - 绝不把 228MB 模型权重打进 APK；用户需要时在「语音设置」里一键下载到 `filesDir/asr/sensevoice/`；
 * - 优先走 `hf-mirror.com` 镜像，失败自动回退到 `huggingface.co` 官方源；
 * - 使用 `.part` 临时文件原子落盘，下载中断或取消不会留下损坏文件。
 */
class OfflineAsrModelManager(
    context: Context,
    private val httpClient: OkHttpClient,
) {
    private val appContext = context.applicationContext
    private val modelDir = File(appContext.filesDir, "asr/sensevoice")
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serialIo = Dispatchers.IO.limitedParallelism(1)

    private var downloadJob: Job? = null
    private var deleteJob: Job? = null
    private val callLock = Any()
    private val prefsLock = Any()
    private var prefsModified = false
    private var activeCall: okhttp3.Call? = null

    val modelFile: File get() = File(modelDir, MODEL_FILENAME)
    val tokensFile: File get() = File(modelDir, TOKENS_FILENAME)

    private val _state = MutableStateFlow<OfflineAsrModelState>(OfflineAsrModelState.NotDownloaded)
    val state: StateFlow<OfflineAsrModelState> = _state.asStateFlow()

    private val _prefs = MutableStateFlow(OfflineAsrPrefs())
    val preferences: StateFlow<OfflineAsrPrefs> = _prefs.asStateFlow()

    init {
        scope.launch {
            val local = inspectLocalState()
            synchronized(callLock) {
                if (downloadJob == null && deleteJob?.isActive != true && _state.value is OfflineAsrModelState.NotDownloaded) {
                    _state.value = local
                }
            }
            val loadedPrefs = readPrefs(local)
            synchronized(prefsLock) {
                if (!prefsModified) {
                    _prefs.value = loadedPrefs
                }
            }
        }
    }

    val isReady: Boolean get() = _state.value is OfflineAsrModelState.Ready

    fun setEnabled(enabled: Boolean) {
        val next = _prefs.value.copy(enabled = enabled && isReady)
        savePrefs(next)
    }

    fun setIncludeEmotionHint(include: Boolean) {
        savePrefs(_prefs.value.copy(includeEmotionHint = include))
    }

    fun startDownload() {
        if (downloadJob?.isCompleted == false) return
        val pendingDelete = synchronized(callLock) { deleteJob }
        downloadJob = scope.launch {
            try {
                pendingDelete?.join()
                modelDir.mkdirs()
                _state.value = OfflineAsrModelState.Downloading(0f, 0L, EXPECTED_TOTAL_BYTES)

                // 1. 先下 tokens.txt（体积 ~300 KB，先验证网络连通性）
                downloadWithFallback(
                    urls = TOKENS_URLS,
                    target = tokensFile,
                    minBytes = 10_000L,
                    onProgress = { _, _ -> },
                )

                // 2. 再下 model.int8.onnx（~228 MB）
                downloadWithFallback(
                    urls = MODEL_URLS,
                    target = modelFile,
                    minBytes = 50_000_000L,
                    onProgress = { done, total ->
                        val denom = if (total > 0L) total else EXPECTED_TOTAL_BYTES
                        val ratio = (done.toFloat() / denom.toFloat()).coerceIn(0f, 0.99f)
                        _state.value = OfflineAsrModelState.Downloading(ratio, done, denom)
                    },
                )

                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val ready = inspectLocalState()
                _state.value = ready
                if (ready is OfflineAsrModelState.Ready) {
                    savePrefs(_prefs.value.copy(enabled = true))
                }
            } catch (_: CancellationException) {
                cleanupPartFiles()
                _state.value = inspectLocalState()
            } catch (e: Exception) {
                cleanupPartFiles()
                _state.value = OfflineAsrModelState.Error(e.message?.take(180) ?: "Download failed")
            }
        }
    }

    fun cancelDownload() {
        synchronized(callLock) {
            downloadJob?.cancel()
            activeCall?.cancel()
        }
    }

    fun deleteModel() {
        cancelDownload()
        savePrefs(_prefs.value.copy(enabled = false))
        _state.value = OfflineAsrModelState.NotDownloaded
        val removeFiles = {
            runCatching {
                modelFile.delete()
                tokensFile.delete()
                cleanupPartFiles()
            }
            Unit
        }
        if (isMainThread()) {
            synchronized(callLock) {
                deleteJob = scope.launch(serialIo) { removeFiles() }
            }
        } else {
            removeFiles()
        }
    }

    private suspend fun downloadWithFallback(
        urls: List<String>,
        target: File,
        minBytes: Long,
        onProgress: (Long, Long) -> Unit,
    ) {
        var lastError: Exception? = null
        val client = NetworkRouting.client(httpClient, "asr")
            .newBuilder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        for (url in urls) {
            val part = File(target.parentFile, "${target.name}.part")
            try {
                if (part.exists()) part.delete()
                val request = Request.Builder().url(url).get().build()
                val ctx = kotlinx.coroutines.currentCoroutineContext()
                val call = synchronized(callLock) {
                    ctx.ensureActive()
                    client.newCall(request).also { activeCall = it }
                }
                call.execute().use { response ->
                    if (!response.isSuccessful) error("HTTP ${response.code}")
                    val body = response.body
                    val total = body.contentLength()
                    val buf = ByteArray(32 * 1024)
                    var written = 0L
                    var lastReport = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(part).use { output ->
                            while (true) {
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                written += read
                                if (written - lastReport >= 256 * 1024L || (total > 0 && written >= total)) {
                                    lastReport = written
                                    onProgress(written, total)
                                }
                            }
                            output.flush()
                        }
                    }
                    ctx.ensureActive()
                    if (written < minBytes) {
                        error("Downloaded file too small ($written bytes)")
                    }
                    if (target.exists()) target.delete()
                    if (!part.renameTo(target)) {
                        part.copyTo(target, overwrite = true)
                        part.delete()
                    }
                    return
                }
            } catch (cancelled: CancellationException) {
                part.delete()
                throw cancelled
            } catch (e: Exception) {
                part.delete()
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                lastError = e
            } finally {
                synchronized(callLock) { activeCall = null }
            }
        }
        throw lastError ?: IllegalStateException("Download failed")
    }

    private fun cleanupPartFiles() {
        modelDir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { runCatching { it.delete() } }
    }

    private fun inspectLocalState(): OfflineAsrModelState {
        val m = modelFile
        val t = tokensFile
        return if (m.isFile && m.length() >= 50_000_000L && t.isFile && t.length() >= 10_000L) {
            OfflineAsrModelState.Ready(m.length() + t.length())
        } else {
            OfflineAsrModelState.NotDownloaded
        }
    }

    private fun readPrefs(localState: OfflineAsrModelState): OfflineAsrPrefs = OfflineAsrPrefs(
        enabled = prefs.getBoolean(KEY_ENABLED, false) && localState is OfflineAsrModelState.Ready,
        includeEmotionHint = prefs.getBoolean(KEY_EMOTION_HINT, true),
    )

    private fun savePrefs(next: OfflineAsrPrefs) {
        synchronized(prefsLock) {
            prefsModified = true
            _prefs.value = next
        }
        val persist = {
            prefs.edit()
                .putBoolean(KEY_ENABLED, next.enabled)
                .putBoolean(KEY_EMOTION_HINT, next.includeEmotionHint)
                .apply()
        }
        if (isMainThread()) {
            scope.launch(serialIo) { persist() }
        } else {
            persist()
        }
    }

    private fun isMainThread(): Boolean = try {
        Looper.getMainLooper()?.thread === Thread.currentThread()
    } catch (_: Throwable) {
        false
    }

    companion object {
        private const val PREFS_NAME = "simplechat_offline_asr"
        private const val KEY_ENABLED = "offline_enabled"
        private const val KEY_EMOTION_HINT = "include_emotion_hint"
        private const val MODEL_FILENAME = "model.int8.onnx"
        private const val TOKENS_FILENAME = "tokens.txt"
        private const val EXPECTED_TOTAL_BYTES = 239_500_000L
        private const val REPO_PATH = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main"

        private val MODEL_URLS = listOf(
            "https://hf-mirror.com/$REPO_PATH/$MODEL_FILENAME",
            "https://huggingface.co/$REPO_PATH/$MODEL_FILENAME",
        )
        private val TOKENS_URLS = listOf(
            "https://hf-mirror.com/$REPO_PATH/$TOKENS_FILENAME",
            "https://huggingface.co/$REPO_PATH/$TOKENS_FILENAME",
        )
    }
}
