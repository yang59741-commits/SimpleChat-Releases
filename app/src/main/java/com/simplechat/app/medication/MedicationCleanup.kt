package com.simplechat.app.medication

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.AppContainer
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalChatColors
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class MedicationCleanupState(dismissed: MutableState<Boolean>) {
    var pendingCleanupPlan by mutableStateOf<MedicationRetention.AnnualRewardCleanupPlan?>(null)
    var cleanupDismissed by dismissed
    var cleanupBusy by mutableStateOf(false)
    var cleanupProgress by mutableStateOf<Pair<Int, Int>?>(null)
}

@Composable
internal fun MedicationCleanupState.CleanupEffect(
    container: AppContainer,
    today: LocalDate,
    rewardSettingsOpen: Boolean,
    onAutoCleaned: (Int) -> Unit,
) {
    val store = container.medicationStore
    val rewardStore = container.rewardStore
    val zineStore = container.zineStore
    // 进打卡页自动维护本地存储：
    // 1) 超过 30 天的打卡证明图自动删原图、替换为默认打卡徽章（先保护周刊引用）；
    // 2) 静默清理已过期且永远不会揭晓的漏打卡预生成奖励图；
    // 3) 每年检查往年 1–9 月普通奖励图（里程碑永久豁免）：全部已下载则静默清理，否则弹窗提醒。
    LaunchedEffect(today, rewardSettingsOpen) {
        if (rewardSettingsOpen) return@LaunchedEffect
        val cleanupOutcome = withContext(Dispatchers.IO) {
            val protectZine: (String, File) -> Unit = { name, file ->
                zineStore.preserveExternalImage(name, file)
            }
            store.archiveExpiredPhotos(today, protectZine)
            val freshState = store.read()
            val freshReward = rewardStore.read()
            val expiredUnrevealed = MedicationRetention.expiredUnrevealedRewardDays(
                images = freshReward.images,
                checkedInDays = freshState.records.keys,
                currentDoseDay = today,
            )
            if (expiredUnrevealed.isNotEmpty()) {
                rewardStore.deleteImages(expiredUnrevealed, protectZine)
            }
            val afterReward = rewardStore.read()
            val plan = MedicationRetention.planAnnualRewardCleanup(
                images = afterReward.images,
                downloadedDays = afterReward.downloadedDays,
                checkedInDays = freshState.records.keys,
                today = today,
            )
            when {
                plan.canAutoCleanSilently -> {
                    val removed = rewardStore.deleteImages(plan.candidates, protectZine)
                    removed to null
                }
                plan.needsWarning -> 0 to plan
                else -> 0 to null
            }
        }
        val (autoRemoved, warningPlan) = cleanupOutcome
        if (autoRemoved > 0) onAutoCleaned(autoRemoved)
        if (warningPlan != null && !cleanupDismissed) {
            pendingCleanupPlan = warningPlan
        }
    }

}

@Composable
internal fun MedicationCleanupState.CleanupDialog(
    container: AppContainer,
    today: LocalDate,
    scope: CoroutineScope,
    galleryPermission: suspend () -> Boolean,
    onNotice: (String, Boolean) -> Unit,
) {
    val store = container.medicationStore
    val rewardStore = container.rewardStore
    val zineStore = container.zineStore
    val resources = LocalResources.current
    val context = LocalContext.current
    val colors = LocalChatColors.current
    pendingCleanupPlan?.let { plan ->
        val protectZine: (String, File) -> Unit = { name, file ->
            zineStore.preserveExternalImage(name, file)
        }
        AlertDialog(
            onDismissRequest = {
                if (!cleanupBusy) {
                    cleanupDismissed = true
                    pendingCleanupPlan = null
                }
            },
            title = { Text(stringResource(R.string.med_reward_cleanup_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(
                            R.string.med_reward_cleanup_body,
                            plan.candidates.size,
                            plan.undownloaded.size,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    cleanupProgress?.let { (done, total) ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LinearProgressIndicator(
                                progress = { if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = stringResource(R.string.med_reward_cleanup_progress, done, total),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.actionText,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !cleanupBusy,
                    onClick = {
                        cleanupBusy = true
                        cleanupProgress = 0 to plan.undownloaded.size
                        scope.launch {
                            if (!galleryPermission()) {
                                cleanupBusy = false
                                cleanupProgress = null
                                return@launch
                            }
                            var saved = 0
                            var failed = 0
                            val snapshot = rewardStore.read()
                            for ((index, day) in plan.undownloaded.withIndex()) {
                                val file = snapshot.images[day]?.let { rewardStore.file(it.file) }
                                val result = if (file != null) {
                                    MedicationMediaSaver.saveJpegToGallery(
                                        context = context,
                                        sourceFile = file,
                                        displayStem = MedicationMediaSaver.rewardDisplayStem(day),
                                    )
                                } else {
                                    MediaSaveResult.MISSING_SOURCE
                                }
                                if (result == MediaSaveResult.SAVED) {
                                    rewardStore.markDownloaded(day)
                                    saved++
                                } else {
                                    failed++
                                }
                                cleanupProgress = (index + 1) to plan.undownloaded.size
                            }
                            if (failed == 0) {
                                val removed = withContext(Dispatchers.IO) {
                                    rewardStore.deleteImages(plan.candidates, protectZine)
                                }
                                cleanupBusy = false
                                cleanupProgress = null
                                pendingCleanupPlan = null
                                val msg = if (removed == 0) resources.getString(R.string.error_write_failed)
                                    else resources.getString(R.string.med_reward_cleanup_done, removed)
                                onNotice(msg, removed > 0)
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            } else {
                                val refreshed = withContext(Dispatchers.IO) {
                                    val freshReward = rewardStore.read()
                                    val freshState = store.read()
                                    MedicationRetention.planAnnualRewardCleanup(
                                        images = freshReward.images,
                                        downloadedDays = freshReward.downloadedDays,
                                        checkedInDays = freshState.records.keys,
                                        today = today,
                                    )
                                }
                                cleanupBusy = false
                                cleanupProgress = null
                                pendingCleanupPlan = refreshed.takeIf { it.needsWarning }
                                val msg = resources.getString(R.string.med_reward_cleanup_partial_fail, saved, failed)
                                onNotice(msg, false)
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.med_reward_cleanup_download_and_clean))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = !cleanupBusy,
                        onClick = {
                            cleanupDismissed = true
                            pendingCleanupPlan = null
                        },
                    ) {
                        Text(stringResource(R.string.med_reward_cleanup_later))
                    }
                    TextButton(
                        enabled = !cleanupBusy,
                        onClick = {
                            cleanupBusy = true
                            scope.launch {
                                val removed = withContext(Dispatchers.IO) {
                                    rewardStore.deleteImages(plan.candidates, protectZine)
                                }
                                cleanupBusy = false
                                pendingCleanupPlan = null
                                val msg = if (removed == 0) resources.getString(R.string.error_write_failed)
                                    else resources.getString(R.string.med_reward_cleanup_done, removed)
                                onNotice(msg, removed > 0)
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                    ) {
                        Text(stringResource(R.string.med_reward_cleanup_skip), color = colors.dangerText)
                    }
                }
            },
        )
    }
}
