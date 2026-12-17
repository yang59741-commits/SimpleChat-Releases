package com.simplechat.app.zine

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.common.CapsuleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.LoadedImage
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

@Composable
internal fun MonthlyMagazineActions(
    issues: List<ZineIssue>,
    latestIssueId: String? = null,
) {
    val ready = issues.filter { it.magazineCoverFile != null && (it.magazineCoverIsFull || it.coverFile != null) }
    val missing = issues.filter { it.magazineCoverFile == null && it.checkInCover() != null }
    if (ready.isEmpty() && missing.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (ready.isNotEmpty()) MagazineViewer(ready, latestIssueId)
        if (missing.isNotEmpty()) MagazineBackfill(missing)
    }
}

@Composable
private fun MagazineViewer(ready: List<ZineIssue>, latestIssueId: String?) {
    var open by rememberSaveable { mutableStateOf(false) }
    CapsuleButton(text = stringResource(R.string.zine_magazine_preview), onClick = { open = true })
    if (!open || ready.isEmpty()) return
    val app = LocalContext.current.applicationContext as App
    val container = app.container
    val monetwlEnabled by remember(container) {
        container.mediaConfigStore.flow.map { it.monetwlCover != null }.catch { emit(false) }
    }.collectAsStateWithLifecycle(initialValue = false)
    val covers = container.zineGenerator.magazineCovers
    val drawing by covers.drawing.collectAsStateWithLifecycle(initialValue = emptySet())
    var confirmRedrawId by rememberSaveable { mutableStateOf<String?>(null) }

    JournalDialog(onDismissRequest = { open = false }) {
        val pager = rememberPagerState(pageCount = { ready.size })
        BoxWithConstraints(
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val aspect = 2f / 3f
            val pagerModifier = if (maxHeight.value.isFinite() && maxHeight < maxWidth / aspect) {
                Modifier.height(maxHeight).aspectRatio(aspect, matchHeightConstraintsFirst = true)
            } else {
                Modifier.fillMaxWidth().aspectRatio(aspect)
            }
            HorizontalPager(
                state = pager,
                modifier = pagerModifier,
                pageSpacing = 12.dp,
                key = { index -> ready.getOrNull(index)?.id ?: index },
            ) { page ->
                val issue = ready.getOrNull(page) ?: return@HorizontalPager
                val paper = rememberZineImageState(issue.magazineCoverFile, maxEdge = 1500)
                val needOriginal = !issue.magazineCoverIsFull || paper is LoadedImage.Missing
                val art = rememberZineImageState(if (needOriginal) issue.coverFile else null, maxEdge = 1100)
                val original = art.bitmapOrNull
                val decoration = paper.bitmapOrNull
                val pageDrawing = issue.id in drawing
                Box(Modifier.fillMaxSize().clip(ZineSmallCardShape), contentAlignment = Alignment.Center) {
                    when {
                        decoration != null && issue.magazineCoverIsFull -> MagazineFullCover(
                            issue = issue,
                            cover = decoration,
                            isLatest = issue.id == latestIssueId,
                        )
                        original != null && decoration != null -> MagazineLayout(
                            issue = issue,
                            paper = decoration,
                            art = original,
                            isLatest = issue.id == latestIssueId,
                        )
                        paper is LoadedImage.Missing && original != null -> Image(
                            bitmap = original,
                            contentDescription = ZineCompiler.sanitizeDisplayText(issue.title),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        paper is LoadedImage.Missing && art is LoadedImage.Missing ->
                            Text(stringResource(R.string.media_err_image_unloaded))
                        !issue.magazineCoverIsFull && art is LoadedImage.Missing ->
                            Text(stringResource(R.string.media_err_image_unloaded))
                        else -> CircularProgressIndicator()
                    }
                    if (pageDrawing) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(44.dp)
                                .background(Color(0xB8221A15), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.2.dp,
                                color = Color(0xFFFFF8EC),
                            )
                        }
                    }
                }
            }
        }
        val total = ready.size.coerceAtLeast(1)
        val pageIndex = pager.currentPage.coerceIn(0, total - 1)
        val currentIssue = ready.getOrNull(pageIndex)
        val redrawTarget = currentIssue?.takeIf { monetwlEnabled && it.checkInCover() != null }
        val isRedrawing = currentIssue?.id in drawing
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                stringResource(R.string.zine_magazine_pager, pageIndex + 1, total),
                style = MaterialTheme.typography.labelMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (redrawTarget != null) {
                    JournalDialogAction(
                        text = stringResource(R.string.zine_magazine_redraw),
                        enabled = !isRedrawing,
                        onClick = { confirmRedrawId = redrawTarget.id },
                    )
                }
                JournalDialogAction(stringResource(R.string.action_close), onClick = { open = false })
            }
        }
    }

    val target = ready.firstOrNull { it.id == confirmRedrawId && it.checkInCover() != null }
    if (target != null && monetwlEnabled) {
        val redrawn = stringResource(R.string.zine_magazine_redrawn)
        val failed = stringResource(R.string.zine_magazine_failed)
        JournalDialog(onDismissRequest = { confirmRedrawId = null }) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.zine_magazine_redraw), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.zine_magazine_issue, target.vol, target.dateRange))
                Text(stringResource(R.string.zine_magazine_redraw_notice), style = MaterialTheme.typography.bodySmall)
                val sourceReady = magazineSourceReady(target)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    JournalDialogAction(stringResource(R.string.action_cancel), onClick = { confirmRedrawId = null })
                    JournalDialogAction(
                        text = stringResource(R.string.zine_magazine_redraw_confirm),
                        primary = true,
                        enabled = sourceReady && target.id !in drawing,
                        onClick = {
                            if (confirmRedrawId != target.id || !sourceReady || target.id in drawing) return@JournalDialogAction
                            confirmRedrawId = null
                            covers.redraw(target.id, confirmedSource = target.checkInCover()) { outcome ->
                                when (outcome) {
                                    MagazineDrawResult.Attached ->
                                        Toast.makeText(app, redrawn, Toast.LENGTH_SHORT).show()
                                    MagazineDrawResult.Skipped -> Unit
                                    is MagazineDrawResult.Failed ->
                                        Toast.makeText(app, outcome.message ?: failed, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MagazineBackfill(missing: List<ZineIssue>) {
    val app = LocalContext.current.applicationContext as App
    val container = app.container
    val enabled by remember(container) {
        container.mediaConfigStore.flow.map { it.monetwlCover != null }.catch { emit(false) }
    }.collectAsStateWithLifecycle(initialValue = false)
    if (!enabled) return

    val covers = container.zineGenerator.magazineCovers
    val drawing by covers.drawing.collectAsStateWithLifecycle(initialValue = emptySet())
    val running = missing.count { it.id in drawing }
    var open by remember(running) { mutableStateOf(false) }
    CapsuleButton(
        text = if (running > 0) stringResource(R.string.zine_magazine_busy, running)
            else stringResource(R.string.zine_magazine_add, missing.size),
        enabled = running == 0,
        onClick = { open = true },
    )
    if (!open) return
    var selectedId by remember { mutableStateOf<String?>(null) }
    val selected = missing.firstOrNull { it.id == selectedId }
    val done = stringResource(R.string.zine_magazine_done)
    val failed = stringResource(R.string.zine_magazine_failed)
    JournalDialog(onDismissRequest = { open = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.zine_magazine_choose), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.zine_magazine_notice), style = MaterialTheme.typography.bodySmall)
            Column(Modifier.selectableGroup()) {
                for (issue in missing) {
                    val checked = selectedId == issue.id
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(checked, role = Role.RadioButton) { selectedId = issue.id },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(checked, onClick = null)
                        Text(stringResource(R.string.zine_magazine_issue, issue.vol, issue.dateRange), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            val sourceReady = magazineSourceReady(selected)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                JournalDialogAction(stringResource(R.string.action_cancel), onClick = { open = false })
                JournalDialogAction(
                    text = stringResource(R.string.zine_magazine_confirm),
                    primary = true, enabled = sourceReady,
                    onClick = {
                        if (open && sourceReady && selected != null && selectedId == selected.id) {
                            open = false
                            covers.drawMissing(selected.id, confirmedSource = selected.checkInCover()) { result ->
                                when (result) {
                                    MagazineDrawResult.Attached ->
                                        Toast.makeText(app, done, Toast.LENGTH_SHORT).show()
                                    MagazineDrawResult.Skipped -> Unit
                                    is MagazineDrawResult.Failed ->
                                        Toast.makeText(app, result.message ?: failed, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun magazineSourceReady(issue: ZineIssue?): Boolean {
    val source = issue?.checkInCover() ?: return false
    if (issue.magazineSource() != null) return true

    Text(stringResource(R.string.zine_magazine_confirm_artwork), style = MaterialTheme.typography.bodyMedium)
    val image = rememberZineImageState(source, maxEdge = 480)
    Box(Modifier.fillMaxWidth().height(144.dp), contentAlignment = Alignment.Center) {
        when (image) {
            is LoadedImage.Ready -> Image(
                bitmap = image.bitmap,
                contentDescription = stringResource(R.string.zine_magazine_issue, issue.vol, issue.dateRange),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            LoadedImage.Loading -> CircularProgressIndicator(Modifier.size(24.dp))
            LoadedImage.Missing -> Text(stringResource(R.string.media_err_image_unloaded))
        }
    }
    return image is LoadedImage.Ready
}
