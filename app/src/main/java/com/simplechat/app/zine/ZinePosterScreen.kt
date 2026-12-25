package com.simplechat.app.zine

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.launch

/**
 * 视图 4：导出长图留念工坊（对应 demo `renderPoster()`）。
 */
@Composable
fun ZinePosterScreen(
    issueId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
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
        catch (_: Exception) { saveMessage = resources.getString(R.string.zine_poster_save_failed) }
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
                        context.startActivity(android.content.Intent.createChooser(intent, resources.getString(R.string.zr_share)))
                    } else {
                        val name = ZinePosterRenderer.saveToGallery(context, bitmap, issue).getOrThrow()
                        saveMessage = resources.getString(R.string.zine_poster_saved, name)
                    }
                } finally {
                    bitmap.recycle()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                saveMessage = resources.getString(R.string.zine_poster_save_failed)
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
        else if (!granted) saveMessage = resources.getString(R.string.zine_gallery_permission_needed)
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
                            ZinePosterPaper.FOLLOW -> resources.getString(R.string.zine_paper_follow)
                            ZinePosterPaper.DAY -> resources.getString(R.string.zine_paper_day)
                            ZinePosterPaper.NIGHT -> resources.getString(R.string.zine_paper_night)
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
                ZineSettingsSwitchRow(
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
