package com.simplechat.app.ui.markdown

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

internal suspend fun WebView.previewJavascript(script: String): String? = suspendCancellableCoroutine { result ->
    evaluateJavascript(script) { if (result.isActive) result.resume(it) }
}

private suspend fun capturePage(view: WebView, diagram: Boolean): Bitmap {
    if (view.width <= 0 || view.height <= 0 || !view.isAttachedToWindow) throw IOException("Preview unavailable")
    if (diagram) view.previewJavascript("beginDiagramExport()")
    try {
        return suspendCancellableCoroutine { result ->
            view.postVisualStateCallback(0L, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (!result.isActive) return
                    result.resumeWith(runCatching {
                        check(view.isAttachedToWindow && view.width > 0 && view.height > 0)
                        val scale = minOf(1f, 2048f / maxOf(view.width, view.height))
                        val bitmap = Bitmap.createBitmap(maxOf(1, (view.width * scale).toInt()),
                            maxOf(1, (view.height * scale).toInt()), Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bitmap)
                        canvas.scale(scale, scale)
                        view.draw(canvas)
                        bitmap
                    })
                }
            })
        }
    } finally {
        if (diagram && view.isAttachedToWindow) view.evaluateJavascript("endDiagramExport()", null)
    }
}

@Composable
internal fun WebPreviewImageActions(view: WebView?, diagram: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = if (diagram) "diagram" else "artboard"
    var exporting by remember { mutableStateOf(false) }
    fun export(uri: Uri?) {
        val current = view ?: return
        if (exporting) return
        exporting = true
        scope.launch {
            try {
                val bitmap = capturePage(current, diagram)
                val shareUri = withContext(Dispatchers.IO) {
                    if (uri != null) {
                        context.contentResolver.openOutputStream(uri, "wt")?.use {
                            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("PNG encoding failed")
                        } ?: throw IOException("Output unavailable")
                        null
                    } else {
                        val directory = File(context.cacheDir, "captures").apply { mkdirs() }
                        val file = File.createTempFile("diagram-", ".png", directory)
                        try {
                            file.outputStream().use {
                                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("PNG encoding failed")
                            }
                            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        } catch (failure: Exception) {
                            file.delete()
                            throw failure
                        }
                    }
                }
                if (shareUri != null) {
                    val send = Intent(Intent.ACTION_SEND).setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, shareUri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri(name, shareUri)
                    context.startActivity(Intent.createChooser(send, null))
                } else {
                    Toast.makeText(context, R.string.imagegen_saved, Toast.LENGTH_SHORT).show()
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Toast.makeText(context, R.string.imagegen_save_target_failed, Toast.LENGTH_SHORT).show()
            } finally {
                exporting = false
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) {
        if (it != null) export(it)
    }
    IconCircleButton(AppIcons.Download, stringResource(R.string.imagegen_save), onClick = {
        save.launch("$name.png")
    }, enabled = view != null && !exporting, size = 42.dp)
    if (diagram) {
        TextButton(onClick = { export(null) }, enabled = view != null && !exporting) {
            Text(stringResource(R.string.artboard_share_image))
        }
    }
}

@Composable
internal fun ExportArtboardDocument(document: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Output unavailable")
                    output.bufferedWriter(Charsets.UTF_8).use { it.write(document) }
                }
                Toast.makeText(context, R.string.artboard_exported, Toast.LENGTH_SHORT).show()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Toast.makeText(context, R.string.imagegen_save_target_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    TextButton(onClick = { launcher.launch("artboard.html") }) { Text(stringResource(R.string.artboard_export_html)) }
}
