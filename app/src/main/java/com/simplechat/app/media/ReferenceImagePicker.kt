package com.simplechat.app.media

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.data.Res
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class ReferenceImagePicker(val camera: () -> Unit, val gallery: () -> Unit, val file: () -> Unit)

/** 只要一张图的场景（如奖励图设置）：相册也是单选。 */
@Composable
internal fun rememberReferenceImagePicker(
    enabled: Boolean,
    onSelected: (Attachment) -> Unit,
    onError: (String) -> Unit,
    onLoading: (Boolean) -> Unit,
): ReferenceImagePicker {
    val selected by rememberUpdatedState(onSelected)
    return rememberReferenceImagesPicker(
        enabled = enabled,
        maxItems = 1,
        onSelected = { images -> images.firstOrNull()?.let(selected) },
        onError = onError,
        onLoading = onLoading,
    )
}

/**
 * 多张参考图：相册一次可多选（最多 [maxItems] 张），相机 / 文件各取一张。
 *
 * 一次选中的几张按选择顺序**一起**交给 [onSelected]；其中读不出的跳过，并用 [onError] 提一句，
 * 读得出的照常送达 —— 不让一张坏图把整批作废。
 */
@Composable
internal fun rememberReferenceImagesPicker(
    enabled: Boolean,
    maxItems: Int,
    onSelected: (List<Attachment>) -> Unit,
    onError: (String) -> Unit,
    onLoading: (Boolean) -> Unit,
): ReferenceImagePicker {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val active by rememberUpdatedState(enabled)
    val selected by rememberUpdatedState(onSelected)
    val error by rememberUpdatedState(onError)
    val loading by rememberUpdatedState(onLoading)
    var capture by rememberSaveable { mutableStateOf<String?>(null) }
    fun import(uris: List<Uri>, camera: Boolean = false) {
        if (!active) {
            if (camera) uris.forEach { AttachmentImport.discardCapture(context, it) }
            return
        }
        loading(true)
        scope.launch {
            try {
                // ACTION_OPEN_DOCUMENT 回退不限制选择数量，解码前只取前 maxItems 张。
                val boundedUris = uris.take(maxItems.coerceAtLeast(1))
                val trimmed = boundedUris.size < uris.size
                val images = ArrayList<Attachment>(boundedUris.size)
                var failed = false
                for (uri in boundedUris) {
                    val image = AttachmentImport.image(context, uri).getOrNull()
                    if (image != null) images += image else failed = true
                }
                if (images.isNotEmpty()) selected(images)
                if (trimmed || failed) {
                    val messages = listOfNotNull(
                        if (trimmed) Res.get(R.string.media_err_too_many_references) else null,
                        if (failed) Res.get(R.string.attach_read_failed) else null,
                    )
                    error(messages.joinToString("\n"))
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { error(Res.get(R.string.attach_read_failed)) }
            finally {
                if (camera) uris.forEach { AttachmentImport.discardCapture(context, it) }
                loading(false)
            }
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = capture?.let(Uri::parse)
        capture = null
        if (uri != null) {
            if (ok) import(listOf(uri), camera = true) else AttachmentImport.discardCapture(context, uri)
        }
    }
    val single = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) import(listOf(uri))
    }
    // PickMultipleVisualMedia 要求上限 > 1；单选场景不会走这个启动器。
    val multiple = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems.coerceAtLeast(2)),
    ) { uris -> if (uris.isNotEmpty()) import(uris) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) import(listOf(uri))
    }
    DisposableEffect(context) {
        onDispose {
            if (context.findReferenceActivity()?.isChangingConfigurations != true) {
                capture?.let { AttachmentImport.discardCapture(context, Uri.parse(it)) }
            }
        }
    }
    return ReferenceImagePicker(
        camera = {
            if (active) {
                var uri: Uri? = null
                try {
                    val created = AttachmentImport.newCaptureUri(context)
                    uri = created
                    capture = created.toString()
                    camera.launch(created)
                } catch (_: Exception) {
                    uri?.let { AttachmentImport.discardCapture(context, it) }
                    capture = null
                    error(Res.get(R.string.attach_camera_file_failed))
                }
            }
        },
        gallery = {
            if (active) {
                val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                if (maxItems > 1) multiple.launch(request) else single.launch(request)
            }
        },
        file = { if (active) file.launch("image/*") },
    )
}

private tailrec fun Context.findReferenceActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findReferenceActivity()
    else -> null
}
