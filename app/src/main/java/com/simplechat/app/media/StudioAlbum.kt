package com.simplechat.app.media

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun saveStudioImage(context: Context, image: Attachment) = withContext(Dispatchers.IO) {
    val ext = when (image.mime.lowercase()) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        else -> "png"
    }
    val resolver = context.contentResolver
    val name = "Fu chat-${UUID.randomUUID()}.$ext"
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.MIME_TYPE, image.mime)
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SimpleChat")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "SimpleChat")
            check(dir.isDirectory || dir.mkdirs())
            @Suppress("DEPRECATION")
            put(MediaStore.Images.Media.DATA, File(dir, name).absolutePath)
        }
    }
    val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    try {
        checkNotNull(resolver.openOutputStream(uri)).use { output ->
            val source = AttachmentFiles.resolveFile(context, image)
            if (source != null) source.inputStream().use { check(it.copyTo(output) > 0) }
            else {
                require(image.data.isNotBlank())
                output.write(Base64.decode(image.data, Base64.DEFAULT))
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) > 0)
        }
    } catch (error: Exception) {
        resolver.delete(uri, null, null)
        throw error
    }
}
