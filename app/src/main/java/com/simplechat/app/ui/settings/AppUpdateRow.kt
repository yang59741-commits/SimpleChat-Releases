package com.simplechat.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.update.AppUpdateInstaller
import com.simplechat.app.update.AppUpdates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AppUpdateRow() {
    val context = LocalContext.current
    val updates = remember(context) { (context.applicationContext as App).container.appUpdates }
    val state by updates.state.collectAsState()
    val scope = rememberCoroutineScope()
    var notice by remember { mutableIntStateOf(0) }
    var installing by remember { mutableStateOf(false) }
    fun install() {
        val release = state.release ?: return
        val ready = state.ready ?: return
        if (installing) return
        installing = true
        scope.launch {
            try {
                try {
                    withContext(Dispatchers.IO) { AppUpdateInstaller.verify(context, ready, release.versionName) }
                } catch (_: SecurityException) {
                    updates.discardInvalid(ready)
                    return@launch
                }
                AppUpdateInstaller.install(context, ready)
            } catch (e: CancellationException) { throw e }
            catch (e: SecurityException) { notice = R.string.update_install_blocked }
            catch (e: Exception) { notice = R.string.update_install_failed }
            finally { installing = false }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (AppUpdateInstaller.permissionIntent(context) == null) install() else notice = R.string.update_permission_needed
    }
    SettingsCard {
        SettingsActionRow(
            label = stringResource(R.string.update_check),
            hint = when {
                state.checking -> stringResource(R.string.update_checking)
                state.current -> stringResource(R.string.update_current)
                else -> null
            },
            enabled = !state.checking && state.progress == null,
            onClick = { notice = 0; updates.check() },
        )
        state.release?.let { release ->
            val progress = state.progress
            SettingsActionRow(
                label = when {
                    progress != null -> stringResource(R.string.update_downloading, progress)
                    installing -> stringResource(R.string.update_verifying)
                    state.ready != null -> stringResource(R.string.update_install, release.versionName)
                    else -> stringResource(R.string.update_download, release.versionName)
                },
                hint = listOf(Formatter.formatShortFileSize(context, release.size), release.readableNotes).filter { it.isNotEmpty() }.joinToString("\n"),
                enabled = progress == null && !installing && !state.checking,
                collapseLongHint = false,
                onClick = {
                    notice = 0
                    if (state.ready == null) updates.download() else {
                        val intent = AppUpdateInstaller.permissionIntent(context)
                        if (intent == null) install() else runCatching { permission.launch(intent) }.onFailure { notice = R.string.update_install_blocked }
                    }
                },
            )
            if (progress != null) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                SettingsActionRow(stringResource(android.R.string.cancel), null, updates::cancel)
            }
        }
        SettingsActionRow(stringResource(R.string.update_release_browser), null, {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdates.RELEASE_PAGE))) }.onFailure { notice = R.string.update_browser_failed }
        })
    }
    (state.error ?: notice.takeIf { it != 0 })?.let { SettingsFootnote(stringResource(it), LocalChatColors.current.danger) }
}
