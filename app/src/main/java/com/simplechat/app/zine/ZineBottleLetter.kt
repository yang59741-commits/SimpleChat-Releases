package com.simplechat.app.zine

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.simplechat.app.R
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.ApplyDialogSystemBars
import com.simplechat.app.ui.common.WobblyCircleShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.util.Locale

@Composable
internal fun ZineBottleLetter(
    memory: ZineMemoryItem,
    vol: Int,
    mouthOnScreen: Offset,
    onDismiss: () -> Unit,
    onLocate: (() -> Unit)?,
) {
    val motion = rememberMotionEnabled()
    val open = remember { Animatable(if (motion) 0f else 1f) }
    var closing by remember { mutableStateOf(false) }
    val dismiss by rememberUpdatedState(onDismiss)
    Dialog(
        onDismissRequest = { closing = true },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ApplyDialogSystemBars()
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            // 避免系统的暗幕和缩放与信纸自己的展开动画叠加。
            window?.setDimAmount(0f)
            window?.setWindowAnimations(0)
        }
        LaunchedEffect(closing, motion) {
            val target = if (closing) 0f else 1f
            if (motion) open.animateTo(target, tween(if (closing) 200 else 320)) else open.snapTo(target)
            if (closing) dismiss()
        }
        val shade = if (LocalIsDarkTheme.current) Color(0x560F0B09) else Color(0x40533F2C)
        var bounds by remember { mutableStateOf(Rect.Zero) }
        var toBottle by remember { mutableStateOf(Offset.Zero) }
        Box(
            Modifier.fillMaxSize()
                .drawBehind { drawRect(shade.copy(alpha = shade.alpha * open.value)) }
                .pointerInput(Unit) { detectTapGestures { if (it !in bounds) closing = true } }
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            // 量未变换的外层，避免把信纸飞行中的位置再次算入位移。
            Box(Modifier.widthIn(max = 428.dp).fillMaxWidth().onGloballyPositioned { coords ->
                bounds = coords.boundsInRoot()
                val bottom = coords.localToScreen(Offset(coords.size.width / 2f, coords.size.height.toFloat()))
                if (mouthOnScreen.isSpecified && bottom.isSpecified) toBottle = mouthOnScreen - bottom
            }) {
                BottleStationery(
                    memory = memory,
                    vol = vol,
                    onReturn = { closing = true },
                    onLocate = onLocate?.let { locate -> { if (!closing) locate() } },
                    modifier = Modifier.graphicsLayer {
                        val t = open.value
                        val folded = 1f - t
                        transformOrigin = TransformOrigin(.5f, 1f)
                        translationX = toBottle.x * folded
                        translationY = toBottle.y * folded - 68.dp.toPx() * t * folded
                        scaleX = .05f + .95f * t * t
                        scaleY = .1f + .9f * t
                        rotationZ = -4f * folded
                        alpha = (t * 3f).coerceAtMost(1f)
                    },
                )
            }
        }
    }
}

private object LetterEdge : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val edge = Path().apply { addRect(Rect(Offset.Zero, size).deflate(2.dp.toPx())) }
        Outline.Generic(edge.toCrayonJittered(6.dp.toPx(), 1.8.dp.toPx(), 1f / 17.dp.toPx(), seed = 62))
    }
}

