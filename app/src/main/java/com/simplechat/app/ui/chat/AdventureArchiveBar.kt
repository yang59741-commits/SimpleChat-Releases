package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

internal val AdventureHoney = Color(0xFFFFD27A)
internal val AdventureInk = Color(0xFF57330F)

@Composable
internal fun AdventureArchiveBar(modifier: Modifier, onReview: (() -> Unit)?) {
    val colors = LocalChatColors.current
    val surface = if (onReview != null) {
        Modifier.crayonPressable(
            shape = SketchShapes.Card, background = AdventureHoney, onClick = onReview,
        )
    } else Modifier.background(colors.fieldBackground, SketchShapes.Card)
    Text(
        text = stringResource(if (onReview != null) R.string.adventure_ui_archive else R.string.adventure_ui_legacy),
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            .then(surface).padding(horizontal = 12.dp, vertical = 14.dp),
        style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center,
        color = if (onReview != null) AdventureInk else colors.processText,
    )
}
