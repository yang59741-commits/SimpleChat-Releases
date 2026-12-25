package com.simplechat.app.media.offline

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import com.simplechat.app.R
import com.simplechat.app.data.Res
import com.simplechat.app.data.isStorageFull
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

internal fun asrResponseOffset(status: Int, range: String?, length: Long, offset: Long, expected: Long): Long? {
    if (expected <= 0 || offset !in 0 until expected) return null
    val start = when (status) {
        200 -> 0L
        206 -> if (range == "bytes $offset-${expected - 1}/$expected") offset else return null
        else -> return null
    }
    return start.takeIf { length == -1L || length == expected - start }
}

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
    val holdToSpeak: Boolean = false,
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
    internal val appContext = context.applicationContext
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

    fun setHoldToSpeak(hold: Boolean) = savePrefs(_prefs.value.copy(holdToSpeak = hold))

    fun setIncludeEmotionHint(include: Boolean) {
        savePrefs(_prefs.value.copy(includeEmotionHint = include))
    }

    @Synchronized fun startDownload() {
        if (downloadJob?.isCompleted == false) return
        _state.value = OfflineAsrModelState.Downloading(0f, 0L, MODEL_BYTES)
        try {
            androidx.core.content.ContextCompat.startForegroundService(appContext,
                android.content.Intent(appContext, OfflineModelDownloadService::class.java))
        } catch (_: RuntimeException) {
            _state.value = OfflineAsrModelState.Error(Res.get(R.string.asr_background_error))
            return
        }
        val pendingDelete = synchronized(callLock) { deleteJob }
        downloadJob = scope.launch {
            try {
                pendingDelete?.join()
                modelDir.mkdirs()
                if (modelDir.usableSpace < remainingDownloadBytes()) throw DownloadProblem(R.string.asr_space_error)

                // 1. 先下 tokens.txt（体积 ~300 KB，先验证网络连通性）
                downloadWithFallback(
                    urls = TOKENS_URLS,
                    target = tokensFile,
                    expected = TOKENS_BYTES,
                    sha256 = TOKENS_SHA,
                    onProgress = { _, _ -> },
                )

                // 2. 再下 model.int8.onnx（~228 MB）
                downloadWithFallback(
                    urls = MODEL_URLS,
                    target = modelFile,
                    expected = MODEL_BYTES,
                    sha256 = MODEL_SHA,
                    onProgress = { done, total ->
                        val denom = total
                        val ratio = (done.toFloat() / denom.toFloat()).coerceIn(0f, 0.99f)
                        _state.value = OfflineAsrModelState.Downloading(ratio, done, denom)
                    },
                )

                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                prefs.edit().putBoolean(KEY_VERIFIED, true).apply()
                val ready = inspectLocalState()
                _state.value = ready
                if (ready is OfflineAsrModelState.Ready) {
                    savePrefs(_prefs.value.copy(enabled = true))
                }
            } catch (_: CancellationException) {
                _state.value = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { inspectLocalState() }
            } catch (e: Exception) {
                _state.value = OfflineAsrModelState.Error(Res.get((e as? DownloadProblem)?.res ?: R.string.asr_network_error))
            }
        }
    }

    @Synchronized fun cancelDownload() {
        synchronized(callLock) {
            downloadJob?.cancel()
            activeCall?.cancel()
        }
    }

    @Synchronized fun deleteModel() {
        cancelDownload()
        savePrefs(_prefs.value.copy(enabled = false))
        _state.value = OfflineAsrModelState.NotDownloaded
        val removeFiles = {
            runCatching {
                prefs.edit().remove(KEY_VERIFIED).apply()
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
        expected: Long,
        sha256: String,
        onProgress: (Long, Long) -> Unit,
    ) {
        val ctx = kotlinx.coroutines.currentCoroutineContext()
        val part = File(modelDir, "${target.name}.part")
        val client = NetworkRouting.client(httpClient, "asr").newBuilder()
            .connectTimeout(25, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

        fun installPart() {
            java.nio.file.Files.move(part.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }
        if (verified(target, expected, sha256)) return
        var failure: Exception? = null
        for (url in urls) {
            ctx.ensureActive()
            if (part.length() >= expected) {
                if (verified(part, expected, sha256)) { installPart(); return }
                part.delete()
            }
            val offset = part.length()
            if (modelDir.usableSpace < expected - offset) throw DownloadProblem(R.string.asr_space_error)
            val request = Request.Builder().url(url).header("Accept-Encoding", "identity").apply {
                if (offset > 0) header("Range", "bytes=$offset-")
            }.build()
            try {
                val call = synchronized(callLock) { ctx.ensureActive(); client.newCall(request).also { activeCall = it } }
                call.execute().use { response ->
                    if (response.code !in listOf(200, 206)) throw DownloadProblem(R.string.asr_network_error)
                    val body = response.body
                    var written = asrResponseOffset(response.code, response.header("Content-Range"),
                        body.contentLength(), offset, expected) ?: throw DownloadProblem(R.string.asr_integrity_error)
                    val append = written > 0
                    if (modelDir.usableSpace + (if (append) 0 else offset) < expected - written) {
                        throw DownloadProblem(R.string.asr_space_error)
                    }
                    var reported = written
                    body.byteStream().use { input ->
                        FileOutputStream(part, append).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                ctx.ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                if (written + n > expected) throw DownloadProblem(R.string.asr_integrity_error)
                                output.write(buf, 0, n)
                                written += n
                                if (written - reported >= 256 * 1024 || written == expected) {
                                    onProgress(written, expected)
                                    reported = written
                                }
                            }
                        }
                    }
                    if (expected <= 0 || written != expected) throw DownloadProblem(R.string.asr_network_error)
                }
                if (!verified(part, expected, sha256)) {
                    part.delete()
                    throw DownloadProblem(R.string.asr_integrity_error)
                }
                ctx.ensureActive()
                installPart()
                return
            } catch (e: Exception) {
                ctx.ensureActive()
                if (e is DownloadProblem && e.res == R.string.asr_space_error) throw e
                if (e is java.io.IOException && e.isStorageFull()) throw DownloadProblem(R.string.asr_space_error)
                failure = e
            } finally {
                synchronized(callLock) { activeCall = null }
            }
        }
        throw failure ?: DownloadProblem(R.string.asr_network_error)
    }

    private suspend fun verified(file: File, expected: Long, sha256: String): Boolean {
        val ctx = kotlinx.coroutines.currentCoroutineContext()
        if (file.length() != expected) return false
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                ctx.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) } == sha256
    }

    private class DownloadProblem(val res: Int) : java.io.IOException()

    private fun remainingDownloadBytes(): Long = listOf(modelFile to MODEL_BYTES, tokensFile to TOKENS_BYTES).sumOf { (file, total) ->
        if (file.length() == total) 0L else total - File(modelDir, "${file.name}.part").length().coerceIn(0L, total)
    }

    fun isMeteredNetwork(): Boolean {
        val cm = appContext.getSystemService(android.net.ConnectivityManager::class.java)
        return cm.isActiveNetworkMetered || cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) != true
    }

    private fun cleanupPartFiles() {
        modelDir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { runCatching { it.delete() } }
    }

    private suspend fun inspectLocalState(): OfflineAsrModelState {
        val m = modelFile
        val t = tokensFile
        return if (m.isFile && m.length() == MODEL_BYTES && t.isFile && t.length() == TOKENS_BYTES) {
            if (!prefs.getBoolean(KEY_VERIFIED, false)) {
                if (!verified(t, TOKENS_BYTES, TOKENS_SHA) || !verified(m, MODEL_BYTES, MODEL_SHA)) {
                    return OfflineAsrModelState.Error(Res.get(R.string.asr_integrity_error))
                }
                prefs.edit().putBoolean(KEY_VERIFIED, true).apply()
            }
            OfflineAsrModelState.Ready(m.length() + t.length())
        } else {
            OfflineAsrModelState.NotDownloaded
        }
    }

    private fun readPrefs(localState: OfflineAsrModelState): OfflineAsrPrefs = OfflineAsrPrefs(
        enabled = prefs.getBoolean(KEY_ENABLED, false) && localState is OfflineAsrModelState.Ready,
        includeEmotionHint = prefs.getBoolean(KEY_EMOTION_HINT, true),
        holdToSpeak = prefs.getBoolean(KEY_HOLD, false),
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
                .putBoolean(KEY_HOLD, next.holdToSpeak)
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
        private const val KEY_VERIFIED = "verified_2365baea"
        private const val KEY_ENABLED = "offline_enabled"
        private const val KEY_HOLD = "hold_to_speak"
        private const val KEY_EMOTION_HINT = "include_emotion_hint"
        private const val MODEL_FILENAME = "model.int8.onnx"
        private const val TOKENS_FILENAME = "tokens.txt"
        // Hugging Face revision below: model digest is its LFS oid, tokens digest is the raw UTF-8 file.
        private const val MODEL_BYTES = 239_233_841L
        private const val MODEL_SHA = "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"
        private const val TOKENS_BYTES = 315_894L
        private const val TOKENS_SHA = "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"
        private const val REPO_PATH = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07"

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
