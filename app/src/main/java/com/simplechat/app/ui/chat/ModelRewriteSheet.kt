package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * 「换个模型重写」底栏面板：列出所有已配置服务商与模型，选中即在同一条用户提问下生成新版本兄弟，
 * 随后可用气泡下方的 `‹ 1/2 ›` 切换对比不同模型的回答。
 */
@Composable
internal fun ModelRewriteSheet(
    originalModelId: String?,
    modelGroups: List<ProviderModelGroup>,
    activeProfileId: String,
    activeModelId: String,
    onPick: (profileId: String, model: ModelInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    val rowShape = RoundedCornerShape(14.dp)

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

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 380.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            modelGroups.forEach { group ->
                item(key = "header_${group.profileId}") {
                    Text(
                        text = group.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp, start = 4.dp),
                    )
                }
                group.models.forEach { model ->
                    item(key = "${group.profileId}:${model.id}") {
                        val isOriginal = originalModelId != null && model.id == originalModelId
                        val isCurrent = group.profileId == activeProfileId && model.id == activeModelId
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(if (isCurrent) colors.capsuleSelected else colors.fieldBackground)
                                .clickable {
                                    onDismiss()
                                    onPick(group.profileId, model)
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = model.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (model.displayName != model.id) {
                                    Text(
                                        text = model.id,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (isOriginal) {
                                Text(
                                    text = stringResource(R.string.rewrite_model_original_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                imageVector = AppIcons.ChevronRight,
                                contentDescription = null,
                                tint = colors.placeholder,
                                modifier = Modifier.size(16.dp),
                            )
                        }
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
