package com.simplechat.app.zine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import com.simplechat.app.R
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val DEFAULT_COVER_INK = 0xFF692E32.toInt()
private const val CREAM_COLOR = 0xFFFFFAEA.toInt()
private const val BADGE_COLOR = 0xFFB93C2B.toInt()
private const val SHADOW_COLOR = 0x512E1A14
private const val HEADLINE_BOX_COLOR = 0xF5FFFAEA.toInt()
private const val POLAROID_TILT_DEG = 1.3f

@Volatile
private var cachedMagazineFace: Typeface? = null

private fun magazineTypeface(context: Context): Typeface {
    cachedMagazineFace?.let { return it }
    val loaded = runCatching { ResourcesCompat.getFont(context, R.font.lxgw_wenkai_medium) }.getOrNull()
    val bold = Typeface.create(loaded ?: Typeface.SERIF, Typeface.BOLD)
    if (loaded != null) cachedMagazineFace = bold
    return bold
}

internal data class MagazineGeometry(
    val height: Float,
    val topBarTop: Float,
    val topBarBottom: Float,
    val mastheadTop: Float,
    val mastheadBottom: Float,
    val mastheadTextSize: Float,
    val polaroidBandTop: Float,
    val polaroidBandBottom: Float,
    val polaroidPivotY: Float,
    val shadowTop: Float,
    val shadowBottom: Float,
    val frameTop: Float,
    val frameBottom: Float,
    val artTop: Float,
    val artBottom: Float,
    val rotatedFrameTop: Float,
    val rotatedShadowBottom: Float,
    val headlineTop: Float,
    val headlineBottom: Float,
    val dateTop: Float,
    val dateBottom: Float,
)

internal fun computeMagazineGeometry(h: Float): MagazineGeometry {
    val safeH = h.coerceAtLeast(300f)
    val topBarTop = safeH * 0.023f
    val topBarBottom = safeH * 0.081f

    val mastheadTop = safeH * 0.090f
    val mastheadBottom = safeH * 0.236f
    val mastheadTextSize = min((mastheadBottom - mastheadTop) / 1.32f, 195f)

    val polaroidBandTop = safeH * 0.244f
    val polaroidBandBottom = safeH * 0.748f
    val polaroidPivotY = (polaroidBandTop + polaroidBandBottom) * 0.5f

    val rad = Math.toRadians(POLAROID_TILT_DEG.toDouble())
    val sinTilt = sin(rad).toFloat()
    val cosTilt = cos(rad).toFloat()
    val frameRotMargin = 458f * sinTilt
    val shadowRotMargin = 471f * sinTilt

    val frameTop = polaroidBandTop + frameRotMargin
    val shadowBottom = polaroidBandBottom - shadowRotMargin
    val borderTop = (safeH * 0.012f).coerceIn(8f, 20f)
    val borderBottom = (safeH * 0.014f).coerceIn(10f, 23f)
    val shadowOffsetBottom = (safeH * 0.011f).coerceIn(6f, 18f)
    val shadowOffsetTop = (safeH * 0.009f).coerceIn(5f, 15f)

    val frameBottom = shadowBottom - shadowOffsetBottom
    val shadowTop = frameTop + shadowOffsetTop
    val artTop = frameTop + borderTop
    val artBottom = (frameBottom - borderBottom).coerceAtLeast(artTop + 1f)

    val rotatedFrameTop = polaroidPivotY + (frameTop - polaroidPivotY) * cosTilt - frameRotMargin
    val rotatedShadowBottom = polaroidPivotY + (shadowBottom - polaroidPivotY) * cosTilt + shadowRotMargin

    val headlineTop = safeH * 0.763f
    val headlineBottom = safeH * 0.906f
    val dateTop = safeH * 0.921f
    val dateBottom = safeH * 0.975f

    return MagazineGeometry(
        height = safeH,
        topBarTop = topBarTop,
        topBarBottom = topBarBottom,
        mastheadTop = mastheadTop,
        mastheadBottom = mastheadBottom,
        mastheadTextSize = mastheadTextSize,
        polaroidBandTop = polaroidBandTop,
        polaroidBandBottom = polaroidBandBottom,
        polaroidPivotY = polaroidPivotY,
        shadowTop = shadowTop,
        shadowBottom = shadowBottom,
        frameTop = frameTop,
        frameBottom = frameBottom,
        artTop = artTop,
        artBottom = artBottom,
        rotatedFrameTop = rotatedFrameTop,
        rotatedShadowBottom = rotatedShadowBottom,
        headlineTop = headlineTop,
        headlineBottom = headlineBottom,
        dateTop = dateTop,
        dateBottom = dateBottom,
    )
}

