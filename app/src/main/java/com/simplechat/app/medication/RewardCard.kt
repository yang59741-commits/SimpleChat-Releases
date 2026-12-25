package com.simplechat.app.medication

import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.userMessage
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.CrayonHatch
import com.simplechat.app.ui.common.JournalImageViewer
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.common.solidEdge
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 上方是 4:5 的封纸或清晰奖励，下方是打卡状态。只有真实打卡记录存在时才解码清晰图。
 * 准备、重试和重新生成不会拦住拍照。
 */
@Composable
internal fun RewardCard(
    image: File?,
    milestone: Int?,
    status: RewardStatus?,
    record: MedicationRecord?,
    photo: File?,
    saving: Boolean,
    dose: Dose,
    reveal: Boolean,
    onRevealFinished: () -> Unit,
    onTakePhoto: () -> Unit,
    onOpenReward: () -> Unit,
    onOpenPhoto: () -> Unit,
    onPrepare: () -> Unit,
    projectName: String = "",
) {
    val colors = LocalChatColors.current
    val motion = rememberMotionEnabled()
    val revealClock = remember(dose.day, reveal) { Animatable(0f) }
    val tearing = reveal && motion && image != null && record != null
    val sharpState = rememberPhotoState(image?.takeIf { record != null }, maxSide = 960)
    val sharp = sharpState.bitmapOrNull
    val latestSharp by rememberUpdatedState(sharp)
    val finishReveal by rememberUpdatedState(onRevealFinished)
    LaunchedEffect(reveal, motion, image, record != null) {
        if (!reveal || record == null) return@LaunchedEffect
        if (motion && image != null &&
            withTimeoutOrNull(850L) { snapshotFlow { latestSharp }.first { it != null } } != null
        ) {
            revealClock.animateTo(1f, tween(820, easing = CubicBezierEasing(0.32f, 0.08f, 0.22f, 1f)))
        }
        finishReveal()
    }
    val locked = record == null && !dose.open
    val showSeal = record == null || tearing
    val tiny = rememberPhoto(image?.takeIf { showSeal }, maxSide = 24)
    val thumb = rememberPhoto(photo?.takeIf { image != null && record != null }, maxSide = 200)
    val artShape = SketchShapes.CardNeat
    SettingsCard {
        Column {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .widthIn(max = 340.dp)
                    .fillMaxWidth()
                    .padding(10.dp)
                    .aspectRatio(4f / 5f)
                    .crayonBorder(artShape, colors.outline, width = 1.5.dp, seed = 64)
                    .clip(artShape)
                    .paper(colors.fieldBackground),
                contentAlignment = Alignment.Center,
            ) {
                if (image != null) {
                    if (record != null) {
                        if (sharp != null) {
                            Image(
                                bitmap = sharp,
                                contentDescription = if (tearing) null else stringResource(R.string.v3_med_reward_cd),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(if (tearing) Modifier else Modifier.clickable(role = Role.Image, onClick = onOpenReward)),
                            )
                        }
                        if (sharpState == LoadedImage.Missing) {
                            CapsuleButton(text = stringResource(R.string.viewer_image_missing), onClick = onOpenReward)
                        }
                        if (!tearing) {
                            milestone?.let {
                                MilestoneBadge(it, Modifier.align(Alignment.TopStart).padding(12.dp))
                            }
                            PhotoBubble(
                                thumb = thumb,
                                size = 60,
                                onClick = onOpenPhoto,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                                isPlaceholder = record.isPlaceholder || photo == null,
                            )
                        }
                    }
                    if (showSeal) {
                        val hint = if (locked) stringResource(R.string.med_opens_at, dose.opensAt.format(TimeFormat))
                        else stringResource(R.string.v3_med_reward_tear_hint)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(enabled = !locked && !saving && record == null, role = Role.Button, onClick = onTakePhoto),
                        ) {
                            if (tiny != null) {
                                // A tiny source keeps the reward illegible on Android versions without blur.
                                Image(
                                    bitmap = tiny,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            alpha = (1f - revealClock.value * 1.65f).coerceAtLeast(0f)
                                            compositingStrategy = CompositingStrategy.ModulateAlpha
                                        }
                                        .blur(26.dp, BlurredEdgeTreatment.Rectangle),
                                )
                            }
                            RewardSeal(
                                milestone = milestone,
                                hint = hint,
                                progress = { revealClock.value },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    // 重新生成时保留原图，提示放在边角。
                    if (status == RewardStatus.Generating) {
                        CircularProgressIndicator(
                            color = colors.actionText,
                            strokeWidth = 2.dp,
                            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).size(22.dp),
                        )
                    }
                } else {
                    when (status) {
                        RewardStatus.Generating -> Developing()
                        is RewardStatus.Failed -> RewardMessage(
                            icon = AppIcons.Info,
                            title = stringResource(R.string.med_reward_failed, status.error.userMessage()),
                            hint = stringResource(R.string.med_reward_failed_hint),
                            action = stringResource(R.string.med_reward_retry),
                            onAction = onPrepare,
                        )
                        null -> RewardMessage(
                            icon = AppIcons.Brush,
                            title = stringResource(R.string.v3_med_reward_idle),
                            hint = null,
                            action = stringResource(R.string.med_reward_prepare),
                            onAction = onPrepare,
                        )
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 2.dp, bottom = 14.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f).widthIn(min = 148.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val task = projectName.trim()
                    val checkInHint = if (task.isNotEmpty()) {
                        stringResource(R.string.v3_med_check_in_hint_named, task)
                    } else {
                        stringResource(R.string.v3_med_check_in_hint)
                    }
                    Text(checkInTitle(saving, record, dose, projectName), style = MaterialTheme.typography.titleMedium)
                    Text(
                        checkInDetail(record, dose, hint = checkInHint),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.actionText,
                    )
                }
                when {
                    saving -> CircularProgressIndicator(modifier = Modifier.size(25.dp))
                    tearing -> Text(
                        stringResource(R.string.v3_med_reward_tearing),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.actionText,
                    )
                    record == null -> MedicationAction(
                        stringResource(R.string.daily_window_check_in),
                        onTakePhoto,
                        icon = AppIcons.Camera,
                        enabled = !locked,
                    )
                    image == null -> CapsuleButton(
                        text = stringResource(if (photo == null) R.string.daily_checkin_details else R.string.v3_med_photo_view),
                        leadingIcon = AppIcons.Image,
                        onClick = onOpenPhoto,
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    )
                }
            }
        }
    }
}

