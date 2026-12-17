package com.simplechat.app.zine

import android.net.Uri
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.simplechat.app.balance.ImageUsageEntry
import com.simplechat.app.data.AttachmentImport
import com.simplechat.app.data.userMessage
import com.simplechat.app.media.ImageOptions
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withContext
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.TourReplayButton
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.HelpInfoButton
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * 聊天页顶部的轻量周刊拆封信封横幅（对应 demo 的 `.zine-envelope-banner`）。
 * 仅在存在「待拆封」最新一期周刊且未被收起时展示，绝不打断正文阅读。
 */
@Composable
fun ZineArrivalBanner(
    issue: ZineIssue,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val zinePage = if (isDark) Color(0xFF2B241E) else Color(0xFFFFFCF4)
    val tape = if (isDark) Color(0xDE544335) else Color(0xDCF2E0BD)
    val privateCheckIns = LocalMedicationPrivacy.current
    val thumb = rememberZineImageBitmap(if (privateCheckIns) issue.checkInCover() else issue.coverFile, maxEdge = 240)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .hardShadow(ZineCardShape, offsetX = 2.dp, offsetY = 3.dp)
                .clip(ZineCardShape)
                .background(Brush.linearGradient(listOf(zinePage, colors.capsuleSelected)), ZineCardShape)
                .border(1.dp, colors.outline, ZineCardShape)
                .clickable(onClick = onOpen)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(50.dp)
                    .rotate(-3f)
                    .hardShadow(RoundedCornerShape(8.dp), offsetX = 2.dp, offsetY = 2.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.card)
                    .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (thumb != null) {
                    Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    ZineCutoutStamp(
                        animal = ZineSeasonAnimal.fromId(issue.seasonAnimal),
                        tone = ZineStampTone.AUTO,
                        size = 34.dp,
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.zine_banner_kicker, issue.vol),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
                    color = colors.sayText,
                )
                Text(
                    text = ZineCompiler.sanitizeDisplayText(if (privateCheckIns) issue.title.checkInText() else issue.title),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.zine_banner_sub, issue.dateRange),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }

            Box(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_banner_open),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }

            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        // 右上角手账胶带
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = (-26).dp, y = (-3).dp)
                .width(42.dp)
                .height(12.dp)
                .rotate(7f)
                .background(tape)
                .border(0.8.dp, colors.outline),
        )
    }
}

/**
 * 视图 4：导出长图留念工坊（对应 demo `renderPoster()`）。
 */
