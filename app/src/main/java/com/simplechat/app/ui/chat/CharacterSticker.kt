package com.simplechat.app.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 用同一个角色头像替代表情图时，保留情绪标签以区分各个动作。 */
@Composable
internal fun CharacterSticker(image: ImageBitmap, label: String, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Image(image, contentDescription = null, modifier = Modifier.fillMaxSize().clip(CircleShape))
        Text(
            label,
            modifier = Modifier.align(Alignment.BottomCenter)
                .background(MaterialTheme.colorScheme.surface, CircleShape)
                .padding(horizontal = 6.dp, vertical = 1.dp),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
