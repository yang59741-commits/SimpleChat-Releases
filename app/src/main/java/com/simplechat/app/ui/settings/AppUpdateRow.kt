package com.simplechat.app.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.BuildConfig
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.update.AppRelease
import com.simplechat.app.update.AppUpdateClient
import com.simplechat.app.update.AppUpdateInstaller
import com.simplechat.app.update.UpdateFailure
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class UpdateTask { IDLE, CHECK, DOWNLOAD, INSTALL }

@Composable
internal fun AppUpdateRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var task by remember { mutableStateOf(UpdateTask.IDLE) }
    var available by remember { mutableStateOf<AppRelease?>(null) }
    var current by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var notice by remember { mutableIntStateOf(0) }

    // 系统设置切换「允许安装」时可能重建应用，回到此页后仍需找到刚刚核验过的 APK。
    var cachedVersion by rememberSaveable { mutableStateOf<String?>(null) }
    var cachedName by rememberSaveable { mutableStateOf<String?>(null) }
    val readyVersion = cachedVersion?.takeUnless { it == BuildConfig.VERSION_NAME }

    fun runTask(next: UpdateTask, action: suspend () -> Unit) {
        if (task != UpdateTask.IDLE) return
        task = next
        notice = 0
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notice = when (error) {
                    is UpdateFailure -> when (error.reason) {
                        UpdateFailure.Reason.RATE_LIMIT -> R.string.update_rate_limit
                        UpdateFailure.Reason.INVALID_RELEASE -> R.string.update_invalid_release
                        UpdateFailure.Reason.INVALID_DOWNLOAD -> R.string.update_invalid_file
                    }
                    is FileNotFoundException -> R.string.update_missing_file
                    is SecurityException -> R.string.update_install_blocked
                    else -> when (task) {
                        UpdateTask.CHECK -> R.string.update_check_failed
                        UpdateTask.DOWNLOAD -> R.string.update_download_failed
                        else -> R.string.update_install_failed
                    }
                }
            } finally {
                task = UpdateTask.IDLE
            }
        }
    }

    suspend fun installCached(requestPermission: ((Intent) -> Unit)?) {
        val name = cachedName ?: return
        val version = cachedVersion ?: return
        task = UpdateTask.INSTALL
        val file = try {
            withContext(Dispatchers.IO) {
                File(AppUpdateInstaller.directory(context), name).also {
                    if (!it.isFile) throw FileNotFoundException()
                    AppUpdateInstaller.verify(context, it, version)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            cachedName = null
            cachedVersion = null
            notice = if (error is FileNotFoundException) R.string.update_missing_file else R.string.update_invalid_file
            return
        }
        val permission = AppUpdateInstaller.permissionIntent(context)
        when {
            permission == null -> AppUpdateInstaller.install(context, file)
            requestPermission != null -> requestPermission(permission)
            else -> notice = R.string.update_permission_needed
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        runTask(UpdateTask.INSTALL) { installCached(requestPermission = null) }
    }
    val requestPermission: (Intent) -> Unit = { permissionLauncher.launch(it) }
    val nextVersion = readyVersion ?: available?.versionName
    SettingsCard {
        SettingsActionRow(
            label = stringResource(R.string.update_check),
            hint = when {
                task == UpdateTask.CHECK -> stringResource(R.string.update_checking)
                current -> stringResource(R.string.update_current)
                else -> null
            },
            enabled = task == UpdateTask.IDLE,
            onClick = {
                runTask(UpdateTask.CHECK) {
                    current = false
                    val found = AppUpdateClient.check(BuildConfig.VERSION_NAME)
                    available = found
                    current = found == null
                    if (cachedVersion != found?.versionName) {
                        cachedName = null
                        cachedVersion = null
                    }
                }
            },
        )
        if (nextVersion != null) {
            RowDivider(inset = 16.dp)
            SettingsActionRow(
                label = when {
                    task == UpdateTask.DOWNLOAD -> stringResource(R.string.update_downloading, progress)
                    task == UpdateTask.INSTALL -> stringResource(R.string.update_verifying)
                    readyVersion != null -> stringResource(R.string.update_install, nextVersion)
                    else -> stringResource(R.string.update_download, nextVersion)
                },
                hint = available?.notes?.trim()?.takeIf { it.isNotEmpty() },
                enabled = task == UpdateTask.IDLE,
                collapseLongHint = false,
                onClick = {
                    if (readyVersion != null) {
                        runTask(UpdateTask.INSTALL) { installCached(requestPermission) }
                    } else {
                        val release = available
                        if (release != null) runTask(UpdateTask.DOWNLOAD) {
                            progress = 0
                            val file = withContext(Dispatchers.IO) {
                                AppUpdateClient.download(release, AppUpdateInstaller.directory(context)) { progress = it }
                            }
                            cachedName = file.name
                            cachedVersion = release.versionName
                            installCached(requestPermission)
                        }
                    }
                },
            )
        }
    }
    if (notice != 0) SettingsFootnote(stringResource(notice), LocalChatColors.current.danger)
}
