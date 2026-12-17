package com.simplechat.app.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.SheetButton

/**
 * 「换个模型重写」底栏面板：列出所有已配置服务商与模型，选中即在同一条用户提问下生成新版本兄弟，
 * 随后可用气泡下方的 `‹ 1/2 ›` 切换对比不同模型的回答。
 */
@Composable
internal fun ModelRewriteSheet(
    originalModelId: String?,
    originalProfileId: String?,
    modelGroups: List<ProviderModelGroup>,
    activeProfileId: String,
    activeModelId: String,
    onPick: (profileId: String, model: ModelInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(modelGroups, query) {
        val term = query.trim()
        modelGroups.mapNotNull { group ->
            val matches = group.models.filter { model ->
                group.name.contains(term, ignoreCase = true) || model.id.contains(term, ignoreCase = true) ||
                    model.displayName.contains(term, ignoreCase = true)
            }
            if (matches.isEmpty()) null else group to matches
        }
    }
    CrayonSheet(onDismiss = onDismiss) {
        Text(
            text = stringResource(R.string.rewrite_model_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(4.dp))
        Text(
            text = stringResource(R.string.rewrite_model_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(12.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.models_search_placeholder)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 380.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (filtered.isEmpty()) {
                item { Text(stringResource(R.string.models_search_empty), style = MaterialTheme.typography.bodySmall) }
            }
            filtered.forEach { (group, models) ->
                item(key = "header_${group.profileId}") {
                    Text(group.name, style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(start = 4.dp, top = 6.dp))
                }
                items(models, key = { "${group.profileId}:${it.id}" }) { model ->
                    val isOriginal = group.profileId == originalProfileId && model.id == originalModelId
                    ModelRow(
                        model = model,
                        imageTagRes = model.imageTagRes(group.kind),
                        selected = group.profileId == activeProfileId && model.id == activeModelId,
                        pinned = model.id in group.pinnedIds,
                        badge = if (isOriginal) stringResource(R.string.rewrite_model_original_badge) else null,
                    ) {
                        onDismiss()
                        onPick(group.profileId, model)
                    }
                }
            }
        }

        SheetButton(
            text = stringResource(R.string.action_cancel),
            onClick = onDismiss,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
        )
    }
}