internal fun centerCropRect(srcWidth: Int, srcHeight: Int, dstWidth: Float, dstHeight: Float): IntArray {
    if (srcWidth <= 0 || srcHeight <= 0 || dstWidth <= 0f || dstHeight <= 0f) {
        return intArrayOf(0, 0, srcWidth.coerceAtLeast(0), srcHeight.coerceAtLeast(0))
    }
    val scale = min(srcWidth / dstWidth, srcHeight / dstHeight)
    val cropW = (dstWidth * scale).roundToInt().coerceIn(1, srcWidth)
    val cropH = (dstHeight * scale).roundToInt().coerceIn(1, srcHeight)
    val left = ((srcWidth - cropW) / 2).coerceIn(0, srcWidth - cropW)
    val top = ((srcHeight - cropH) / 2).coerceIn(0, srcHeight - cropH)
    return intArrayOf(left, top, left + cropW, top + cropH)
}

private class MagazineDrawScratch {
    val pen = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val scrimPen = Paint(Paint.ANTI_ALIAS_FLAG)
    val mono: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    val srcRect = Rect()
    val dstRect = RectF()
    private var lastScrimH = -1f
    private var scrimShader: RadialGradient? = null
    private val scrimMatrix = Matrix()

    fun mastheadScrim(geometry: MagazineGeometry): RadialGradient {
        if (lastScrimH != geometry.height || scrimShader == null) {
            val scrimBottom = geometry.mastheadBottom + (geometry.polaroidBandTop - geometry.mastheadBottom) * 0.65f
            val cy = (geometry.topBarTop + geometry.mastheadBottom) * 0.52f
            val ry = (scrimBottom - cy).coerceAtLeast(1f)
            val rx = 440f
            val shader = RadialGradient(
                0f,
                0f,
                1f,
                intArrayOf(0xB8FFFAEA.toInt(), 0x78FFFAEA.toInt(), 0x00FFFAEA),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
            scrimMatrix.reset()
            scrimMatrix.setScale(rx, ry)
            scrimMatrix.postTranslate(500f, cy)
            shader.setLocalMatrix(scrimMatrix)
            scrimShader = shader
            lastScrimH = geometry.height
        }
        return scrimShader!!
    }
}

internal fun magazineContentDescription(issueLabel: String, rawTitle: String, badge: String): String {
    val cleanTitle = ZineCompiler.sanitizeDisplayText(rawTitle).replace('\n', ' ').trim()
    return listOf(issueLabel.trim(), cleanTitle, badge.trim())
        .filter { it.isNotEmpty() }
        .joinToString(" ")
}

@Composable
private fun magazineBadge(issue: ZineIssue, isLatest: Boolean): String = when {
    issue.sealed -> stringResource(R.string.zine_badge_unsealed)
    isLatest -> stringResource(R.string.zine_badge_latest)
    else -> ""
}

/** Complete AI-rendered editorial magazine cover with live status badge overlay. */
@Composable
internal fun MagazineFullCover(
    issue: ZineIssue,
    cover: ImageBitmap,
    isLatest: Boolean,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
) {
    val badge = magazineBadge(issue, isLatest)
    val issueLabel = stringResource(R.string.zine_magazine_issue, issue.vol, issue.dateRange)
    val description = remember(issueLabel, issue.title, badge) {
        magazineContentDescription(issueLabel, issue.title, badge)
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val compact = maxWidth < 160.dp
        Image(
            bitmap = cover,
            contentDescription = description,
            contentScale = contentScale,
            modifier = Modifier.fillMaxSize(),
        )
        if (badge.isNotEmpty()) {
            val shape = RoundedCornerShape(if (compact) 5.dp else 7.dp)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (compact) 5.dp else 10.dp)
                    .background(ComposeColor(0xFFB93C2B), shape)
                    .border(if (compact) 0.8.dp else 1.dp, ComposeColor(0xD9FFFAEA), shape)
                    .padding(
                        horizontal = if (compact) 5.dp else 9.dp,
                        vertical = if (compact) 2.dp else 3.5.dp,
                    )
                    .clearAndSetSemantics {},
            ) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = if (compact) 8.5.sp else 11.5.sp,
                        lineHeight = if (compact) 10.sp else 14.sp,
                    ),
                    color = ComposeColor.White,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Legacy decorative-paper renderer: combines downloaded paper with live local artwork, title and dates. */
@Composable
internal fun MagazineLayout(issue: ZineIssue, paper: ImageBitmap, art: ImageBitmap, isLatest: Boolean) {
    val context = LocalContext.current
    val face = remember(context) { magazineTypeface(context) }
    val scratch = remember { MagazineDrawScratch() }
    val badge = magazineBadge(issue, isLatest)
    val title = remember(issue.title) { ZineCompiler.sanitizeDisplayText(issue.title).replace('\n', ' ') }
    val headlineLines = remember(title) { layoutHeadlineLines(title) }
    val volLabel = remember(issue.vol) { String.format(Locale.US, "VOL.%02d", issue.vol) }
    val dates = remember(issue.dateRange) { issue.dateRange.trim() }
    val issueLabel = stringResource(R.string.zine_magazine_issue, issue.vol, issue.dateRange)
    val description = remember(issueLabel, issue.title, badge) {
        magazineContentDescription(issueLabel, issue.title, badge)
    }
    val ink = remember(art) { coverInk(art.asAndroidBitmap()) }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }) {
        drawIntoCanvas {
            drawMagazine(
                canvas = it.nativeCanvas,
                paper = paper.asAndroidBitmap(),
                art = art.asAndroidBitmap(),
                width = size.width,
                height = size.height,
                face = face,
                ink = ink,
                headlineLines = headlineLines,
                volLabel = volLabel,
                volume = issue.vol,
                dates = dates,
                badge = badge,
                scratch = scratch,
            )
        }
    }
}

