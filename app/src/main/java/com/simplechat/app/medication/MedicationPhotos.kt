package com.simplechat.app.medication

import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.JournalImageViewer
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.asLoadedImage
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 点打卡照片看大图；超过 30 天归档的记录展示默认打卡徽章占位卡，实拍图支持一键保存到相册。 */
@Composable
internal fun PhotoDialog(
    day: LocalDate,
    record: MedicationRecord,
    file: File?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val checkedAt = Instant.ofEpochMilli(record.at).atZone(ZoneId.systemDefault())
    val date = checkedAt.format(DateTimeFormatter.ofPattern(stringResource(R.string.med_day_title), locale))
    val time = checkedAt.format(TimeFormat)
    if (record.selfReported || (file == null && !record.isPlaceholder) || LocalMedicationPrivacy.current) {
        JournalDialog(onDismissRequest = onDismiss) {
            Text(day.toString(), style = MaterialTheme.typography.titleLarge)
            Text(if (record.selfReported) stringResource(R.string.daily_checkin_recorded) else stringResource(R.string.med_checked_at, time))
            JournalDialogAction(stringResource(R.string.action_got_it), onClick = onDismiss, primary = true)
        }
        return
    }
    val galleryPermission = rememberGalleryPermission()
    val image = rememberPhotoState(file?.takeUnless { record.isPlaceholder }, maxSide = 1600)
    var savingGallery by remember { mutableStateOf(false) }
    JournalImageViewer(
        title = stringResource(R.string.v3_med_photo_view),
        subtitle = "$date · $time",
        onDismiss = onDismiss,
        footer = {
            if (record.isPlaceholder) {
                Text(
                    stringResource(R.string.v3_med_photo_archived_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        stringResource(R.string.v3_med_photo_local),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    if (file != null) {
                        if (savingGallery) {
                            CircularProgressIndicator(color = LocalContentColor.current, modifier = Modifier.size(24.dp))
                        } else {
                            CapsuleButton(
                                text = stringResource(R.string.med_save_photo),
                                leadingIcon = AppIcons.Download,
                                onClick = {
                                    savingGallery = true
                                    scope.launch {
                                        if (!galleryPermission()) {
                                            savingGallery = false
                                            return@launch
                                        }
                                        val result = MedicationMediaSaver.saveJpegToGallery(
                                            context = context,
                                            sourceFile = file,
                                            displayStem = MedicationMediaSaver.proofDisplayStem(day),
                                        )
                                        savingGallery = false
                                        val message = when (result) {
                                            MediaSaveResult.SAVED -> R.string.med_save_done
                                            MediaSaveResult.MISSING_SOURCE -> R.string.med_save_missing
                                            MediaSaveResult.FAILED -> R.string.med_save_failed
                                        }
                                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.sizeIn(minHeight = 48.dp),
                            )
                        }
                    }
                }
            }
        },
    ) {
        if (record.isPlaceholder) ArchivedCheckInCard(onClick = onDismiss)
        else Picture(image, stringResource(R.string.v3_med_photo_cd))
    }
}

private const val MedicationPhotoCacheBytes = 10 * 1024 * 1024 // 10 MB

private val MedicationPhotoCache = object : LruCache<String, ImageBitmap>(MedicationPhotoCacheBytes) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        value.asAndroidBitmap().allocationByteCount.coerceAtLeast(1)
}

/** 释放每日事宜打卡页照片与奖励图内存缓存（供 `App.onTrimMemory` 调用）。 */
fun clearMedicationPhotoCache() {
    MedicationPhotoCache.evictAll()
}

/** 后台按需降采样解码照片并复用进程级内存缓存。文件不在了就返回 null（圆圈里留空，但打卡记录仍在）。 */
@Composable
internal fun rememberPhoto(file: File?, maxSide: Int): ImageBitmap? =
    rememberPhotoState(file, maxSide).bitmapOrNull

@Composable
internal fun rememberPhotoState(file: File?, maxSide: Int): LoadedImage {
    val path = file?.path
    val cacheKey = if (path != null) "$path@$maxSide" else null
    val cached = remember(cacheKey) { cacheKey?.let { MedicationPhotoCache.get(it) } }
    var image by remember(cacheKey) {
        mutableStateOf<LoadedImage>(when {
            file == null -> LoadedImage.Missing
            cached != null -> LoadedImage.Ready(cached)
            else -> LoadedImage.Loading
        })
    }
    LaunchedEffect(cacheKey) {
        if (file == null || cacheKey == null) {
            image = LoadedImage.Missing
            return@LaunchedEffect
        }
        val hit = MedicationPhotoCache.get(cacheKey)
        if (hit != null) {
            image = LoadedImage.Ready(hit)
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) { decodeSampled(file, maxSide) }
        if (decoded != null) {
            val bytes = decoded.asAndroidBitmap().allocationByteCount
            if (bytes <= MedicationPhotoCacheBytes / 2) {
                MedicationPhotoCache.put(cacheKey, decoded)
            }
        }
        image = decoded.asLoadedImage()
    }
    return image
}

private fun decodeSampled(file: File, maxSide: Int): ImageBitmap? {
    if (!file.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    var longest = max(bounds.outWidth, bounds.outHeight)
    while (longest / 2 >= maxSide) {
        sample *= 2
        longest /= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
}
