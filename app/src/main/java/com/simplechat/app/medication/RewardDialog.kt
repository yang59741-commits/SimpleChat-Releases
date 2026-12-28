package com.simplechat.app.medication

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.JournalImageViewer
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * 相册里点开某一天：奖励图大图 + 右下角那天的打卡照，
 * 底下一行日期、那晚天气、打卡时间，以及「保存」「设为壁纸」。
 */
@Composable
internal fun RewardDialog(
    day: LocalDate,
    reward: File,
    info: RewardImage,
    record: MedicationRecord,
    photo: File?,
    onOpenPhoto: () -> Unit,
    onDismiss: () -> Unit,
    downloaded: Boolean = false,
    onDownloaded: () -> Unit = {},
    canRegenerate: Boolean,
    onRegenerate: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val image = rememberPhotoState(reward, maxSide = 1600)
    val thumb = rememberPhoto(photo?.takeUnless { record.isPlaceholder }, maxSide = 240)
    val dayFormat = DateTimeFormatter.ofPattern(stringResource(R.string.med_day_title), locale)
    var wallpaperMenu by remember { mutableStateOf(false) }
    var settingWallpaper by remember { mutableStateOf(false) }
    var savingGallery by remember { mutableStateOf(false) }
    val setWallpaper: (WallpaperTarget) -> Unit = { target ->
        wallpaperMenu = false
        settingWallpaper = true
        scope.launch {
            val result = RewardWallpaper.set(context, reward, target)
            settingWallpaper = false
            val message = when (result) {
                WallpaperResult.DONE -> R.string.reward_wallpaper_done
                WallpaperResult.UNSUPPORTED -> R.string.reward_wallpaper_unsupported
                WallpaperResult.FAILED -> R.string.reward_wallpaper_failed
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    val galleryPermission = rememberGalleryPermission()
    val saveToGallery: () -> Unit = {
        if (!savingGallery) {
            savingGallery = true
            scope.launch {
                if (!galleryPermission()) {
                    savingGallery = false
                    return@launch
                }
                val result = MedicationMediaSaver.saveJpegToGallery(
                    context = context,
                    sourceFile = reward,
                    displayStem = MedicationMediaSaver.rewardDisplayStem(day),
                )
                savingGallery = false
                if (result == MediaSaveResult.SAVED) onDownloaded()
                val message = when (result) {
                    MediaSaveResult.SAVED -> R.string.med_save_done
                    MediaSaveResult.MISSING_SOURCE -> R.string.med_save_missing
                    MediaSaveResult.FAILED -> R.string.med_save_failed
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val time = Instant.ofEpochMilli(record.at).atZone(ZoneId.systemDefault()).format(TimeFormat)
    val checked = stringResource(R.string.med_checked_at, time)
    val weather = info.weather?.let {
        stringResource(R.string.med_reward_weather, stringResource(it.kind.labelRes), it.temperature)
    }
    JournalImageViewer(
        title = stringResource(R.string.v3_med_reward_cd),
        subtitle = day.format(dayFormat),
        onDismiss = onDismiss,
        footer = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    listOfNotNull(weather, checked).joinToString("  ·  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalContentColor.current,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    if (savingGallery) {
                        CircularProgressIndicator(color = LocalContentColor.current, modifier = Modifier.size(24.dp))
                    } else {
                        CapsuleButton(
                            text = stringResource(if (downloaded) R.string.med_saved_photo else R.string.med_save_photo),
                            leadingIcon = if (downloaded) AppIcons.Check else AppIcons.Download,
                            onClick = saveToGallery,
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        )
                    }
                    Box {
                        if (settingWallpaper) {
                            CircularProgressIndicator(color = LocalContentColor.current, modifier = Modifier.size(24.dp))
                        } else {
                            CapsuleButton(
                                text = stringResource(R.string.reward_wallpaper),
                                leadingIcon = AppIcons.Monitor,
                                onClick = { wallpaperMenu = true },
                                modifier = Modifier.sizeIn(minHeight = 48.dp),
                            )
                        }
                        AppMenu(expanded = wallpaperMenu, onDismissRequest = { wallpaperMenu = false }) {
                            AppMenuItem(stringResource(R.string.reward_wallpaper_lock), null) { setWallpaper(WallpaperTarget.LOCK) }
                            AppMenuItem(stringResource(R.string.reward_wallpaper_home), null) { setWallpaper(WallpaperTarget.HOME) }
                            AppMenuItem(stringResource(R.string.reward_wallpaper_both), null) { setWallpaper(WallpaperTarget.BOTH) }
                        }
                    }
                }
            }
        },
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Picture(image, stringResource(R.string.v3_med_reward_cd), missingAction = {
                CapsuleButton(
                    text = stringResource(R.string.med_reward_regenerate),
                    enabled = canRegenerate,
                    onClick = onRegenerate,
                )
            })
            info.milestone?.let { MilestoneBadge(it, Modifier.align(Alignment.TopStart).padding(14.dp)) }
            PhotoBubble(
                thumb = thumb,
                size = 68,
                onClick = onOpenPhoto,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                isPlaceholder = record.isPlaceholder || photo == null,
            )
        }
    }
}

/** 天气类别的界面文案（「小雨 12°」里的「小雨」）。 */
internal val WeatherKind.labelRes: Int
    get() = when (this) {
        WeatherKind.CLEAR -> R.string.weather_clear
        WeatherKind.PARTLY_CLOUDY -> R.string.weather_partly_cloudy
        WeatherKind.CLOUDY -> R.string.weather_cloudy
        WeatherKind.FOG -> R.string.weather_fog
        WeatherKind.DRIZZLE -> R.string.weather_drizzle
        WeatherKind.RAIN -> R.string.weather_rain
        WeatherKind.SNOW -> R.string.weather_snow
        WeatherKind.THUNDER -> R.string.weather_thunder
    }