/** 纪念版左上角的小标签：半透明黑底白字，压在任何画面上都看得清。 */
@Composable
private fun MilestoneBadge(days: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(AppIcons.Award, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
        Text(
            text = stringResource(R.string.med_reward_milestone, days),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
        )
    }
}

/** 右下角打卡照保留略带蜡笔起伏的纸边，覆盖在照片上也能辨认；超过 30 天归档后显示默认打卡徽章。 */
@Composable
private fun PhotoBubble(
    thumb: ImageBitmap?,
    size: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPlaceholder: Boolean = false,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    val label = stringResource(if (isPlaceholder) R.string.daily_checkin_details else R.string.med_reward_photo_cd)
    Box(
        modifier = modifier
            .size(size.dp)
            .hardShadow(CircleShape, color = Color.Black.copy(alpha = 0.45f), offsetX = 2.dp, offsetY = 3.dp)
            .crayonBorder(CircleShape, colors.softLine, width = SoftLineWidth, seed = 91)
            .clip(CircleShape)
            .background(if (isPlaceholder) colors.capsuleSelected else colors.card)
            .clickable(role = Role.Image, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(3.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            isPlaceholder -> Icon(AppIcons.CircleCheck, null, tint = primary, modifier = Modifier.size((size * 0.42f).dp))
            thumb != null -> Image(thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(CircleShape))
            else -> Icon(AppIcons.Camera, null, tint = colors.actionText, modifier = Modifier.size(20.dp))
        }
    }
}

/** 超过 30 天归档后的打卡证明占位卡：使用默认手账打卡徽章图标替代原实拍图。 */
@Composable
internal fun ArchivedCheckInCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val primary = MaterialTheme.colorScheme.primary
    Column(
        modifier = modifier
            .widthIn(max = 300.dp)
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .clip(SketchShapes.CardNeat)
            .paper(colors.card)
            .crayonBorder(SketchShapes.CardNeat, colors.outline, width = 1.6.dp, seed = 73)
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(104.dp)
                .clip(CircleShape)
                .background(colors.capsuleSelected)
                .crayonBorder(CircleShape, primary, width = 1.8.dp, seed = 77),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AppIcons.CircleCheck,
                contentDescription = stringResource(R.string.v3_med_photo_archived_title),
                tint = primary,
                modifier = Modifier.size(48.dp),
            )
        }
        Text(
            text = stringResource(R.string.v3_med_photo_archived_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.v3_med_photo_archived_hint),
            style = MaterialTheme.typography.bodySmall,
            color = colors.actionText,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Developing() {
    val colors = LocalChatColors.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CrayonHatch(Modifier.fillMaxSize())
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(18.dp).background(colors.card, SketchShapes.CardNeat).padding(14.dp),
        ) {
            Icon(AppIcons.Brush, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            Text(stringResource(R.string.med_reward_developing), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.med_reward_developing_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.actionText,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun RewardMessage(icon: ImageVector, title: String, hint: String?, action: String, onAction: () -> Unit) {
    val colors = LocalChatColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.actionText, modifier = Modifier.size(28.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        hint?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = colors.actionText, textAlign = TextAlign.Center)
        }
        CapsuleButton(
            text = action,
            onClick = onAction,
            modifier = Modifier.sizeIn(minHeight = 48.dp),
        )
    }
}

/** 紧凑主操作，和通用胶囊按钮沿用相同的墨线、按压手感和触控面积。 */
@Composable
internal fun MedicationAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = LocalChatColors.current
    val scheme = MaterialTheme.colorScheme
    val ink = if (enabled) scheme.onPrimary else colors.actionText
    Row(
        modifier = modifier
            .sizeIn(minHeight = 48.dp)
            .crayonPressable(
                shape = SketchShapes.PillNeat,
                background = if (enabled) scheme.primary else colors.divider,
                onClick = onClick,
                enabled = enabled,
                shadow = enabled,
                borderColor = if (enabled) colors.solidEdge(scheme.primary, LocalIsDarkTheme.current) else colors.outline,
                borderWidth = SoftLineWidth,
                seed = 41,
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        icon?.let { Icon(it, null, tint = ink, modifier = Modifier.size(16.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = ink, textAlign = TextAlign.Center)
    }
}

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
