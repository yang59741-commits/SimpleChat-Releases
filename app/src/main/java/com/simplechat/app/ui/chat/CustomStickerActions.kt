package com.simplechat.app.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.media.saveStudioImage
import com.simplechat.app.medication.rememberGalleryPermission
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 直接导出贴纸原图，保留透明度，不带预览层的阴影和夜间滤镜。旧版 WebP 转成 PNG。 */
internal fun CustomStickerStore.exportSticker(id: String): Attachment {
    val record = read().first { it.id == id }
    val source = File(dir, record.file)
    val png = if (source.extension.equals("png", ignoreCase = true)) {
        source.readBytes()
    } else {
        val bitmap = requireNotNull(BitmapFactory.decodeFile(source.path))
        try {
            ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }
    return Attachment(Attachment.Kind.IMAGE, "$id.png", "image/png", Base64.getEncoder().encodeToString(png))
}

@Composable
internal fun CustomStickerActions(id: String) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val store = (context.applicationContext as App).container.customStickerStore
    val records by store.flow.collectAsState()
    val sticker = records.firstOrNull { it.id == id } ?: return
    val scope = rememberCoroutineScope()
    val galleryPermission = rememberGalleryPermission()
    var saving by remember(id) { mutableStateOf(false) }
    var moving by remember(id) { mutableStateOf(false) }
    val group = sticker.group.ifEmpty { stringResource(R.string.sticker_group_default) }
    Text(
        stringResource(R.string.sticker_group_current, group),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CapsuleButton(
            text = stringResource(if (saving) R.string.sticker_art_saving else R.string.sticker_art_save),
            leadingIcon = AppIcons.Download,
            enabled = !saving,
            modifier = Modifier.heightIn(min = 48.dp),
            onClick = {
                if (saving) return@CapsuleButton
                saving = true
                scope.launch {
                    try {
                        if (!galleryPermission()) return@launch
                        val image = withContext(Dispatchers.IO) { store.exportSticker(id) }
                        saveStudioImage(context, image)
                        Toast.makeText(context, resources.getString(R.string.sticker_art_saved), Toast.LENGTH_SHORT).show()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        Toast.makeText(context, resources.getString(R.string.image_chat_save_failed), Toast.LENGTH_SHORT).show()
                    } finally {
                        saving = false
                    }
                }
            },
        )
        CapsuleButton(
            text = stringResource(R.string.sticker_group_move),
            leadingIcon = AppIcons.SwitchArrows,
            enabled = !saving,
            onClick = { moving = true },
            modifier = Modifier.heightIn(min = 48.dp),
        )
    }
    if (moving) {
        StickerGroupDialog(store, sticker, onDismiss = { moving = false }, onDone = { moving = false })
    }
}
