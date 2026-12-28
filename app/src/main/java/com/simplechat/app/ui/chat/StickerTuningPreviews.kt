package com.simplechat.app.ui.chat

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode

@Preview(name = "Sticker tuning · schemes · day", locale = "zh", widthDp = 390)
@Preview(name = "Sticker tuning · schemes · night", locale = "zh", widthDp = 390, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun StickerTuningSchemesPreview() {
    SimpleChatTheme(themeMode = ThemeMode.SYSTEM) {
        val resources = LocalResources.current
        val painterThumb = remember(resources) {
            runCatching { ImageBitmap.imageResource(resources, R.drawable.assistant_avatar_painter) }.getOrNull()
        }
        val happyThumb = remember(resources) {
            runCatching { ImageBitmap.imageResource(resources, R.drawable.portrait_alie_happy) }.getOrNull()
        }
        val defaultThumb = rememberDefaultStickerThumbnail()
        PreviewDialogSurface {
            StickerTuningDialogBody(
                stickerLabel = "挥手",
                pose = null,
                posePrompt = "眯眼笑，双手托脸",
                selectedTemplateId = "1",
                schemes = listOf(
                    StickerSchemeOption(id = "1", name = "水彩画风", previewBitmap = painterThumb),
                    StickerSchemeOption(id = "2", name = "阿烈Q版", previewBitmap = happyThumb),
                    StickerSchemeOption(id = "3", name = "复古像素"),
                    StickerSchemeOption(id = "4", name = "手账简笔"),
                ),
                defaultThumbnail = defaultThumb,
                fixedSubject = false,
                loading = false,
                onPosePromptChange = {},
                onSelectDefault = {},
                onSelectScheme = {},
                onManage = {},
                onCustomize = {},
                onDismiss = {},
                onApply = {},
            )
        }
    }
}

@Preview(name = "Sticker tuning · empty · day", locale = "zh", widthDp = 390)
@Composable
private fun StickerTuningEmptyZhPreview() = StickerTuningEmptyPreviewContent("挥手")

@Preview(name = "Sticker tuning · empty · en", locale = "en", widthDp = 390)
@Composable
private fun StickerTuningEmptyEnPreview() = StickerTuningEmptyPreviewContent("Wave")

@Composable
private fun StickerTuningEmptyPreviewContent(label: String) {
    SimpleChatTheme(themeMode = ThemeMode.LIGHT) {
        val defaultThumb = rememberDefaultStickerThumbnail()
        PreviewDialogSurface {
            StickerTuningDialogBody(
                stickerLabel = label,
                pose = null,
                posePrompt = "",
                selectedTemplateId = "",
                schemes = emptyList(),
                defaultThumbnail = defaultThumb,
                fixedSubject = true,
                loading = false,
                onPosePromptChange = {},
                onSelectDefault = {},
                onSelectScheme = {},
                onManage = {},
                onCustomize = {},
                onDismiss = {},
                onApply = {},
            )
        }
    }
}

@Composable
private fun PreviewDialogSurface(content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.Card
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .paper()
            .padding(20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .hardShadow(shape, cacheMask = false)
                .background(colors.menuBackground, shape)
                .crayonBorder(shape, color = colors.softLine, width = SoftLineWidth, seed = 17)
                .padding(18.dp),
            content = content,
        )
    }
}
