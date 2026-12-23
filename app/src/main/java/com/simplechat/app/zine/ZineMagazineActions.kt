package com.simplechat.app.zine

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.LoadedImage
import com.simplechat.app.ui.common.SoftLineWidth
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

@Composable
internal fun MonthlyMagazineActions(issues: List<ZineIssue>) {
    val missing = issues.filter { issue ->
        issue.magazineCoverFile == null && issue.checkInCover() != null &&
            !rememberIssueFinalized(issue)
    }
    if (missing.isNotEmpty()) MagazineBackfill(missing)
}

@Composable
internal fun MagazineRedrawDialog(issue: ZineIssue, onDismiss: () -> Unit) {
    val source = issue.checkInCover() ?: return
    if (issue.magazineCoverFile == null || rememberIssueFinalized(issue)) return
    val app = LocalContext.current.applicationContext as App
    val covers = app.container.zineGenerator.magazineCovers
    val drawing by covers.drawing.collectAsStateWithLifecycle(initialValue = emptySet())
    val redrawn = stringResource(R.string.zine_magazine_redrawn)
    val failed = stringResource(R.string.zine_magazine_failed)
    JournalDialog(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.zine_magazine_redraw), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.zine_magazine_issue, issue.vol, issue.dateRange))
            Text(stringResource(R.string.zine_magazine_redraw_notice, stringResource(R.string.zine_cover_privacy)), style = MaterialTheme.typography.bodySmall)
            val sourceReady = magazineSourceReady(issue)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                JournalDialogAction(stringResource(R.string.action_cancel), onClick = onDismiss)
                JournalDialogAction(
                    text = stringResource(R.string.zine_magazine_redraw_confirm),
                    primary = true,
                    enabled = sourceReady && issue.id !in drawing,
                    onClick = {
                        if (!sourceReady || issue.id in drawing || issue.isFinalized()) return@JournalDialogAction
                        onDismiss()
                        covers.redraw(issue.id, confirmedSource = source) { outcome ->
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

@Composable
private fun MagazineBrushButton(label: String, drawing: Boolean, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    Box(
        Modifier.size(42.dp).clip(CircleShape)
            .semantics { contentDescription = label }
            .clickable(enabled = !drawing, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(29.dp)
                .hardShadow(CircleShape, offsetX = 1.dp, offsetY = 1.5.dp)
                .background(colors.card, CircleShape)
                .crayonBorder(CircleShape, colors.softLine, width = SoftLineWidth, wobble = 0.35f),
            contentAlignment = Alignment.Center,
        ) {
            if (drawing) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 1.8.dp)
            } else {
                MagazineBrushMark()
            }
        }
    }
}

@Composable
private fun MagazineBrushMark() {
    val paint = Color(0xFFED8935)
    val ink = Color(0xFF493728)
    val outline = Stroke(1.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val handle = remember { Path().apply {
        moveTo(8.2f, 12.6f)
        lineTo(18.1f, 2.9f)
        cubicTo(19.9f, 1.1f, 22.6f, 3.5f, 21f, 5.4f)
        lineTo(12.1f, 16f)
        close()
    } }
    val bristles = remember { Path().apply {
        moveTo(8.2f, 12.6f)
        cubicTo(3.4f, 12.6f, 6.5f, 17f, 2.5f, 19.3f)
        quadraticTo(9.5f, 21f, 12.1f, 16f)
        close()
    } }
    val streak = remember { Path().apply {
        moveTo(3f, 19.4f)
        cubicTo(10f, 24f, 13f, 16f, 19f, 19.3f)
    } }
    Canvas(Modifier.size(22.dp)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            drawPath(streak, paint, style = Stroke(2f, cap = StrokeCap.Round))
            drawPath(handle, Color(0xFFE8AE66))
            drawPath(handle, ink, style = outline)
            drawLine(Color(0xFFFFEBD1), Offset(9.5f, 12.1f), Offset(12.4f, 14.7f), 2f)
            drawLine(ink, Offset(10.1f, 10.8f), Offset(13.7f, 14.1f), 1.3f)
            drawPath(bristles, paint)
            drawPath(bristles, ink, style = outline)
            drawLine(Color(0xFFFFEBD1), Offset(7.2f, 15.2f), Offset(6.7f, 16.8f), 1.1f, StrokeCap.Round)
        }
    }
}

@Composable
private fun MagazineBackfill(missing: List<ZineIssue>) {
    val app = LocalContext.current.applicationContext as App
    val container = app.container
    val enabled by remember(container) {
        container.mediaConfigStore.flow.map { it.hasMagazineCoverChannel }.catch { emit(false) }
    }.collectAsStateWithLifecycle(initialValue = false)
    if (!enabled) return

    val covers = container.zineGenerator.magazineCovers
    val drawing by covers.drawing.collectAsStateWithLifecycle(initialValue = emptySet())
    val running = missing.count { it.id in drawing }
    var open by remember(running) { mutableStateOf(false) }
    MagazineBrushButton(
        label = if (running > 0) stringResource(R.string.zine_magazine_busy, running)
            else stringResource(R.string.zine_magazine_add, missing.size),
        drawing = running > 0,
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
            Text(stringResource(R.string.zine_magazine_notice, stringResource(R.string.zine_cover_privacy)), style = MaterialTheme.typography.bodySmall)
            val colors = LocalChatColors.current
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (issue in missing) {
                    val checked = selectedId == issue.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(ZineSmallCardShape)
                            .background(if (checked) colors.capsuleSelected else colors.pageBackground, ZineSmallCardShape)
                            .border(
                                width = if (checked) 1.2.dp else 1.dp,
                                color = if (checked) MaterialTheme.colorScheme.primary else colors.outline,
                                shape = ZineSmallCardShape,
                            )
                            .selectable(checked, role = Role.RadioButton) { selectedId = issue.id }
                            .padding(horizontal = 11.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.zine_magazine_issue, issue.vol, issue.dateRange),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = if (checked) FontWeight.Bold else FontWeight.Normal,
                            ),
                            color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (checked) {
                            Icon(
                                imageVector = AppIcons.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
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
                        if (open && sourceReady && selected != null && selectedId == selected.id && !selected.isFinalized()) {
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
