package com.simplechat.app.zine

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.auxiliaryConnection
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.HelpInfoButton
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.ModelVendorBadge
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourReplayButton
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.flow.catch

/**
 * 视图 6：周刊与印章设置页（严格对齐 demo `renderSettings()`）。
 */
@Composable
fun ZineSettingsScreen(
    onBack: () -> Unit,
    onOpenGenerate: () -> Unit,
    onOpenSample: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = remember(context) { (context.applicationContext as App).container }
    val zineState by container.zineStore.flow.collectAsStateWithLifecycle()
    val storedSettings by container.settingsStore.flow.collectAsStateWithLifecycle(initialValue = null)
    val settings = zineState.settings
    val models = remember(storedSettings, settings.modelId) {
        val connection = storedSettings?.auxiliaryConnection()
        buildList {
            add("")
            if (connection != null) {
                ZineGenerator.editorialModels(connection, settings.modelId).forEach { add(it.id) }
            }
        }
    }
    val selectedModel = settings.modelId.takeIf { it in models }.orEmpty()
    val colors = LocalChatColors.current

    var replay by rememberSaveable { mutableStateOf(false) }
    PageGuide(TourChapter.ZINE, ready = storedSettings != null, replay = replay) { replay = false }
    var advancedOpen by remember { mutableStateOf(false) }
    val safeMediaFlow = remember(container) { container.mediaConfigStore.flow.catch { emit(MediaConfig()) } }
    val mediaConfig by safeMediaFlow.collectAsStateWithLifecycle(initialValue = null)

    BackHandler { onBack() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .paper()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconCircleButton(
                icon = AppIcons.ChevronLeft,
                contentDescription = stringResource(R.string.action_back),
                onClick = onBack,
            )
            Column(modifier = Modifier.weight(1f).padding(start = 6.dp)) {
                Text(
                    text = stringResource(R.string.zine_settings_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.zine_settings_sub),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TourReplayButton { replay = true }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .zinePressable(shape = ZineCardShape, background = colors.card, onClick = onOpenSample)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.sample_zine_49),
                    contentDescription = null,
                    modifier = Modifier.size(width = 54.dp, height = 40.dp).clip(ZineSmallCardShape),
                    contentScale = ContentScale.Crop,
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.journal_sample),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "VOL.00 · " + stringResource(R.string.sample_zine_title),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = AppIcons.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 1. 周日晚自动装订 + 打卡后再出刊 + 兜底送达时间
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(ZineCardShape, offsetX = 2.dp, offsetY = 3.dp)
                    .background(colors.card, ZineCardShape)
                    .border(1.dp, colors.outline, ZineCardShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ZineSettingsSwitchRow(
                    modifier = Modifier.guideAnchor(GuideTarget.ZineSchedule),
                    title = stringResource(R.string.zine_set_autobind),
                    desc = stringResource(R.string.zine_set_autobind_desc),
                    checked = settings.autoBind,
                    onCheckedChange = { on ->
                        container.zineStore.updateSettings { it.copy(autoBind = on) }
                        ZineScheduler.sync(context)
                    },
                )
                ZineSettingsSwitchRow(
                    title = zineLabel(R.string.zine_set_wait_med, R.string.zine_checkin_wait),
                    desc = zineLabel(R.string.zine_set_wait_med_desc, R.string.zine_checkin_wait_desc),
                    checked = settings.waitForMedication,
                    onCheckedChange = { on ->
                        container.zineStore.updateSettings { it.copy(waitForMedication = on) }
                        ZineScheduler.sync(context)
                    },
                )
                ZineSettingsSwitchRow(
                    title = stringResource(R.string.zine_background_cloud),
                    desc = stringResource(R.string.zine_background_cloud_explained),
                    foldLongDescription = false,
                    checked = settings.allowBackgroundCloud,
                    onCheckedChange = { on ->
                        container.zineStore.updateSettings { it.copy(allowBackgroundCloud = on) }
                        ZineScheduler.sync(context)
                    },
                )
                DashedDivider()
                Text(
                    text = if (settings.waitForMedication) {
                        zineLabel(R.string.zine_set_delivery_time_fallback, R.string.zine_checkin_fallback)
                    } else stringResource(R.string.zine_set_delivery_time),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val deliveryOptions = listOf("21:00", "23:00", ZineSettings.DELIVERY_MONDAY_MORNING)
                val normalizedSelected = if (settings.deliveryTime in deliveryOptions) {
                    settings.deliveryTime
                } else {
                    "21:00"
                }
                SegmentedSwitch(
                    options = deliveryOptions,
                    selected = normalizedSelected,
                    onSelect = { t ->
                        container.zineStore.updateSettings { it.copy(deliveryTime = t) }
                        ZineScheduler.sync(context)
                    },
                    label = { opt ->
                        when (opt) {
                            ZineSettings.DELIVERY_MONDAY_MORNING -> resources.getString(R.string.zine_delivery_mon_morning_short)
                            else -> resources.getString(R.string.zine_delivery_sun_time_short, opt)
                        }
                    },
                )
            }

            // 2. 七日印章样式（四季手账徽章 + 日夜色调）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(SketchShapes.Card)
                    .background(colors.card, SketchShapes.Card)
                    .crayonBorder(SketchShapes.Card, seed = 73)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        modifier = Modifier.guideAnchor(GuideTarget.ZineStamp),
                        text = stringResource(R.string.zine_set_stamp_mode),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    HelpInfoButton(
                        title = stringResource(R.string.zine_set_stamp_mode),
                        message = stringResource(
                            if (settings.seasonOverride == null) R.string.zine_badge_season_auto_hint
                            else R.string.zine_badge_season_locked_hint,
                        ),
                    )
                }
                SegmentedSwitch(
                    options = listOf(ZineStampMode.SEASON, ZineStampMode.MIX),
                    selected = settings.stampMode,
                    onSelect = { m -> container.zineStore.updateSettings { it.copy(stampMode = m) } },
                    label = { mode ->
                        if (mode == ZineStampMode.SEASON) resources.getString(R.string.zine_stamp_mode_season)
                        else resources.getString(R.string.zine_stamp_mode_mix)
                    },
                )

                // 四季手账徽章实时预览网格（自定义图优先，否则矢量蜡笔占位符）
                val seasonItems = listOf(
                    ZineSeasonAnimal.DOG to stringResource(R.string.zine_badge_season_spring),
                    ZineSeasonAnimal.TIGER to stringResource(R.string.zine_badge_season_summer),
                    ZineSeasonAnimal.BEAR to stringResource(R.string.zine_badge_season_autumn),
                    ZineSeasonAnimal.WOLF to stringResource(R.string.zine_badge_season_winter),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    seasonItems.forEach { (animal, label) ->
                        val selected = settings.seasonOverride == animal
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) colors.capsuleSelected else colors.pageBackground)
                                .border(
                                    1.4.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else colors.outline,
                                    RoundedCornerShape(12.dp),
                                )
                                .clickable {
                                    container.zineStore.updateSettings {
                                        it.copy(seasonOverride = if (it.seasonOverride == animal) null else animal)
                                    }
                                }
                                .padding(vertical = 7.dp, horizontal = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            ZineCutoutStamp(
                                animal = animal,
                                tone = settings.stampTone,
                                size = 44.dp,
                                tiltDeg = 0f,
                                customStampFile = container.zineStore.seasonStampFile(settings, animal),
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                DashedDivider()
                Text(
                    text = stringResource(R.string.zine_set_stamp_tone),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                SegmentedSwitch(
                    options = listOf(ZineStampTone.AUTO, ZineStampTone.VINTAGE, ZineStampTone.BRIGHT),
                    selected = settings.stampTone,
                    onSelect = { t -> container.zineStore.updateSettings { it.copy(stampTone = t) } },
                    label = { tone ->
                        when (tone) {
                            ZineStampTone.AUTO -> resources.getString(R.string.zine_tone_auto)
                            ZineStampTone.VINTAGE -> resources.getString(R.string.zine_tone_vintage)
                            ZineStampTone.BRIGHT -> resources.getString(R.string.zine_tone_bright)
                        }
                    },
                )
            }

            // 3. 周报徽章定制工坊（Badge Studio）
            ZineBadgeStudioSection(
                settings = settings,
                mediaConfig = mediaConfig,
            )

            // 4. 封面自动绘制 + 默认分享脱敏 + 折叠高级模型选择
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(ZineCardShape, offsetX = 2.dp, offsetY = 3.dp)
                    .background(colors.card, ZineCardShape)
                    .border(1.dp, colors.outline, ZineCardShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ZineSettingsSwitchRow(
                    modifier = Modifier.guideAnchor(GuideTarget.ZineCover),
                    title = stringResource(R.string.zine_set_autocover),
                    desc = stringResource(R.string.zine_set_autocover_desc),
                    checked = settings.autoCover,
                    onCheckedChange = { on -> container.zineStore.updateSettings { it.copy(autoCover = on) } },
                )
                ZineCoverModelSettings(container.mediaConfigStore, container.mediaApi, storedSettings)
                DashedDivider()
                ZineSettingsSwitchRow(
                    title = stringResource(R.string.zine_set_privacy_default),
                    desc = stringResource(R.string.zine_set_privacy_default_desc),
                    checked = settings.privacyDefault,
                    onCheckedChange = { on -> container.zineStore.updateSettings { it.copy(privacyDefault = on) } },
                )
                DashedDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { advancedOpen = !advancedOpen }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.zine_set_advanced_model),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = selectedModel.ifBlank { stringResource(R.string.zine_model_auto_flash) } +
                            if (advancedOpen) " ▾" else " ›",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AnimatedVisibility(visible = advancedOpen) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        models.forEach { mid ->
                            val selected = selectedModel == mid
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) colors.capsuleSelected else colors.pageBackground)
                                    .border(
                                        1.2.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else colors.outline,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .clickable { container.zineStore.updateSettings { it.copy(modelId = mid) } }
                                    .padding(horizontal = 11.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ModelVendorBadge(
                                    modelId = mid.ifBlank { null },
                                    selected = selected,
                                    size = 20.dp,
                                    iconSize = 13.dp,
                                    fallbackIcon = if (mid.isBlank()) AppIcons.Zap else null,
                                )
                                Text(
                                    text = mid.ifBlank { stringResource(R.string.zine_model_auto_flash) },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = if (mid.isNotBlank()) FontFamily.Monospace else MaterialTheme.typography.bodySmall.fontFamily,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    ),
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = AppIcons.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 立即生成一期按钮
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .zinePressable(
                        shape = ZinePillShape,
                        background = MaterialTheme.colorScheme.primary,
                        borderWidth = 0.dp,
                        onClick = onOpenGenerate,
                    )
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.zine_generate_now),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
internal fun ZineSettingsSwitchRow(
    title: String,
    desc: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    foldLongDescription: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val descStyle = MaterialTheme.typography.labelSmall
    val textMeasurer = rememberTextMeasurer()
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        BoxWithConstraints(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            val foldDesc = foldLongDescription && desc.isNotBlank() &&
                constraints.hasBoundedWidth &&
                constraints.maxWidth > 0 &&
                remember(desc, descStyle, constraints.maxWidth) {
                    textMeasurer.measure(
                        text = desc,
                        style = descStyle,
                        constraints = Constraints(maxWidth = constraints.maxWidth),
                    ).lineCount > 2
                }
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (foldDesc) {
                        HelpInfoButton(title = title, message = desc)
                    }
                }
                if (!foldDesc && desc.isNotBlank()) {
                    Text(
                        text = desc,
                        style = descStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
