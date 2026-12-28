package com.simplechat.app.media

import android.content.Context
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class StudioSaves(
    val saveImage: (Attachment) -> Unit,
    val saveImageAs: (Attachment) -> Unit,
    val requestAlbum: (List<Attachment>) -> Unit,
)

@Composable
internal fun StudioPanelActions.studioSaves(viewerNotice: MutableState<ViewerSaveNotice?>?): StudioSaves = with(ui) {
    val resources = LocalResources.current
    val saveTargetText = stringResource(R.string.imagegen_save_target_failed)
    val savedText = stringResource(R.string.imagegen_saved)
    fun reportSave(text: String, error: Boolean = false, transient: Boolean = true) {
        if (viewerNotice != null) viewerNotice.value = ViewerSaveNotice(text, error)
        else tell(text, error = error, transient = transient)
    }
    val saveContract = remember {
        object : ActivityResultContracts.CreateDocument("image/png") {
            override fun createIntent(context: Context, input: String): android.content.Intent {
                val mime = when (input.substringAfterLast('.')) {
                    "jpg" -> "image/jpeg"
                    "webp" -> "image/webp"
                    "gif" -> "image/gif"
                    else -> "image/png"
                }
                return super.createIntent(context, input).setType(mime)
            }
        }
    }
    val save = rememberLauncherForActivityResult(saveContract) { uri ->
        val image = saving
        if (uri != null && image != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val inline = AttachmentFiles.materialize(context, image)
                    check(inline.data.isNotEmpty()) { sourceMissingText }
                    context.contentResolver.openOutputStream(uri)?.use { it.write(Base64.decode(inline.data, Base64.DEFAULT)) }
                        ?: error(saveTargetText)
                }
                reportSave(savedText)
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { reportSave(failure(error), error = true, transient = false) }
        }
    }
    fun saveImageAs(image: Attachment) {
        saving = image
        val suffix = when (image.mime.lowercase()) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "png"
        }
        save.launch("generated-${System.currentTimeMillis()}.$suffix")
    }
    var pendingAlbum by remember { mutableStateOf(emptyList<Attachment>()) }
    fun saveToAlbum(images: List<Attachment>) {
        scope.launch {
            var failed = 0
            for (image in images) {
                try { saveStudioImage(context, image) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { failed++ }
            }
            reportSave(if (images.size == 1 && failed == 0) savedText else resources.getString(R.string.studio_batch_saved, images.size - failed, failed),
                error = failed > 0)
        }
    }
    val albumPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) saveToAlbum(pendingAlbum) else reportSave(saveTargetText, error = true, transient = false)
        pendingAlbum = emptyList()
    }
    fun requestAlbum(images: List<Attachment>) {
        val permission = android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (android.os.Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingAlbum = images
            albumPermission.launch(permission)
        } else saveToAlbum(images)
    }
    fun saveImage(image: Attachment) = requestAlbum(listOf(image))
    StudioSaves(::saveImage, ::saveImageAs, ::requestAlbum)
}
