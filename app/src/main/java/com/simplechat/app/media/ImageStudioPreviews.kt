package com.simplechat.app.media

import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.chat.ChatComposerAttachButton
import com.simplechat.app.ui.chat.ChatComposerSendButton
import com.simplechat.app.ui.common.ComposerBottomFade
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.SimpleChatTheme

// ══════════════════════════════════════════════════════════
//  Compose Previews（供真机/侧边栏实时检视视觉效果）
// ══════════════════════════════════════════════════════════

@Composable
private fun rememberPreviewDrawableBitmap(resId: Int): ImageBitmap? {
    val resources = LocalResources.current
    return remember(resources, LocalConfiguration.current, resId) {
        runCatching { BitmapFactory.decodeResource(resources, resId)?.asImageBitmap() }.getOrNull()
    }
}

@Composable
private fun rememberPreviewAttachment(resId: Int, name: String): Attachment {
    val resources = LocalResources.current
    return remember(resources, LocalConfiguration.current, resId, name) {
        val bytes = resources.openRawResource(resId).use { it.readBytes() }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        Attachment(
            kind = Attachment.Kind.IMAGE,
            name = name,
            mime = "image/webp",
            data = Base64.encodeToString(bytes, Base64.NO_WRAP),
            width = opts.outWidth.coerceAtLeast(1024),
            height = opts.outHeight.coerceAtLeast(1024),
        )
    }
}

@Preview(name = "Image Studio Empty · Day", locale = "zh", widthDp = 390, heightDp = 844)
@Preview(name = "Image Studio Empty · Night", locale = "zh", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ImageStudioEmptyPreview() {
    SimpleChatTheme {
        val painter = rememberPreviewDrawableBitmap(R.drawable.assistant_avatar_painter)
        val inspirations = listOf(
            StudioInspiration("画「示例角色」在暖黄台灯下的窗边喝热可可，手账蜡笔水彩风", ImageAspectPreset.PORTRAIT_3_4, PostcardScene.Cocoa, "示例角色"),
            StudioInspiration("为本周手账周刊画一张雨后森林小屋的温暖封面插画", ImageAspectPreset.LANDSCAPE_4_3, PostcardScene.Cover, "雨后森林"),
            StudioInspiration("雨夜霓虹街头，一只橘猫安静地坐在透明雨伞下", ImageAspectPreset.SQUARE_1_1, PostcardScene.Cat),
        )
        Box(Modifier.fillMaxSize().paper()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 136.dp, bottom = 128.dp),
                contentAlignment = Alignment.Center,
            ) {
                StudioEmptyState(inspirations = inspirations, onPickInspiration = {})
            }
            ImageStudioTopBar(
                painterAvatar = painter,
                studioLabel = "示例画室",
                artworkCount = 0,
                onBack = {},
                onOpenHistory = {},
                onNewConversation = {},
                historyEnabled = true,
                newChatEnabled = true,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            ComposerBottomFade(modifier = Modifier.align(Alignment.BottomCenter))
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
            ) {
                ConversationComposer(
                    value = TextFieldValue(""),
                    onValueChange = {},
                    placeholder = "描述想要的画面",
                    leading = { ChatComposerAttachButton(expanded = false, onClick = {}) },
                    toolbar = {
                        StudioComposerToolbar(
                            aspectPreset = ImageAspectPreset.AUTO,
                            watermark = true,
                            transparent = false,
                            canvasPanelOpen = false,
                            vaultCount = 0,
                            showLastReference = false,
                            estimatedFen = 23,
                            enabled = true,
                            onToggleCanvasPanel = {},
                            onOpenVault = {},
                            onAttachLastReference = {},
                        )
                    },
                    trailing = { ChatComposerSendButton(stopping = false, enabled = false, onClick = {}) },
                )
            }
        }
    }
}

