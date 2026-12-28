package com.simplechat.app.ui.adventure

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.chat.AdventureHoney
import com.simplechat.app.ui.chat.AdventureInk
import com.simplechat.app.ui.common.AdventureCompass
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.rememberLoopPhase
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import kotlin.math.PI
import kotlin.math.sin

private val nodePrefix = Regex("""^(?:分支|隐藏结局|结局|核心事件)\s*[A-Za-z0-9]?\s*[·：:]\s*""")

/** 节点名去掉「分支 A ·」这类前缀，界面已经用位置和文案说明了它是什么。 */
internal fun adventureNodeName(title: String): String =
    title.replace(nodePrefix, "").ifBlank { title }

/** 每个页面唯一的主按钮。 */
@Composable
internal fun AdventureMainButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    val colors = LocalChatColors.current
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .crayonPressable(
                shape = SketchShapes.CardNeat,
                background = if (enabled) AdventureHoney else colors.fieldBackground,
                enabled = enabled,
                shadow = enabled,
                borderColor = if (enabled) AdventureInk else colors.outline,
                borderWidth = 1.8.dp,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 13.dp),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = if (enabled) AdventureInk else colors.placeholder,
        textAlign = TextAlign.Center,
    )
}

/** 次要操作：一行小字，不和主按钮抢。 */
@Composable
internal fun AdventureTextLink(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val ink = if (enabled) color else LocalChatColors.current.placeholder
    Row(
        modifier = modifier
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(17.dp), tint = ink)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = ink, maxLines = 1)
    }
}

/** 等待时指南针来回找方向。 */
@Composable
internal fun AdventureWaiting(text: String, modifier: Modifier = Modifier) {
    val phase = if (rememberMotionEnabled()) rememberLoopPhase(1900) else null
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.graphicsLayer {
                val t = (phase?.value ?: 0f) * 2 * PI
                rotationZ = (sin(t) * 38 + sin(t * 2) * 16).toFloat()
            },
        ) {
            Icon(AppIcons.AdventureCompass, null, Modifier.size(38.dp), tint = MaterialTheme.colorScheme.onSurface)
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