@Composable
fun ZinePosterScreen(
    issueId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as App).container }
    val zineState by container.zineStore.flow.collectAsStateWithLifecycle()
    val issue = zineState.issues.firstOrNull { it.id == issueId } ?: run {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val brandArgb = MaterialTheme.colorScheme.primary.toArgb()
    val profile = rememberAssistantProfile()
    val scope = rememberCoroutineScope()

    var options by rememberSaveable(issue.id, zineState.settings.privacyDefault) {
        mutableStateOf(ZinePosterOptions(privacyMode = zineState.settings.privacyDefault))
    }
    // Compose may still draw a previous hardware frame. Let Android reclaim its bitmap after the last reference is gone.
    val privateCheckIns = LocalMedicationPrivacy.current
    var previewBitmap by remember(issue.id, options.privacyMode, privateCheckIns) { mutableStateOf<Bitmap?>(null) }
    var rendering by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveMessage by remember { mutableStateOf<String?>(null) }

    suspend fun render(selected: ZinePosterOptions, scale: Float): Bitmap =
        ZinePosterRenderer.renderBitmap(
            context = context,
            sourceIssue = issue,
            settings = zineState.settings,
            options = selected,
            isSystemDark = isDark,
            brandArgb = brandArgb,
            assistantName = profile.name,
            zineStore = container.zineStore,
            rewardStore = container.rewardStore,
            medicationStore = container.medicationStore,
            scale = scale,
            privateCheckIns = privateCheckIns,
        )

    LaunchedEffect(issue, zineState.settings, options, isDark, brandArgb, profile.name, privateCheckIns) {
        rendering = true
        try {
            previewBitmap = render(options, 0.7f)
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (_: Exception) { saveMessage = context.getString(R.string.zine_poster_save_failed) }
        finally { rendering = false }
    }

    fun savePoster(selected: ZinePosterOptions, share: Boolean = false) {
        saving = true
        saveMessage = null
        scope.launch {
            try {
                val bitmap = render(selected, 2f)
                try {
                    if (share) {
                        val uri = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val dir = java.io.File(context.cacheDir, "zine-posters").apply { mkdirs() }
                            val file = java.io.File.createTempFile("journal-", ".png", dir)
                            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                            androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                        }
                        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(android.content.Intent.EXTRA_STREAM, uri)
                            clipData = android.content.ClipData.newRawUri("poster", uri)
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(android.content.Intent.createChooser(intent, context.getString(R.string.zr_share)))
                    } else {
                        val name = ZinePosterRenderer.saveToGallery(context, bitmap, issue).getOrThrow()
                        saveMessage = context.getString(R.string.zine_poster_saved, name)
                    }
                } finally {
                    bitmap.recycle()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                saveMessage = context.getString(R.string.zine_poster_save_failed)
            } finally {
                saving = false
            }
        }
    }

    var pendingExport by rememberSaveable { mutableStateOf<ZinePosterOptions?>(null) }
    val galleryPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val selected = pendingExport
        pendingExport = null
        if (granted && selected != null) savePoster(selected)
        else if (!granted) saveMessage = context.getString(R.string.zine_gallery_permission_needed)
    }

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
                    text = stringResource(R.string.zine_poster_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.zine_poster_sub, issue.vol),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 实时长图预览框
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.fieldBackground, ZineCardShape)
                    .border(1.dp, colors.outline, ZineCardShape)
                    .padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .clip(RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val bmp = previewBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = if (options.privacyMode || privateCheckIns) stringResource(R.string.zine_tab_title) else issue.title,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(240.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        }
                    }
                }
                Text(
                    text = if (rendering) stringResource(R.string.zine_poster_rendering)
                    else stringResource(R.string.zr_preview),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 选项卡：纸面底色 + 4 模块开关 + 分享脱敏模式
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(ZineCardShape, offsetX = 2.dp, offsetY = 3.dp)
                    .background(colors.card, ZineCardShape)
                    .border(1.dp, colors.outline, ZineCardShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_poster_paper_label),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                SegmentedSwitch(
                    options = listOf(ZinePosterPaper.FOLLOW, ZinePosterPaper.DAY, ZinePosterPaper.NIGHT),
                    selected = options.paper,
                    onSelect = { options = options.copy(paper = it) },
                    label = { paper ->
                        when (paper) {
                            ZinePosterPaper.FOLLOW -> context.getString(R.string.zine_paper_follow)
                            ZinePosterPaper.DAY -> context.getString(R.string.zine_paper_day)
                            ZinePosterPaper.NIGHT -> context.getString(R.string.zine_paper_night)
                        }
                    },
                )

                DashedDivider()
                Text(
                    text = stringResource(R.string.zine_poster_sections_label),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!options.privacyMode) PosterSectionCard(
                            icon = AppIcons.Image,
                            title = stringResource(R.string.zine_sec_cover),
                            sub = stringResource(R.string.zine_sec_cover_sub),
                            checked = options.showCover,
                            onClick = { options = options.copy(showCover = !options.showCover) },
                            modifier = Modifier.weight(1f),
                        )
                        PosterSectionCard(
                            icon = AppIcons.Check,
                            title = stringResource(R.string.zine_sec_stamps),
                            sub = stringResource(R.string.zine_sec_stamps_sub),
                            checked = options.showStamps,
                            onClick = { options = options.copy(showStamps = !options.showStamps) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (!options.privacyMode) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PosterSectionCard(
                            icon = AppIcons.Brain,
                            title = stringResource(R.string.zine_sec_memories),
                            sub = stringResource(R.string.zine_sec_memories_sub),
                            checked = options.showMemories,
                            onClick = { options = options.copy(showMemories = !options.showMemories) },
                            modifier = Modifier.weight(1f),
                        )
                        PosterSectionCard(
                            icon = AppIcons.Mic,
                            title = stringResource(R.string.zine_sec_voice),
                            sub = stringResource(R.string.zine_sec_voice_sub),
                            checked = options.showVoice,
                            onClick = { options = options.copy(showVoice = !options.showVoice) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                DashedDivider()
                SettingsSwitchRow(
                    title = stringResource(R.string.zine_privacy_title),
                    desc = stringResource(R.string.zine_privacy_desc),
                    checked = options.privacyMode,
                    onCheckedChange = { options = options.copy(privacyMode = it) },
                )
            }

            saveMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            com.simplechat.app.ui.common.SheetButton(text = stringResource(R.string.zr_share), enabled = !saving, onClick = { savePoster(options, share = true) })

            // 保存 2x 高清长图到相册
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .zinePressable(
                        shape = ZinePillShape,
                        background = MaterialTheme.colorScheme.primary,
                        borderWidth = 0.dp,
                        enabled = !saving && pendingExport == null,
                        onClick = {
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                            ) {
                                pendingExport = options
                                galleryPermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            } else savePoster(options)
                        },
                    )
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Download,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(if (saving) R.string.zine_poster_saving else R.string.zine_poster_save_btn),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun PosterSectionCard(
    icon: ImageVector,
    title: String,
    sub: String,
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(13.dp))
            .background(if (checked) colors.capsuleSelected else colors.pageBackground)
            .border(
                1.4.dp,
                if (checked) MaterialTheme.colorScheme.primary else colors.outline,
                RoundedCornerShape(13.dp),
            )
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .background(
                        if (checked) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else colors.fieldBackground,
                        RoundedCornerShape(9.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .background(if (checked) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
                    .border(1.4.dp, if (checked) MaterialTheme.colorScheme.primary else colors.outline, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        imageVector = AppIcons.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = if (checked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 7.dp),
        )
        Text(
            text = sub,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 视图 5：周刊 4 步装订进度页（对应 demo `renderGenerate()`）。
 */
@Composable
fun ZineGenerateScreen(
    onBack: () -> Unit,
    onOpenIssue: (String) -> Unit,
    onRequestGenerate: (java.time.LocalDate) -> Unit,
    initialLastWeek: Boolean = false,
) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as App).container }
    val progress by container.zineGenerator.progress.collectAsStateWithLifecycle()
    var lastWeek by rememberSaveable { mutableStateOf(initialLastWeek) }
    val colors = LocalChatColors.current

    BackHandler { onBack() }

    val steps = listOf(
        ZineGenStage.COLLECT to (stringResource(R.string.zine_gen_step1_title) to stringResource(R.string.zine_gen_step1_desc)),
        ZineGenStage.SUMMARIZE to (stringResource(R.string.zine_gen_step2_title) to stringResource(R.string.zine_gen_step2_desc)),
        ZineGenStage.COVER to (stringResource(R.string.zine_gen_step3_title) to stringResource(R.string.zine_gen_step3_desc)),
        ZineGenStage.BIND to (stringResource(R.string.zine_gen_step4_title) to stringResource(R.string.zine_gen_step4_desc)),
    )

    val stageOrder = listOf(
        ZineGenStage.IDLE,
        ZineGenStage.COLLECT,
        ZineGenStage.SUMMARIZE,
        ZineGenStage.COVER,
        ZineGenStage.BIND,
        ZineGenStage.DONE,
    )
    val currentRank = stageOrder.indexOf(progress.stage).coerceAtLeast(0)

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
                    text = stringResource(R.string.zine_gen_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.zine_gen_sub),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 4 步进度卡
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(ZineCardShape, offsetX = 2.dp, offsetY = 3.dp)
                    .background(colors.card, ZineCardShape)
                    .border(1.dp, colors.outline, ZineCardShape)
                    .padding(14.dp),
            ) {
                steps.forEachIndexed { idx, (stage, pair) ->
                    val stepRank = stageOrder.indexOf(stage)
                    val done = currentRank > stepRank || progress.stage == ZineGenStage.DONE
                    val active = progress.stage == stage
                    if (idx > 0) DashedDivider(Modifier.padding(vertical = 8.dp))
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .background(
                                    when {
                                        done -> Color(0xFFE9EFDD)
                                        active -> colors.capsuleSelected
                                        else -> colors.fieldBackground
                                    },
                                    CircleShape,
                                )
                                .border(
                                    1.4.dp,
                                    when {
                                        done -> Color(0xFF3B642B)
                                        active -> MaterialTheme.colorScheme.primary
                                        else -> colors.outline
                                    },
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (done) "✓" else "${idx + 1}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = when {
                                    done -> Color(0xFF3B642B)
                                    active -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pair.first,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = if (active && progress.detail.isNotBlank()) progress.detail else pair.second,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }

                // 模型成本小条
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .background(colors.fieldBackground, RoundedCornerShape(10.dp))
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.zine_gen_cost_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = progress.usedModelLabel.ifBlank { stringResource(R.string.zine_model_auto_flash) },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            // 封面绘制排线预览框
            if (progress.stage == ZineGenStage.COVER) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .clip(ZineInnerCardShape)
                        .border(1.dp, colors.outline, ZineInnerCardShape),
                ) {
                    CoverHatchOverlay(label = stringResource(R.string.zine_gen_step3_desc))
                }
            }

            if (progress.stage == ZineGenStage.ERROR && progress.errorMessage != null) {
                Text(
                    text = progress.errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                )
            }

            // 操作按钮
            if (!progress.isRunning && progress.stage != ZineGenStage.DONE) {
                SegmentedSwitch(
                    options = listOf(false, true), selected = lastWeek, onSelect = { lastWeek = it },
                    label = { context.getString(if (it) R.string.zine_bind_previous else R.string.zine_bind_current) },
                )
            }
            when {
                progress.isRunning -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.zine_gen_running),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                progress.stage == ZineGenStage.DONE && progress.resultIssueId != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zinePressable(
                                shape = ZinePillShape,
                                background = MaterialTheme.colorScheme.primary,
                                borderWidth = 0.dp,
                                onClick = {
                                    val id = progress.resultIssueId!!
                                    container.zineGenerator.resetProgress()
                                    onOpenIssue(id)
                                },
                            )
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.zine_gen_open_result),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zinePressable(
                                shape = ZinePillShape,
                                background = MaterialTheme.colorScheme.primary,
                                borderWidth = 0.dp,
                                onClick = { onRequestGenerate(java.time.LocalDate.now().minusWeeks(if (lastWeek) 1L else 0L)) },
                            )
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.zine_gen_start_btn),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 视图 6：周刊与印章设置页（严格对齐 demo `renderSettings()`）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZineSettingsScreen(
    onBack: () -> Unit,
    onOpenGenerate: () -> Unit,
    onOpenSample: () -> Unit,
) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as App).container }
    val zineState by container.zineStore.flow.collectAsStateWithLifecycle()
    val storedSettings by container.settingsStore.flow.collectAsStateWithLifecycle(initialValue = null)
    val settings = zineState.settings
    val colors = LocalChatColors.current
    val scope = rememberCoroutineScope()

    var replay by rememberSaveable { mutableStateOf(false) }
    PageGuide(TourChapter.ZINE, ready = storedSettings != null, replay = replay) { replay = false }
    var advancedOpen by remember { mutableStateOf(false) }
    val safeMediaFlow = remember(container) { container.mediaConfigStore.flow.catch { emit(MediaConfig()) } }
    val mediaConfig by safeMediaFlow.collectAsStateWithLifecycle(initialValue = null)
    val clipboard = LocalClipboardManager.current

    var guideOpen by rememberSaveable { mutableStateOf(true) }

    val savedPrompt = settings.customBadgePrompt.ifBlank { ZineBadgePrompts.DEFAULT_STYLE_PROMPT }
    var promptDraft by rememberSaveable { mutableStateOf(savedPrompt) }
    LaunchedEffect(savedPrompt) {
        promptDraft = savedPrompt
    }

    var pendingUploadSlot by remember { mutableStateOf<ZineBadgeSlot?>(null) }
    var referenceUri by remember { mutableStateOf<Uri?>(null) }
    var referencePreview by remember(referenceUri) { mutableStateOf<ImageBitmap?>(null) }
    var generatingSlot by remember { mutableStateOf<ZineBadgeSlot?>(null) }
    var studioNotice by remember { mutableStateOf<String?>(null) }
    var studioError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(referenceUri) {
        val uri = referenceUri
        if (uri == null) {
            referencePreview = null
        } else {
            referencePreview = withContext(Dispatchers.IO) {
                runCatching {
                    AttachmentImport.decodeImage(context, uri, maxSide = 256).asImageBitmap()
                }.getOrNull()
            }
        }
    }

    fun slotLabel(slot: ZineBadgeSlot): String = context.getString(badgeSlotTitleRes(slot))

    val badgeUploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val slot = pendingUploadSlot
        pendingUploadSlot = null
        if (uri != null && slot != null) {
            scope.launch {
                studioError = null
                val res = container.zineStore.importBadge(context, slot, uri)
                res.fold(
                    onSuccess = {
                        studioNotice = context.getString(R.string.zine_badge_uploaded, slotLabel(slot))
                    },
                    onFailure = {
                        studioError = context.getString(R.string.zine_badge_upload_failed, slotLabel(slot))
                    },
                )
            }
        }
    }

    val referencePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            referenceUri = uri
            studioError = null
        }
    }

    fun generateBadgeForSlot(slot: ZineBadgeSlot) {
        if (generatingSlot != null) return
        val cfg = mediaConfig
        if (cfg == null || !cfg.hasImageApiKey) {
            studioNotice = null
            studioError = context.getString(R.string.zine_badge_need_key_toast)
            return
        }
        val activePrompt = promptDraft.trim().ifBlank { ZineBadgePrompts.DEFAULT_STYLE_PROMPT }
        val refUriSnapshot = referenceUri
        generatingSlot = slot
        studioNotice = null
        studioError = null
        scope.launch {
            try {
                val refAttachment = if (refUriSnapshot != null) {
                    AttachmentImport.image(context, refUriSnapshot).getOrThrow()
                } else {
                    null
                }
                val fullPrompt = ZineBadgePrompts.buildGenerationPrompt(
                    baseStylePrompt = activePrompt,
                    slot = slot,
                    hasReference = refAttachment != null,
                )
                val generated = container.mediaApi.generateImage(
                    config = cfg,
                    prompt = fullPrompt,
                    reference = refAttachment,
                )
                runCatching {
                    val refCount = if (refAttachment != null) 1 else 0
                    val costFen = ImageOptions.estimatedCostFen(
                        referenceCount = refCount,
                        options = ImageOptions(),
                        model = ImageOptions.pricingModel(cfg),
                        output = generated,
                    )
                    container.tokenLedgerStore.appendImage(
                        ImageUsageEntry(
                            id = "zine-badge-${UUID.randomUUID()}",
                            model = cfg.imageModel,
                            source = "zine",
                            referenceCount = refCount,
                            estimatedCostFen = costFen,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
                container.zineStore.saveBadgeFromAttachment(context, slot, generated).getOrThrow()
                studioNotice = context.getString(R.string.zine_badge_generated, slotLabel(slot))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                studioError = context.getString(R.string.zine_badge_generate_failed, slotLabel(slot), e.userMessage())
            } finally {
                generatingSlot = null
            }
        }
    }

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
                SettingsSwitchRow(
                    modifier = Modifier.guideAnchor(GuideTarget.ZineSchedule),
                    title = stringResource(R.string.zine_set_autobind),
                    desc = stringResource(R.string.zine_set_autobind_desc),
                    checked = settings.autoBind,
                    onCheckedChange = { on ->
                        container.zineStore.updateSettings { it.copy(autoBind = on) }
                        ZineScheduler.sync(context)
                    },
                )
                SettingsSwitchRow(
                    title = zineLabel(R.string.zine_set_wait_med, R.string.zine_checkin_wait),
                    desc = zineLabel(R.string.zine_set_wait_med_desc, R.string.zine_checkin_wait_desc),
                    checked = settings.waitForMedication,
                    onCheckedChange = { on ->
                        container.zineStore.updateSettings { it.copy(waitForMedication = on) }
                        ZineScheduler.sync(context)
                    },
                )
                SettingsSwitchRow(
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
                            ZineSettings.DELIVERY_MONDAY_MORNING -> context.getString(R.string.zine_delivery_mon_morning_short)
                            else -> context.getString(R.string.zine_delivery_sun_time_short, opt)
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
                        if (mode == ZineStampMode.SEASON) context.getString(R.string.zine_stamp_mode_season)
                        else context.getString(R.string.zine_stamp_mode_mix)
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
                            ZineStampTone.AUTO -> context.getString(R.string.zine_tone_auto)
                            ZineStampTone.VINTAGE -> context.getString(R.string.zine_tone_vintage)
                            ZineStampTone.BRIGHT -> context.getString(R.string.zine_tone_bright)
                        }
                    },
                )
            }

            // 3. 周报徽章定制工坊（Badge Studio）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .hardShadow(SketchShapes.Card)
                    .background(colors.card, SketchShapes.Card)
                    .crayonBorder(SketchShapes.Card, seed = 79)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = AppIcons.Sparkles,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.zine_badge_studio_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    text = stringResource(R.string.zine_badge_studio_sub),
                    style = MaterialTheme.typography.labelSmall.copy(lineHeight = 17.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // 3A. 周报徽章制作提示词卡片
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.pageBackground, RoundedCornerShape(13.dp))
                        .border(1.3.dp, colors.outline, RoundedCornerShape(13.dp))
                        .padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = AppIcons.Palette,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = stringResource(R.string.zine_badge_prompt_card_title),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        text = stringResource(R.string.zine_badge_prompt_card_desc),
                        style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    // 构图建议折叠条
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.fieldBackground)
                            .clickable { guideOpen = !guideOpen }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.zine_badge_prompt_guide_title),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = if (guideOpen) "▾" else "›",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        AnimatedVisibility(visible = guideOpen) {
                            Text(
                                text = stringResource(R.string.zine_badge_prompt_guide_body),
                                style = MaterialTheme.typography.labelSmall.copy(lineHeight = 17.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    // 可自由编辑的徽章画风提示词输入框
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.fieldBackground, SketchShapes.Small)
                            .border(1.2.dp, colors.outline, SketchShapes.Small)
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                    ) {
                        BasicTextField(
                            value = promptDraft,
                            onValueChange = { if (it.length <= 800) promptDraft = it },
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 18.sp,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                            decorationBox = { inner ->
                                if (promptDraft.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.zine_badge_prompt_placeholder),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.placeholder,
                                    )
                                }
                                inner()
                            },
                        )
                    }

                    val isPromptModified = promptDraft.trim() != savedPrompt.trim()
                    val canResetPrompt = settings.customBadgePrompt.isNotBlank() ||
                        promptDraft.trim() != ZineBadgePrompts.DEFAULT_STYLE_PROMPT

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BadgeMiniActionPill(
                            icon = AppIcons.Copy,
                            label = stringResource(R.string.zine_badge_prompt_copy),
                            primary = false,
                            onClick = {
                                val textToCopy = promptDraft.trim().ifBlank { ZineBadgePrompts.DEFAULT_STYLE_PROMPT }
                                clipboard.setText(AnnotatedString(textToCopy))
                                studioError = null
                                studioNotice = context.getString(R.string.zine_badge_prompt_copied)
                            },
                        )
                        BadgeMiniActionPill(
                            icon = AppIcons.Check,
                            label = stringResource(R.string.zine_badge_prompt_save),
                            primary = isPromptModified,
                            enabled = isPromptModified,
                            onClick = {
                                container.zineStore.updateCustomBadgePrompt(promptDraft)
                                studioError = null
                                studioNotice = context.getString(R.string.zine_badge_prompt_saved)
                            },
                        )
                        if (canResetPrompt) {
                            BadgeMiniActionPill(
                                icon = AppIcons.Refresh,
                                label = stringResource(R.string.zine_badge_prompt_reset),
                                primary = false,
                                onClick = {
                                    container.zineStore.resetCustomBadgePrompt()
                                    promptDraft = ZineBadgePrompts.DEFAULT_STYLE_PROMPT
                                    studioError = null
                                    studioNotice = context.getString(R.string.zine_badge_prompt_reset_done)
                                },
                            )
                        }
                    }
                }

                // 3B. 用户自己的生图模型状态提示（绝不内置密钥）
                val hasImageKey = mediaConfig?.hasImageApiKey == true
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (hasImageKey) colors.capsuleSelected else colors.fieldBackground,
                            RoundedCornerShape(11.dp),
                        )
                        .border(
                            1.1.dp,
                            if (hasImageKey) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else colors.outline,
                            RoundedCornerShape(11.dp),
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(
                        imageVector = if (hasImageKey) AppIcons.Check else AppIcons.Key,
                        contentDescription = null,
                        tint = if (hasImageKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(15.dp),
                    )
                    Text(
                        text = if (hasImageKey) {
                            stringResource(R.string.zine_badge_model_ready, mediaConfig?.imageModel.orEmpty())
                        } else {
                            stringResource(R.string.zine_badge_model_missing)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp),
                        color = if (hasImageKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }

                // 3C. 可选参考图（0 或 1 张，用于 AI 一键绘制）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.pageBackground, RoundedCornerShape(12.dp))
                        .border(1.2.dp, colors.outline, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(colors.fieldBackground)
                            .border(1.dp, colors.outline, RoundedCornerShape(9.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val preview = referencePreview
                        if (preview != null) {
                            Image(
                                bitmap = preview,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = AppIcons.Image,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.zine_badge_ref_title),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(
                                if (referenceUri != null) R.string.zine_badge_ref_selected
                                else R.string.zine_badge_ref_empty,
                            ),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        BadgeMiniActionPill(
                            icon = AppIcons.Upload,
                            label = stringResource(R.string.zine_badge_ref_pick),
                            primary = false,
                            onClick = {
                                referencePicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                        )
                        if (referenceUri != null) {
                            BadgeMiniActionPill(
                                icon = AppIcons.Close,
                                label = stringResource(R.string.zine_badge_ref_clear),
                                primary = false,
                                onClick = { referenceUri = null },
                            )
                        }
                    }
                }

                // 状态 / 错误反馈提示
                studioNotice?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                studioError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.danger,
                    )
                }

                DashedDivider()

                // 3D. 5 个徽章槽位（满勤主徽章 + 4 个季节徽章）
                Text(
                    text = stringResource(R.string.zine_badge_slots_title),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )

                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    ZineBadgeSlot.entries.forEach { slot ->
                        val customFile = container.zineStore.badgeFile(slot, settings)?.takeIf { it.isFile }
                        val isGeneratingThis = generatingSlot == slot
                        val anyGenerating = generatingSlot != null
                        BadgeStudioSlotRow(
                            slot = slot,
                            title = stringResource(badgeSlotTitleRes(slot)),
                            hint = stringResource(badgeSlotHintRes(slot)),
                            tone = settings.stampTone,
                            customFile = customFile,
                            isGenerating = isGeneratingThis,
                            actionsEnabled = !anyGenerating,
                            onUpload = {
                                pendingUploadSlot = slot
                                badgeUploadPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            onGenerate = { generateBadgeForSlot(slot) },
                            onRestore = {
                                container.zineStore.resetBadge(slot)
                                studioError = null
                                studioNotice = context.getString(R.string.zine_badge_restored, slotLabel(slot))
                            },
                        )
                    }
                }
            }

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
                SettingsSwitchRow(
                    modifier = Modifier.guideAnchor(GuideTarget.ZineCover),
                    title = stringResource(R.string.zine_set_autocover),
                    desc = stringResource(R.string.zine_set_autocover_desc),
                    checked = settings.autoCover,
                    onCheckedChange = { on -> container.zineStore.updateSettings { it.copy(autoCover = on) } },
                )
                ZineCoverModelSettings(container.mediaConfigStore, container.mediaApi, storedSettings)
                DashedDivider()
                SettingsSwitchRow(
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
                        text = settings.modelId.ifBlank { stringResource(R.string.zine_model_auto_flash) } +
                            if (advancedOpen) " ▾" else " ›",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AnimatedVisibility(visible = advancedOpen) {
                    val models = remember(storedSettings, settings.modelId) {
                        val s = storedSettings ?: return@remember emptyList<String>()
                        val kind = runCatching { ProviderKind.valueOf(s.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
                        val picked = s.activeProfile
                            ?.pickerModels(alwaysIncludeId = settings.modelId.ifBlank { s.modelId })
                            ?.takeIf { it.isNotEmpty() }
                            ?: ModelCatalog.knownModels(kind)
                        buildList {
                            add("")
                            picked.forEach { add(it.id) }
                            val current = settings.modelId.trim()
                            if (current.isNotEmpty()) add(current)
                        }.distinct()
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        models.forEach { mid ->
                            val selected = settings.modelId == mid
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
private fun SettingsSwitchRow(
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

private fun badgeSlotTitleRes(slot: ZineBadgeSlot): Int = when (slot) {
    ZineBadgeSlot.ATTENDANCE -> R.string.zine_badge_slot_attendance
    ZineBadgeSlot.SPRING -> R.string.zine_badge_season_spring
    ZineBadgeSlot.SUMMER -> R.string.zine_badge_season_summer
    ZineBadgeSlot.AUTUMN -> R.string.zine_badge_season_autumn
    ZineBadgeSlot.WINTER -> R.string.zine_badge_season_winter
}

private fun badgeSlotHintRes(slot: ZineBadgeSlot): Int = when (slot) {
    ZineBadgeSlot.ATTENDANCE -> R.string.zine_badge_slot_attendance_hint
    ZineBadgeSlot.SPRING -> R.string.zine_badge_season_spring_hint
    ZineBadgeSlot.SUMMER -> R.string.zine_badge_season_summer_hint
    ZineBadgeSlot.AUTUMN -> R.string.zine_badge_season_autumn_hint
    ZineBadgeSlot.WINTER -> R.string.zine_badge_season_winter_hint
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BadgeStudioSlotRow(
    slot: ZineBadgeSlot,
    title: String,
    hint: String,
    tone: ZineStampTone,
    customFile: java.io.File?,
    isGenerating: Boolean,
    actionsEnabled: Boolean,
    onUpload: () -> Unit,
    onGenerate: () -> Unit,
    onRestore: () -> Unit,
) {
    val colors = LocalChatColors.current
    val hasCustom = customFile != null

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.pageBackground, RoundedCornerShape(13.dp))
            .border(1.2.dp, colors.outline, RoundedCornerShape(13.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        ZineBadgePreview(
            slot = slot,
            tone = tone,
            customFile = customFile,
            size = 56.dp,
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    modifier = Modifier
                        .background(
                            if (hasCustom) colors.capsuleSelected else colors.fieldBackground,
                            RoundedCornerShape(999.dp),
                        )
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (hasCustom) R.string.zine_badge_status_custom
                            else R.string.zine_badge_status_placeholder,
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                        color = if (hasCustom) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 15.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                BadgeMiniActionPill(
                    icon = AppIcons.Upload,
                    label = stringResource(R.string.zine_badge_action_upload),
                    primary = false,
                    enabled = actionsEnabled,
                    onClick = onUpload,
                )
                BadgeMiniActionPill(
                    icon = AppIcons.Sparkles,
                    label = stringResource(
                        if (isGenerating) R.string.zine_badge_action_generating
                        else R.string.zine_badge_action_generate,
                    ),
                    primary = true,
                    loading = isGenerating,
                    enabled = actionsEnabled,
                    onClick = onGenerate,
                )
                if (hasCustom) {
                    BadgeMiniActionPill(
                        icon = AppIcons.Refresh,
                        label = stringResource(R.string.zine_badge_action_restore),
                        primary = false,
                        enabled = actionsEnabled,
                        onClick = onRestore,
                    )
                }
            }
        }
    }
}

@Composable
private fun BadgeMiniActionPill(
    icon: ImageVector,
    label: String,
    primary: Boolean,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val bg = when {
        primary && enabled -> MaterialTheme.colorScheme.primary
        primary -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        else -> colors.fieldBackground
    }
    val fg = when {
        primary -> MaterialTheme.colorScheme.onPrimary
        enabled -> MaterialTheme.colorScheme.onSurface
        else -> colors.placeholder
    }
    Box(
        modifier = Modifier
            .crayonPressable(
                shape = SketchShapes.Pill,
                background = bg,
                borderWidth = if (primary) 0.dp else 1.1.dp,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.6.dp,
                    color = fg,
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(12.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 11.sp,
                    fontWeight = if (primary) FontWeight.Bold else FontWeight.Medium,
                ),
                color = fg,
                maxLines = 1,
            )
        }
    }
}
