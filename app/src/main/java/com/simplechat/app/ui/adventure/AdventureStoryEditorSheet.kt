package com.simplechat.app.ui.adventure

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureCatalog
import com.simplechat.app.adventure.AdventureNpc
import com.simplechat.app.ui.chat.AdventureController
import com.simplechat.app.ui.chat.AdventureHoney
import com.simplechat.app.ui.chat.AdventureInk
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.SheetButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.theme.LocalChatColors

private enum class EditorTab { AI_GEN, MANUAL }

/**
 * 自写 / 一句话 AI 生成脑洞微剧本面板。
 */
@Composable
internal fun AdventureStoryEditorSheet(
    adventure: AdventureController,
    onSaveStory: (AdventureBlueprint) -> Unit,
    onExportTemplate: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalChatColors.current
    var tab by remember { mutableStateOf(EditorTab.AI_GEN) }
    var idea by remember { mutableStateOf("") }
    var generating by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    var title by remember { mutableStateOf("") }
    var genreLabel by remember { mutableStateOf("脑洞") }
    var hook by remember { mutableStateOf("") }
    var background by remember { mutableStateOf("") }
    var goal by remember { mutableStateOf("") }
    var npcLines by remember { mutableStateOf("") }
    var sceneLines by remember { mutableStateOf("") }
    var generatedBlueprint by remember { mutableStateOf<AdventureBlueprint?>(null) }

    CrayonSheet(onDismiss = onDismiss, dismissEnabled = !generating) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.adventure_editor_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            // 双模式切换：一句话生成 vs 手动编写
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EditorTabChip(
                    label = stringResource(R.string.adventure_editor_ai_tab),
                    selected = tab == EditorTab.AI_GEN,
                    onClick = { tab = EditorTab.AI_GEN },
                    modifier = Modifier.weight(1f),
                )
                EditorTabChip(
                    label = stringResource(R.string.adventure_editor_manual_tab),
                    selected = tab == EditorTab.MANUAL,
                    onClick = { tab = EditorTab.MANUAL },
                    modifier = Modifier.weight(1f),
                )
            }

            if (tab == EditorTab.AI_GEN) {
                EditorField(
                    value = idea,
                    onValueChange = { idea = it },
                    placeholder = stringResource(R.string.adventure_editor_idea_hint),
                    minLines = 3,
                    maxLines = 6,
                    enabled = !generating,
                )
                if (generating) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.adventure_editor_generating), style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    if (adventure.actionBlocked) {
                        Text(stringResource(R.string.adventure_ui_wait), color = colors.processText)
                    }
                    Text(
                        text = stringResource(R.string.adventure_editor_generate),
                        modifier = Modifier
                            .fillMaxWidth()
                            .crayonPressable(
                                shape = SketchShapes.Card,
                                background = if (adventure.actionBlocked) colors.fieldBackground else AdventureHoney,
                                enabled = !adventure.actionBlocked,
                                onClick = {
                                    errorText = null
                                    generating = true
                                    adventure.generateBlueprintFromIdea(idea) { bp, err ->
                                        generating = false
                                        if (bp != null) {
                                            generatedBlueprint = bp
                                            title = bp.title
                                            genreLabel = bp.genreLabel
                                            hook = bp.hook
                                            background = bp.background
                                            goal = bp.goal
                                            npcLines = bp.npcs.joinToString("\n") { "${it.name}：${it.role}" }
                                            sceneLines = bp.scenes.joinToString("\n")
                                            tab = EditorTab.MANUAL
                                        } else {
                                            errorText = err
                                        }
                                    }
                                },
                                borderWidth = 1.3.dp,
                            )
                            .padding(vertical = 11.dp),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AdventureInk,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                EditorField(title, { title = it }, stringResource(R.string.adventure_editor_title_hint), singleLine = true)
                EditorField(genreLabel, { genreLabel = it }, stringResource(R.string.adventure_editor_genre_hint), singleLine = true)
                EditorField(hook, { hook = it }, stringResource(R.string.adventure_editor_hook_hint), minLines = 2, maxLines = 3)
                EditorField(background, { background = it }, stringResource(R.string.adventure_editor_bg_hint), minLines = 4, maxLines = 7)
                EditorField(goal, { goal = it }, stringResource(R.string.adventure_sign_goal), singleLine = true)
                EditorField(npcLines, { npcLines = it }, stringResource(R.string.adventure_editor_npc_hint), minLines = 2, maxLines = 4)
                EditorField(sceneLines, { sceneLines = it }, stringResource(R.string.adventure_editor_scenes_hint), minLines = 2, maxLines = 5)
            }

            errorText?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = colors.dangerText)
            }
        }

        Spacer(Modifier.height(10.dp))
        DashedDivider()
        Spacer(Modifier.height(10.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetButton(
                text = stringResource(R.string.adventure_editor_template),
                onClick = onExportTemplate,
                enabled = !generating,
                modifier = Modifier.weight(1f),
            )
            SheetButton(
                text = stringResource(R.string.adventure_editor_save),
                primary = true,
                enabled = !generating && title.isNotBlank() && background.isNotBlank(),
                onClick = {
                    val npcs = npcLines.lineSequence().map(String::trim).filter(String::isNotEmpty).take(3).map { line ->
                        val sep = listOf("：", ":", "-").firstOrNull { line.contains(it) }
                        if (sep != null) AdventureNpc(line.substringBefore(sep).trim(), line.substringAfter(sep).trim())
                        else AdventureNpc(line.take(10), "")
                    }.toList()
                    val scenes = sceneLines.lineSequence().map(String::trim).filter(String::isNotEmpty).take(5).toList()
                    val base = generatedBlueprint
                    val finalBlueprint = AdventureBlueprint(
                        id = base?.id.orEmpty(),
                        genre = AdventureCatalog.matchGenre(genreLabel),
                        genreLabel = genreLabel.trim().ifEmpty { "脑洞" },
                        title = title.trim(),
                        hook = hook.trim().ifEmpty { background.trim().take(60) },
                        background = background.trim(),
                        goal = goal.trim().ifEmpty { "和同行者一起经历这场奇遇并走向结局。" },
                        firstStepExample = base?.firstStepExample.orEmpty(),
                        homeTitle = base?.homeTitle.orEmpty(),
                        ticketFooter = base?.ticketFooter.orEmpty(),
                        npcs = npcs,
                        scenes = scenes,
                        nodes = base?.nodes?.takeIf { it.isNotEmpty() } ?: AdventureBlueprint.defaultDiamondNodes(title.trim()),
                        turns = base?.turns ?: AdventureBlueprint.DEFAULT_TURNS,
                        spineColorHex = base?.spineColorHex ?: 0xFFE9D8C4,
                        builtIn = false,
                        createdAt = System.currentTimeMillis(),
                    ).normalized()
                    onSaveStory(finalBlueprint)
                },
                modifier = Modifier.weight(1.2f),
            )
        }
    }
}

@Composable
private fun EditorTabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        color = if (selected) AdventureInk else MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        modifier = modifier
            .crayonPressable(
                shape = SketchShapes.Small,
                background = if (selected) AdventureHoney else colors.fieldBackground,
                onClick = onClick,
                borderWidth = 1.2.dp,
                shadow = selected,
            )
            .padding(vertical = 8.dp),
    )
}

@Composable
private fun EditorField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = 1,
    enabled: Boolean = true,
) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.fieldBackground, SketchShapes.Small)
            .crayonBorder(SketchShapes.Small, color = colors.outline, width = 1.1.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) {
                        Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = colors.placeholder)
                    }
                    inner()
                }
            },
        )
    }
}
