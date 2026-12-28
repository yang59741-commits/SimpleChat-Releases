package com.simplechat.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.data.TokenEstimate
import com.simplechat.app.net.ModelInfo
import com.simplechat.app.ui.chat.imageTagRes
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.ModelVendorBadge
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.SoftShape
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors

internal enum class ModelVisibilityTab { ALL, VISIBLE, HIDDEN }

internal enum class ModelVendorFilter(val label: String, private val keywords: List<String>) {
    CLAUDE("Claude", listOf("claude", "anthropic")),
    GEMINI("Gemini", listOf("gemini")),
    GPT("GPT", listOf("gpt", "openai", "o1", "o3", "o4")),
    DEEPSEEK("DeepSeek", listOf("deepseek")),
    QWEN("Qwen", listOf("qwen", "qwq")),
    GLM("GLM", listOf("glm", "chatglm")),
    KIMI("Kimi", listOf("kimi", "moonshot")),
    LLAMA("Llama", listOf("llama")),
    ;

    fun matches(model: ModelInfo): Boolean {
        val hay = "${model.id} ${model.displayName}".lowercase()
        return keywords.any { kw ->
            if (kw.length <= 2) {
                SHORT_TOKEN_REGEX.getOrPut(kw) { Regex("""(?:^|[^a-z0-9])$kw(?:$|[^a-z0-9])""") }
                    .containsMatchIn(hay)
            } else {
                hay.contains(kw)
            }
        }
    }

    companion object {
        private val SHORT_TOKEN_REGEX = HashMap<String, Regex>()
    }
}

internal fun matchesSearchQuery(model: ModelInfo, rawQuery: String): Boolean {
    val query = rawQuery.trim()
    if (query.isEmpty()) return true
    val tokens = query.lowercase().split(Regex("\\s+")).filter(String::isNotEmpty)
    if (tokens.isEmpty()) return true
    val hay = "${model.id} ${model.displayName}".lowercase()
    return tokens.all { hay.contains(it) }
}

@Composable
internal fun ModelFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val bg = if (selected) colors.capsuleSelected else colors.card
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else colors.outline
    val textColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = SketchShapes.Chip,
                background = bg,
                onClick = onClick,
                shadow = false,
                borderWidth = 1.25.dp,
                borderColor = borderColor,
            )
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelManageRow(
    model: ModelInfo,
    imageTagRes: Int?,
    visible: Boolean,
    pinned: Boolean,
    isDefault: Boolean,
    isCustom: Boolean,
    hasOverride: Boolean,
    onToggleVisible: () -> Unit,
    onTogglePinned: () -> Unit,
    onOpenOverrides: () -> Unit,
    onRemoveCustom: (() -> Unit)?,
) {
    val colors = LocalChatColors.current
    val cardBg = if (visible) colors.card else colors.card.copy(alpha = 0.62f)
    val borderColor = if (visible) colors.crayonLine.copy(alpha = 0.42f) else colors.outline.copy(alpha = 0.45f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SoftShape)
            .background(cardBg, SoftShape)
            .border(1.1.dp, borderColor, SoftShape)
            .clickable(role = Role.Checkbox, onClick = onToggleVisible)
            .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (visible) AppIcons.CircleCheck else AppIcons.Circle,
            contentDescription = null,
            tint = if (visible) MaterialTheme.colorScheme.primary else colors.placeholder,
            modifier = Modifier.size(20.dp),
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ModelVendorBadge(
                    modelId = model.id,
                    selected = isDefault && visible,
                    size = 20.dp,
                    iconSize = 13.dp,
                    modifier = Modifier.alpha(if (visible) 1f else 0.55f),
                )
                Text(
                    text = model.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (visible) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (model.displayName != model.id) {
                Text(
                    text = model.id,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = if (visible) MaterialTheme.colorScheme.onSurfaceVariant else colors.placeholder,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (isDefault) {
                    ModelMetaTag(
                        text = stringResource(R.string.api_models_tag_default),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                if (isCustom) {
                    ModelMetaTag(
                        text = stringResource(R.string.api_models_tag_custom),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                if (model.supportsThinking) {
                    ModelMetaTag(
                        text = stringResource(R.string.model_tag_thinking),
                        tint = if (visible) MaterialTheme.colorScheme.onSurfaceVariant else colors.placeholder,
                    )
                }
                if (imageTagRes != null) {
                    ModelMetaTag(
                        text = stringResource(imageTagRes),
                        tint = if (visible) MaterialTheme.colorScheme.onSurfaceVariant else colors.placeholder,
                    )
                }
                val windowText = buildString {
                    append(TokenEstimate.format(model.contextWindow))
                    if (!model.isKnownWindow) append(" (${stringResource(R.string.model_window_default_tag)})")
                }
                ModelMetaTag(
                    text = windowText,
                    tint = if (visible) MaterialTheme.colorScheme.onSurfaceVariant else colors.placeholder,
                )
            }
            if (isDefault && !visible) {
                Text(
                    text = stringResource(R.string.api_models_default_protected_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.warningText,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            IconCircleButton(
                icon = AppIcons.Pin,
                contentDescription = stringResource(if (pinned) R.string.action_unpin else R.string.action_pin),
                onClick = onTogglePinned,
                size = 34.dp,
                iconSize = 16.dp,
                background = if (pinned) colors.capsuleSelected else Color.Transparent,
                tint = if (pinned) MaterialTheme.colorScheme.primary else colors.placeholder,
            )
            IconCircleButton(
                icon = AppIcons.Sliders,
                contentDescription = stringResource(R.string.api_models_override_title),
                onClick = onOpenOverrides,
                size = 34.dp,
                iconSize = 16.dp,
                background = if (hasOverride) colors.capsuleSelected else Color.Transparent,
                tint = if (hasOverride) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (onRemoveCustom != null) {
                IconCircleButton(
                    icon = AppIcons.Trash,
                    contentDescription = stringResource(R.string.action_delete),
                    onClick = onRemoveCustom,
                    size = 34.dp,
                    iconSize = 16.dp,
                    background = Color.Transparent,
                    tint = colors.dangerText,
                )
            }
        }
    }
}

@Composable
private fun ModelMetaTag(
    text: String,
    tint: Color,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
        color = tint,
        modifier = Modifier
            .background(tint.copy(alpha = 0.11f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

@Composable
internal fun ModelManageActionTile(
    text: String,
    icon: ImageVector,
    enabled: Boolean,
    emphasized: Boolean,
    accent: Boolean,
    seed: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val bg = when {
        !enabled -> colors.fieldBackground.copy(alpha = 0.6f)
        accent -> colors.capsuleSelected
        emphasized -> colors.card
        else -> colors.fieldBackground
    }
    val borderColor = when {
        !enabled -> colors.outline.copy(alpha = 0.65f)
        accent -> MaterialTheme.colorScheme.primary
        emphasized -> colors.softLine
        else -> colors.outline
    }
    val contentColor = when {
        !enabled -> colors.placeholder
        accent -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = modifier
            .height(if (emphasized) 40.dp else 36.dp)
            .crayonPressable(
                shape = SoftShape,
                background = bg,
                onClick = onClick,
                enabled = enabled,
                shadow = emphasized && enabled,
                borderWidth = if (accent || emphasized) SoftLineWidth else 1.dp,
                borderColor = borderColor,
                seed = seed,
            )
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.5.sp,
                fontWeight = if (accent || emphasized) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
        )
    }
}