@Composable
private fun BottleStationery(
    memory: ZineMemoryItem,
    vol: Int,
    onReturn: () -> Unit,
    onLocate: (() -> Unit)?,
    modifier: Modifier,
) {
    val dark = LocalIsDarkTheme.current
    val paperColor = if (dark) Color(0xFF3B3027) else Color(0xFFFFF8E7)
    val blue = if (dark) Color(0xFFACD3E3) else Color(0xFF365F72)
    val titleUnderline = MaterialTheme.colorScheme.primary.copy(alpha = if (dark) 79f / 255f else 128f / 255f)
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.fillMaxWidth().padding(top = 12.dp)
                .hardShadow(LetterEdge).clip(LetterEdge).paper(paperColor)
                .padding(start = 21.dp, end = 21.dp, top = 23.dp, bottom = 12.dp),
        ) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Canvas(Modifier.size(16.dp, 12.dp)) {
                                val stroke = 1.3.dp.toPx()
                                drawRoundRect(blue, cornerRadius = CornerRadius(2.dp.toPx()), style = Stroke(stroke))
                                val flap = Offset(center.x, size.height * .58f)
                                drawLine(blue, Offset(0f, stroke), flap, stroke)
                                drawLine(blue, Offset(size.width, stroke), flap, stroke)
                            }
                            Text(stringResource(R.string.zr_bottle_letter), color = blue, style = MaterialTheme.typography.labelLarge)
                        }
                        val titleLayout = remember { mutableStateOf<TextLayoutResult?>(null) }
                        Text(
                            memory.topic.ifBlank { stringResource(R.string.zr_snapshot) },
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            onTextLayout = { titleLayout.value = it },
                            modifier = Modifier.semantics { heading() }.drawBehind {
                                val line = titleLayout.value ?: return@drawBehind
                                val y = line.getLineBottom(0) - 4.dp.toPx()
                                drawLine(
                                    titleUnderline,
                                    Offset(line.getLineLeft(0), y), Offset(line.getLineRight(0), y - 1.dp.toPx()),
                                    5.dp.toPx(), StrokeCap.Round,
                                )
                            },
                        )
                    }
                    PawPostmark(vol, dark)
                }
                val ruling = remember { mutableStateOf<TextLayoutResult?>(null) }
                Text(
                    memory.content,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
                    ),
                    onTextLayout = { ruling.value = it },
                    modifier = Modifier.fillMaxWidth().drawBehind {
                        // 随实际换行和字体缩放画横线，避免长信下半段逐行错位。
                        val lines = ruling.value ?: return@drawBehind
                        repeat(lines.lineCount) { i ->
                            val y = lines.getLineBottom(i) - .5.dp.toPx()
                            drawLine(blue.copy(alpha = .17f), Offset(0f, y), Offset(size.width, y), .7.dp.toPx())
                        }
                    },
                )
            }
            FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                LetterAction(stringResource(R.string.zr_bottle_return), MaterialTheme.colorScheme.onSurfaceVariant, link = false, onClick = onReturn)
                if (onLocate != null) LetterAction(stringResource(R.string.zr_locate), LocalChatColors.current.sayText, link = true, onClick = onLocate)
            }
        }
        LetterTape(dark)
    }
}

@Composable
private fun LetterAction(label: String, ink: Color, link: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).drawBehind {
            if (link) {
                val y = size.height - 8.dp.toPx()
                val stroke = Path().apply { moveTo(0f, y); lineTo(size.width, y - 1.dp.toPx()) }
                crayonStroke(stroke, 1.8.dp.toPx(), ink.copy(alpha = .75f), seed = 19)
            }
        }.padding(horizontal = 3.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!link) Icon(AppIcons.ChevronLeft, null, Modifier.size(16.dp), tint = ink)
        Text(
            label, modifier = Modifier.weight(1f, fill = false), color = ink,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (link) FontWeight.Bold else FontWeight.Normal,
        )
        if (link) Icon(AppIcons.ExternalLink, null, Modifier.size(15.dp), tint = ink)
    }
}

@Composable
private fun PawPostmark(vol: Int, dark: Boolean) {
    val ink = if (dark) Color(0xFFEEA175) else Color(0xFFB85C3C)
    Column(
        Modifier.size(54.dp).rotate(12f).clearAndSetSemantics {}
            .crayonBorder(WobblyCircleShape, ink, width = 1.25.dp, seed = 43, wobble = .5f)
            .padding(4.dp).border(.8.dp, ink, WobblyCircleShape),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(painterResource(if (dark) R.drawable.stamp_alie_paw_bright else R.drawable.stamp_alie_paw), null, Modifier.size(25.dp), colorFilter = ColorFilter.tint(ink))
        val stampSize = with(LocalDensity.current) { 9.dp.toSp() }
        Text(
            String.format(Locale.US, "VOL.%02d", vol),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = stampSize, lineHeight = stampSize),
            color = ink, fontWeight = FontWeight.Bold, maxLines = 1,
        )
    }
}

@Composable
private fun LetterTape(dark: Boolean) {
    Canvas(Modifier.size(94.dp, 24.dp).rotate(-4f)) {
        val w = size.width
        val h = size.height
        val edge = Path().apply {
            moveTo(0f, 0f)
            lineTo(w, 0f)
            for (i in 1..8) lineTo(w - (i % 2) * 2.dp.toPx(), h * i / 8)
            for (i in 8 downTo 0) lineTo((i % 2) * 2.dp.toPx(), h * i / 8)
            close()
        }
        drawPath(edge, if (dark) Color(0xC995704C) else Color(0xD9F0CE90))
        for (i in 1..21) {
            val x = w * i / 22
            drawLine(Color(0x28FFF4C7), Offset(x, 0f), Offset(x + 2.dp.toPx(), h), 1.dp.toPx())
        }
    }
}
