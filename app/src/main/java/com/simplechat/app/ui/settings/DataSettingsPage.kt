package com.simplechat.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.TabularNumbers

@Composable
internal fun DataPage(
    message: String?,
    messageIsError: Boolean = false,
    exporting: Boolean = false,
    lastBackup: Long = 0L,
    hasFailures: Boolean,
    onShowFailures: () -> Unit,
    /** 确定进度：null = 还没开始或已经结束；0..1 = 已解析的会话占比。 */
    progress: Float? = null,
    /** 无进度阶段（读文件、开包）—— 给循环进度条，别让界面看着像卡死。 */
    reading: Boolean = false,
    onExport: () -> Unit,
    onExportArchive: () -> Unit,
    onImport: () -> Unit,
    onDeleteAll: () -> Unit,
) {
    SettingsSectionLabel(stringResource(R.string.settings_group_backup))
    val available = !reading && !exporting && progress == null

    SettingsCard {
        SettingsActionRow(
            modifier = Modifier.guideAnchor(GuideTarget.DataExport),
            label = stringResource(R.string.backup_json_title),
            hint = stringResource(R.string.backup_json_scope),
            collapseLongHint = false,
            onClick = onExport,
            enabled = available,
        )
        RowDivider(inset = 16.dp)
        SettingsActionRow(
            modifier = Modifier.guideAnchor(GuideTarget.DataArchive),
            label = stringResource(R.string.backup_archive_title),
            hint = stringResource(R.string.backup_archive_scope),
            collapseLongHint = false,
            onClick = onExportArchive,
            enabled = available,
        )
        RowDivider(inset = 16.dp)
        SettingsActionRow(
            label = stringResource(R.string.settings_import_all),
            hint = stringResource(R.string.settings_import_all_summary),
            onClick = onImport,
            // 导入期间不能重复点：同一份包并发解析会把内存和数据库都顶爆
            enabled = available,
        )
    }

    /*
     * 进度条。大包（几百 MB）要走上分钟，没有进度的话界面上就是"点了没反应"——
     * 这正是先前那份 228MB 导出包给人的印象。
     *
     * 解析阶段按"已处理多少条会话"给确定进度；拷贝与收尾阶段只有 indeterminate。
     */
    if (reading || exporting || progress != null) {
        Spacer(Modifier.size(12.dp))
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            /*
             * 两个阶段用两种进度条：
             * - **读取中**（落盘、开 ZIP、读索引）：无从得知比例 → 循环进度条；
             * - **导入中**（逐条会话）：按已处理会话数给百分比。
             *
             * 先前读文件阶段也塞了个 0% 的确定进度条，几十秒不动 —— 看着就是"卡死"。
             */
            if (progress == null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.size(6.dp))
                Text(
                    text = stringResource(if (exporting) R.string.backup_working else R.string.import_reading),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    progress = { progress },
                )
                Spacer(Modifier.size(6.dp))
                Text(
                    text = stringResource(if (exporting) R.string.backup_export_percent else R.string.import_progress, (progress * 100).toInt()),
                    // 进度一直在跳：等宽数字
                    style = MaterialTheme.typography.labelMedium.merge(TabularNumbers),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    message?.let {
        Spacer(Modifier.size(12.dp))
        Text(
            text = it,
            style = MaterialTheme.typography.labelMedium,
            color = if (messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
    if (hasFailures) {
        Spacer(Modifier.size(12.dp))
        SettingsCard {
            SettingsActionRow(stringResource(R.string.import_failure_details), hint = null, onClick = onShowFailures)
        }
    }
    if (lastBackup > 0) {
        val days = java.util.concurrent.TimeUnit.MILLISECONDS.toDays((System.currentTimeMillis() - lastBackup).coerceAtLeast(0))
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.backup_archive_days, days), style = MaterialTheme.typography.labelMedium)
    }
    StorageUsageSection()
    SettingsSectionLabel(stringResource(R.string.settings_group_reset))
    SettingsCard {
        SettingsActionRow(
            modifier = Modifier.guideAnchor(GuideTarget.DataDelete),
            label = stringResource(R.string.settings_delete_all),
            hint = stringResource(R.string.settings_destructive_hint),
            destructive = true, enabled = available, onClick = onDeleteAll,
        )
    }
}