private fun coverInk(art: Bitmap): Int {
    if (art.isRecycled || art.width <= 0 || art.height <= 0) return DEFAULT_COVER_INK
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && art.config == Bitmap.Config.HARDWARE) {
        return DEFAULT_COVER_INK
    }
    return runCatching {
        val y = art.height / 2
        var red = 0
        var green = 0
        var blue = 0
        for (i in 1..5) {
            val pixel = art.getPixel((art.width * i / 6).coerceIn(0, art.width - 1), y)
            red += Color.red(pixel)
            green += Color.green(pixel)
            blue += Color.blue(pixel)
        }
        when {
            blue > red && blue > green -> 0xFF20365D.toInt()
            green > red && green > blue -> 0xFF184C46.toInt()
            else -> DEFAULT_COVER_INK
        }
    }.getOrDefault(DEFAULT_COVER_INK)
}

private fun drawMagazine(
    canvas: Canvas,
    paper: Bitmap,
    art: Bitmap,
    width: Float,
    height: Float,
    face: Typeface,
    ink: Int,
    headlineLines: List<String>,
    volLabel: String,
    volume: Int,
    dates: String,
    badge: String,
    scratch: MagazineDrawScratch,
) {
    if (width <= 0f || height <= 0f || paper.isRecycled || art.isRecycled) return
    val h = 1000f * height / width
    val geo = computeMagazineGeometry(h)
    val pen = scratch.pen
    val mono = scratch.mono
    val srcRect = scratch.srcRect
    val dstRect = scratch.dstRect

    fun box(left: Float, top: Float, right: Float, bottom: Float, color: Int, radius: Float = 0f) {
        pen.style = Paint.Style.FILL
        pen.color = color
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, pen)
    }

    fun drawBitmapCropped(bitmap: Bitmap, left: Float, top: Float, right: Float, bottom: Float) {
        val crop = centerCropRect(bitmap.width, bitmap.height, right - left, bottom - top)
        srcRect.set(crop[0], crop[1], crop[2], crop[3])
        dstRect.set(left, top, right, bottom)
        pen.style = Paint.Style.FILL
        pen.color = Color.WHITE
        canvas.drawBitmap(bitmap, srcRect, dstRect, pen)
    }

    fun drawCenteredText(
        text: String,
        x: Float,
        boxTop: Float,
        boxBottom: Float,
        size: Float,
        maxWidth: Float,
        font: Typeface,
        color: Int,
        outline: Boolean = false,
        verticalPaddingRatio: Float = 0.08f,
    ) {
        if (text.isEmpty()) return
        pen.typeface = font
        pen.textSize = size
        pen.textAlign = Paint.Align.CENTER
        val measured = pen.measureText(text)
        if (measured > maxWidth && measured > 0f) {
            pen.textSize *= maxWidth / measured
        }
        val boxHeight = (boxBottom - boxTop).coerceAtLeast(1f)
        val availH = boxHeight * (1f - verticalPaddingRatio * 2f)
        var fm = pen.fontMetrics
        val strokeFactor = if (outline) 0.15f else 0f
        val visualH = (fm.descent - fm.ascent) + pen.textSize * strokeFactor
        if (visualH > availH && visualH > 0f) {
            pen.textSize *= availH / visualH
            fm = pen.fontMetrics
        }
        val baseline = (boxTop + boxBottom) * 0.5f - (fm.ascent + fm.descent) * 0.5f
        if (outline) {
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = pen.textSize * 0.15f
            pen.strokeJoin = Paint.Join.ROUND
            pen.strokeCap = Paint.Cap.ROUND
            pen.color = CREAM_COLOR
            canvas.drawText(text, x, baseline, pen)
            pen.style = Paint.Style.FILL
        }
        pen.color = color
        canvas.drawText(text, x, baseline, pen)
    }

    canvas.save()
    canvas.scale(width / 1000f, width / 1000f)

    // 1. Decorative paper (center-cropped to prevent distortion across non-2:3 shelf slots)
    drawBitmapCropped(paper, 0f, 0f, 1000f, h)

    // 2. Soft elliptical cream scrim behind masthead for legibility over busy/dark paper
    scratch.scrimPen.shader = scratch.mastheadScrim(geo)
    val scrimBottom = geo.mastheadBottom + (geo.polaroidBandTop - geo.mastheadBottom) * 0.65f
    val scrimCy = (geo.topBarTop + geo.mastheadBottom) * 0.52f
    val scrimTop = (scrimCy - (scrimBottom - scrimCy)).coerceAtLeast(0f)
    canvas.drawRect(60f, scrimTop, 940f, scrimBottom, scratch.scrimPen)

    // 3. Top bar: VOL pill, optional badge pill, and WEEKLY subtitle
    val topBarH = geo.topBarBottom - geo.topBarTop
    box(37f, geo.topBarTop, 277f, geo.topBarBottom, ink, 10f)
    drawCenteredText(volLabel, 157f, geo.topBarTop, geo.topBarBottom, topBarH * 0.68f, 210f, mono, CREAM_COLOR)
    if (badge.isNotEmpty()) {
        box(765f, geo.topBarTop, 964f, geo.topBarBottom, BADGE_COLOR, 10f)
        drawCenteredText(badge, 865f, geo.topBarTop, geo.topBarBottom, topBarH * 0.72f, 175f, face, Color.WHITE)
    }
    drawCenteredText(
        "W E E K L Y", 514f, geo.topBarTop, geo.topBarBottom,
        topBarH * 0.56f, 405f, mono, ink, outline = true, verticalPaddingRatio = 0.04f,
    )

    // 4. Masthead
    drawCenteredText(
        "手账周刊", 500f, geo.mastheadTop, geo.mastheadBottom,
        geo.mastheadTextSize, 830f, face, ink, outline = true, verticalPaddingRatio = 0.02f,
    )

    // 5. Rotated Polaroid shadow, cream frame, and center-cropped cover artwork
    canvas.save()
    canvas.rotate(if (volume % 2 == 0) POLAROID_TILT_DEG else -POLAROID_TILT_DEG, 500f, geo.polaroidPivotY)
    box(55f, geo.shadowTop, 971f, geo.shadowBottom, SHADOW_COLOR, 10f)
    box(42f, geo.frameTop, 958f, geo.frameBottom, CREAM_COLOR, 9f)
    drawBitmapCropped(art, 59f, geo.artTop, 941f, geo.artBottom)
    canvas.restore()

    // 6. Headline card (unified font size across 1–2 lines, fontMetrics vertical centering)
    if (headlineLines.isNotEmpty()) {
        box(55f, geo.headlineTop, 945f, geo.headlineBottom, HEADLINE_BOX_COLOR, 12f)
        val boxH = geo.headlineBottom - geo.headlineTop
        if (headlineLines.size == 1) {
            drawCenteredText(
                headlineLines[0], 500f, geo.headlineTop, geo.headlineBottom,
                min(boxH * 0.56f, 120f), 845f, face, ink, verticalPaddingRatio = 0.08f,
            )
        } else {
            val availH = boxH * 0.84f
            pen.typeface = face
            pen.textAlign = Paint.Align.CENTER
            pen.style = Paint.Style.FILL
            pen.textSize = boxH * 0.36f
            val maxMeasured = maxOf(pen.measureText(headlineLines[0]), pen.measureText(headlineLines[1]))
            if (maxMeasured > 845f && maxMeasured > 0f) {
                pen.textSize *= 845f / maxMeasured
            }
            var fm = pen.fontMetrics
            var lineH = (fm.descent - fm.ascent).coerceAtLeast(1f)
            var lineGap = lineH * 0.14f
            var blockH = lineH * 2f + lineGap
            if (blockH > availH && blockH > 0f) {
                pen.textSize *= availH / blockH
                fm = pen.fontMetrics
                lineH = (fm.descent - fm.ascent).coerceAtLeast(1f)
                lineGap = lineH * 0.14f
                blockH = lineH * 2f + lineGap
            }
            val blockTop = (geo.headlineTop + geo.headlineBottom - blockH) * 0.5f
            pen.color = ink
            canvas.drawText(headlineLines[0], 500f, blockTop - fm.ascent, pen)
            canvas.drawText(headlineLines[1], 500f, blockTop + lineH + lineGap - fm.ascent, pen)
        }
    }

    // 7. Date pill
    if (dates.isNotEmpty()) {
        val dateH = geo.dateBottom - geo.dateTop
        box(263f, geo.dateTop, 737f, geo.dateBottom, ink, 40f)
        drawCenteredText(dates, 500f, geo.dateTop, geo.dateBottom, dateH * 0.72f, 420f, mono, CREAM_COLOR)
    }

    canvas.restore()
}