@Preview(name = "Image Studio Active · Day", locale = "zh", widthDp = 390, heightDp = 844)
@Preview(name = "Image Studio Active · Night", locale = "zh", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ImageStudioActivePreview() {
    SimpleChatTheme {
        val painter = rememberPreviewDrawableBitmap(R.drawable.assistant_avatar_painter)
        val sampleArt = rememberPreviewAttachment(R.drawable.assistant_avatar_night, "art-1.webp")
        val sampleRef = rememberPreviewAttachment(R.drawable.assistant_avatar_default, "ref-1.webp")
        Box(Modifier.fillMaxSize().paper()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 16.dp, end = 16.dp, top = 136.dp, bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StudioUserTurnBubble(
                    text = "把图1画成趴在木桌上打盹的夜间手账水彩风",
                    options = ImageOptions.fromPreset(ImageAspectPreset.SQUARE_1_1, watermark = false),
                    vaultLabels = listOf("示例角色"),
                    referenceNote = "参考了附件图",
                    referenceImages = listOf(sampleRef),
                    onOpenReferences = { _, _ -> },
                    isLatest = true,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioPolaroidCard(
                        image = sampleArt,
                        options = ImageOptions.fromPreset(ImageAspectPreset.SQUARE_1_1, watermark = false),
                        seconds = 11,
                        vaultLabels = listOf("示例角色"),
                        favorite = true,
                        hasOriginal = true,
                        reveal = false,
                        isLatest = true,
                        onOpen = {},
                    )
                    StudioArtworkActionRow(
                        showActions = true,
                        favorite = true,
                        referenced = false,
                        attachedToChat = false,
                        canEditDraft = true,
                        canSubmit = true,
                        submitting = false,
                        onCircleEdit = {},
                        onRedraw = {},
                        onReuse = {},
                        onSave = {},
                        onSaveAs = {},
                        onToggleFavorite = {},
                        onToggleReference = {},
                        onAttachToChat = {},
                        onClipToZine = {},
                        onMintSticker = {},
                        onSaveToVault = {},
                        onCopyPrompt = {},
                        onDelete = {},
                    )
                }
            }
            ImageStudioTopBar(
                painterAvatar = painter,
                studioLabel = "示例画室",
                artworkCount = 2,
                onBack = {},
                onOpenHistory = {},
                onNewConversation = {},
                historyEnabled = true,
                newChatEnabled = true,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            ComposerBottomFade(modifier = Modifier.align(Alignment.BottomCenter))
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
            ) {
                ConversationComposer(
                    value = TextFieldValue(""),
                    onValueChange = {},
                    placeholder = "描述想要的画面",
                    leading = { ChatComposerAttachButton(expanded = false, onClick = {}) },
                    toolbar = {
                        StudioComposerToolbar(
                            aspectPreset = ImageAspectPreset.PORTRAIT_3_4,
                            watermark = false,
                            transparent = false,
                            canvasPanelOpen = false,
                            vaultCount = 1,
                            showLastReference = true,
                            estimatedFen = 28,
                            enabled = true,
                            onToggleCanvasPanel = {},
                            onOpenVault = {},
                            onAttachLastReference = {},
                        )
                    },
                    trailing = { ChatComposerSendButton(stopping = false, enabled = false, onClick = {}) },
                )
            }
        }
    }
}

@Preview(name = "Image Studio Canvas & Refs · Day", locale = "zh", widthDp = 390, heightDp = 844)
@Composable
private fun ImageStudioControlsPreview() {
    SimpleChatTheme {
        val painter = rememberPreviewDrawableBitmap(R.drawable.assistant_avatar_painter)
        val ref1 = rememberPreviewAttachment(R.drawable.assistant_avatar_1, "ref-1.webp")
        val ref2 = rememberPreviewAttachment(R.drawable.assistant_avatar_2, "ref-2.webp")
        val sampleCard = VaultCard(id = "v1", kind = VaultCardKind.CHARACTER, name = "示例角色", note = "暖棕狼")
        Box(Modifier.fillMaxSize().paper()) {
            ImageStudioTopBar(
                painterAvatar = painter,
                studioLabel = "示例画室",
                artworkCount = 0,
                onBack = {},
                onOpenHistory = {},
                onNewConversation = {},
                historyEnabled = true,
                newChatEnabled = true,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            StudioFloatingToast(
                text = "已加入参考图 · 图2",
                error = false,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 136.dp),
            )
            ComposerBottomFade(modifier = Modifier.align(Alignment.BottomCenter))
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
            ) {
                StudioCanvasSettingsPanel(
                    visible = true,
                    aspectPreset = ImageAspectPreset.PORTRAIT_3_4,
                    watermark = false,
                    transparent = true,
                    enabled = true,
                    onSelectAspect = {},
                    onWatermarkChange = {},
                    onTransparentChange = {},
                )
                Spacer(Modifier.height(6.dp))
                ConversationComposer(
                    value = TextFieldValue("把图1的小狼画成 Q 版贴纸"),
                    onValueChange = {},
                    placeholder = "描述怎么改",
                    header = {
                        ReferenceStrip(
                            images = listOf(ref1, ref2),
                            keep = true,
                            enabled = true,
                            onKeepChange = {},
                            onOpen = {},
                            onRemove = {},
                            onAdd = {},
                            onCite = {},
                            anchorLocked = true,
                            onUnlockAnchor = {},
                            vaultCards = listOf(sampleCard),
                            onRemoveVaultCard = {},
                        )
                    },
                    leading = { ChatComposerAttachButton(expanded = false, onClick = {}) },
                    toolbar = {
                        StudioComposerToolbar(
                            aspectPreset = ImageAspectPreset.PORTRAIT_3_4,
                            watermark = false,
                            transparent = true,
                            canvasPanelOpen = true,
                            vaultCount = 1,
                            showLastReference = false,
                            estimatedFen = 33,
                            enabled = true,
                            onToggleCanvasPanel = {},
                            onOpenVault = {},
                            onAttachLastReference = {},
                        )
                    },
                    trailing = { ChatComposerSendButton(stopping = false, enabled = true, onClick = {}) },
                )
            }
        }
    }
}
