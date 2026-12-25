package com.simplechat.app.update

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.simplechat.app.BuildConfig
import com.simplechat.app.R
import com.simplechat.app.data.isStorageFull
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

private const val CHECK_INTERVAL = 24 * 60 * 60 * 1000L
private const val RETRY_DELAY = 30 * 60 * 1000L
private val cacheJson = Json { ignoreUnknownKeys = true }

internal fun updateCheckCooldown(checked: Long, now: Long): Long {
    val age = now - checked
    return if (checked > 0 && age in 0 until CHECK_INTERVAL) CHECK_INTERVAL - age else 0
}

internal fun verifyUpdateFile(file: File, verify: () -> Unit): Int? {
    if (!file.isFile) return R.string.update_missing_file
    return try {
        verify()
        null
    } catch (_: SecurityException) {
        file.delete()
        File(file.parentFile, "${file.name}.part").delete()
        R.string.update_invalid_file
    }
}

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
    private val client = AppUpdateClient(base) { AppUpdateInstaller.signingKey(context) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(AppUpdateState())
    val state = mutable.asStateFlow()
    private var downloadJob: Job? = null

    fun startDailyChecks() {
        scope.launch {
            while (isActive) {
                check(quiet = true)?.join()
                val remaining = updateCheckCooldown(prefs.getLong("checked", 0), System.currentTimeMillis())
                delay(if (remaining > 0) remaining else RETRY_DELAY)
            }
        }
    }

    @Synchronized
    fun check(quiet: Boolean = false): Job? {
        if (mutable.value.checking || mutable.value.progress != null) return null
        val now = System.currentTimeMillis()
        val previous = prefs.getString("installed", null)
        val sameInstall = previous == BuildConfig.VERSION_NAME
        if (!sameInstall) {
            prefs.edit().putString("installed", BuildConfig.VERSION_NAME)
                .remove("checked").remove("release").remove("signed_release").apply()
            AppUpdateInstaller.directory(context).listFiles().orEmpty().filter {
                it.isFile && it.name.startsWith("Fu-chat-") && it.name.removeSuffix(".part").endsWith("-public.apk")
            }.forEach { it.delete() }
        }
        if (sameInstall && mutable.value.release == null) {
            val cached = prefs.getString("signed_release", null)?.let { runCatching { cacheJson.decodeFromString<AppRelease>(it) }.getOrNull() }
            if (cached != null) publish(cached)
        }
        if (quiet && sameInstall && updateCheckCooldown(prefs.getLong("checked", 0), now) > 0) return null
        mutable.update { it.copy(checking = true, current = false, error = null) }
        return scope.launch {
            try {
                val release = client.check(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
                prefs.edit().putString("signed_release", release?.let { Json.encodeToString(AppRelease.serializer(), it) })
                    .putLong("checked", System.currentTimeMillis()).apply()
                publish(release)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (!quiet) {
                    val error = when ((e as? UpdateFailure)?.reason) {
                        UpdateFailure.Reason.RATE_LIMIT -> R.string.update_rate_limit
                        UpdateFailure.Reason.INVALID_RELEASE -> R.string.update_invalid_release
                        UpdateFailure.Reason.INVALID_SIGNATURE -> R.string.update_invalid_signature
                        else -> R.string.update_check_failed
                    }
                    mutable.update { it.copy(error = error) }
                }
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
        if (downloadJob?.isCompleted == false || mutable.value.progress != null || mutable.value.checking) return
        mutable.update { it.copy(progress = 0, error = null) }
        try {
            ContextCompat.startForegroundService(context, Intent(context, AppUpdateDownloadService::class.java))
        } catch (_: RuntimeException) {
            mutable.update { it.copy(progress = null, error = R.string.update_background_error) }
            return
        }
        downloadJob = scope.launch {
            try {
                val file = client.download(release, AppUpdateInstaller.directory(context)) { value -> mutable.update { it.copy(progress = value) } }
                if (verifyOrDiscard(file, release)) {
                    ensureActive()
                    mutable.update { it.copy(ready = file) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureActive()
                val error = when {
                    e is IOException && e.isStorageFull() -> R.string.update_no_space
                    e is UpdateFailure && e.reason == UpdateFailure.Reason.NO_SPACE -> R.string.update_no_space
                    e is UpdateFailure && e.reason == UpdateFailure.Reason.INVALID_DOWNLOAD -> R.string.update_invalid_file
                    else -> R.string.update_download_failed
                }
                mutable.update { it.copy(error = error) }
            }
        }.also { job -> job.invokeOnCompletion { mutable.update { it.copy(progress = null) } } }
    }

    @Synchronized fun cancel() { downloadJob?.cancel() }

    @Synchronized fun interrupted() {
        if (mutable.value.progress == null) return
        cancel()
        mutable.update { it.copy(error = R.string.update_background_error) }
    }

    fun verifyOrDiscard(file: File, release: AppRelease): Boolean {
        val error = verifyUpdateFile(file) { AppUpdateInstaller.verify(context, file, release) } ?: return true
        mutable.update { if (it.release == release) it.copy(ready = null, error = error) else it }
        return false
    }

    companion object { const val RELEASE_PAGE = "https://app.287471.xyz/#versions" }
}
