package com.simplechat.app.zine

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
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
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme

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
                .padding(start = 12.dp, end = 2.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                    .size(48.dp)
                    .clickable(role = Role.Button, onClick = onDismiss),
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
    val resources = LocalResources.current
    val container = remember(context) { (context.applicationContext as App).container }
    val progress by container.zineGenerator.progress.collectAsStateWithLifecycle()
    var lastWeek by rememberSaveable { mutableStateOf(initialLastWeek) }
    val state by container.zineStore.flow.collectAsStateWithLifecycle()
    val anchor = java.time.LocalDate.now().minusWeeks(if (lastWeek) 1L else 0L)
    val weekId = remember(anchor) { ZineCompiler.weekWindow(anchor).id }
    val selected = state.issues.firstOrNull { it.id == weekId }
    val finalized = rememberIssueFinalized(selected)
    val openId = if (progress.stage == ZineGenStage.DONE) progress.resultIssueId else weekId.takeIf { finalized }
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

            if (!finalized && progress.stage == ZineGenStage.ERROR && progress.errorMessage != null) {
                Text(
                    text = progress.errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.dangerText,
                )
            }

            // 操作按钮
            if (!progress.isRunning && progress.stage != ZineGenStage.DONE) {
                SegmentedSwitch(
                    options = listOf(false, true), selected = lastWeek, onSelect = { lastWeek = it },
                    label = { resources.getString(if (it) R.string.zine_bind_previous else R.string.zine_bind_current) },
                )
                if (finalized) {
                    Text(
                        text = stringResource(R.string.zine_issue_finalized),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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
                openId != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zinePressable(
                                shape = ZinePillShape,
                                background = MaterialTheme.colorScheme.primary,
                                borderWidth = 0.dp,
                                onClick = {
                                    container.zineGenerator.resetProgress()
                                    onOpenIssue(openId)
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
                                onClick = {
                                    if (selected?.isFinalized() == true) onOpenIssue(weekId) else onRequestGenerate(anchor)
                                },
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
