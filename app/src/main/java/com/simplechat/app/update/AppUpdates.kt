package com.simplechat.app.update

import android.content.Context
import com.simplechat.app.BuildConfig
import com.simplechat.app.R
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

internal data class AppUpdateState(
    val release: AppRelease? = null,
    val checking: Boolean = false,
    val current: Boolean = false,
    val progress: Int? = null,
    val ready: File? = null,
    val error: Int? = null,
) {
    val hasNotice get() = release != null
}

internal class AppUpdates(private val context: Context, base: OkHttpClient) {
    private val prefs = context.getSharedPreferences("public_release", Context.MODE_PRIVATE)
    private val client = AppUpdateClient(base)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(AppUpdateState())
    val state = mutable.asStateFlow()
    private var downloadJob: Job? = null

    fun startDailyChecks() {
        scope.launch {
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                check(quiet = true)
                val age = (System.currentTimeMillis() - prefs.getLong("checked", 0)).coerceAtLeast(0L)
                kotlinx.coroutines.delay((86_400_000L - age).coerceIn(60_000L, 86_400_000L))
            }
        }
    }

    @Synchronized
    fun check(quiet: Boolean = false) {
        if (mutable.value.checking || mutable.value.progress != null) return
        val now = System.currentTimeMillis()
        val previous = prefs.getString("installed", null)
        val sameInstall = previous == BuildConfig.VERSION_NAME
        if (previous != null && !sameInstall) {
            val dir = AppUpdateInstaller.directory(context)
            dir.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("Fu-chat-") && it.name.endsWith("-public.apk") }.forEach { it.delete() }
        }
        if (sameInstall && mutable.value.release == null) {
            val cached = prefs.getString("release", null)?.let { runCatching { Json.decodeFromString<AppRelease>(it) }.getOrNull() }
            if (cached != null) publish(cached)
        }
        if (quiet && sameInstall && now - prefs.getLong("checked", 0) in 0 until 86_400_000L) return
        prefs.edit().putString("installed", BuildConfig.VERSION_NAME).putLong("checked", now).apply {
            if (!sameInstall) remove("release")
        }.apply()
        mutable.update { it.copy(checking = true, error = null) }
        scope.launch {
            try {
                val release = client.check(BuildConfig.VERSION_NAME)
                prefs.edit().putString("release", release?.let { Json.encodeToString(AppRelease.serializer(), it) }).apply()
                publish(release)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (!quiet) mutable.update { it.copy(error = if (e is UpdateFailure && e.reason == UpdateFailure.Reason.RATE_LIMIT) R.string.update_rate_limit else R.string.update_check_failed) }
            } finally { mutable.update { it.copy(checking = false) } }
        }
    }

    private fun publish(release: AppRelease?) {
        val file = release?.let { File(AppUpdateInstaller.directory(context), it.fileName) }?.takeIf { it.isFile }
        mutable.update { it.copy(release = release, current = release == null, ready = file) }
    }

    @Synchronized
    fun download() {
        val release = mutable.value.release ?: return
        if (downloadJob?.isActive == true || mutable.value.checking) return
        mutable.update { it.copy(progress = 0, error = null) }
        downloadJob = scope.launch {
            try {
                val file = client.download(release, AppUpdateInstaller.directory(context)) { value -> mutable.update { it.copy(progress = value) } }
                AppUpdateInstaller.verify(context, file, release.versionName)
                mutable.update { it.copy(ready = file) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mutable.update { it.copy(error = if (e is UpdateFailure) R.string.update_invalid_file else R.string.update_download_failed) }
            } finally { mutable.update { it.copy(progress = null) } }
        }.also { job -> job.invokeOnCompletion { if (job.isCancelled) mutable.update { it.copy(progress = null) } } }
    }

    fun cancel() { downloadJob?.cancel() }
    fun discardInvalid(file: File) {
        if (mutable.value.ready == file) {
            file.delete()
            mutable.update { it.copy(ready = null, error = R.string.update_invalid_file) }
        }
    }

    companion object { const val RELEASE_PAGE = "https://github.com/yang59741-commits/SimpleChat-Releases/releases" }
}
