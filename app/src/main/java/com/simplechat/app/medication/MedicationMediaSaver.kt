package com.simplechat.app.medication

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.simplechat.app.R
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun rememberGalleryPermission(): suspend () -> Boolean {
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        waiting?.complete(granted)
        waiting = null
        if (!granted) Toast.makeText(context, R.string.med_storage_permission, Toast.LENGTH_SHORT).show()
    }
    return {
        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) true else {
            val result = waiting ?: CompletableDeferred<Boolean>().also {
                waiting = it
                request.launch(permission)
            }
            result.await()
        }
    }
}

internal enum class MediaSaveResult {
    SAVED,
    MISSING_SOURCE,
    FAILED,
}

/**
 * 将每日事宜打卡照或奖励图保存到手机系统相册 `Pictures/FuChat/`。
 *
 * 与周刊海报导出保持一致的零权限 `MediaStore` 写法（Android 10+ 走 `RELATIVE_PATH` + `IS_PENDING`，
 * Android 8–9 写入公共 Pictures 目录并登记 MediaStore）。
 */
internal object MedicationMediaSaver {

    fun rewardDisplayStem(day: LocalDate): String = "FuChat-reward-$day"

    fun proofDisplayStem(day: LocalDate): String = "FuChat-checkin-$day"

    suspend fun saveJpegToGallery(
        context: Context,
        sourceFile: File,
        displayStem: String,
    ): MediaSaveResult = withContext(Dispatchers.IO) {
        if (!sourceFile.isFile || sourceFile.length() <= 0L) {
            return@withContext MediaSaveResult.MISSING_SOURCE
        }
        runCatching {
            val resolver = context.applicationContext.contentResolver
            val safeStem = displayStem.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val legacy = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                createLegacyFile(safeStem)
            } else {
                null
            }
            val displayName = legacy?.name ?: "$safeStem.jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/FuChat")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                } else {
                    @Suppress("DEPRECATION")
                    put(MediaStore.Images.Media.DATA, requireNotNull(legacy).absolutePath)
                }
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore insert failed")
            try {
                resolver.openOutputStream(uri)?.use { output ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(output)
                    }
                    output.flush()
                } ?: error("MediaStore output stream unavailable")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val done = ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING, 0)
                    }
                    resolver.update(uri, done, null, null)
                } else if (legacy != null) {
                    val done = ContentValues().apply {
                        put(MediaStore.Images.Media.SIZE, legacy.length())
                    }
                    resolver.update(uri, done, null, null)
                }
                MediaSaveResult.SAVED
            } catch (error: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                legacy?.delete()
                throw error
            }
        }.getOrElse { MediaSaveResult.FAILED }
    }

    @Suppress("DEPRECATION")
    private fun createLegacyFile(stem: String): File {
        val root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        val directory = File(root, "FuChat")
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create Pictures/FuChat" }
        var index = 0
        var file = File(directory, "$stem.jpg")
        while (!file.createNewFile()) {
            index++
            file = File(directory, "$stem ($index).jpg")
        }
        return file
    }
}
