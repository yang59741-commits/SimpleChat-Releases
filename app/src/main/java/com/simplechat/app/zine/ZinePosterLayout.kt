package com.simplechat.app.zine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.simplechat.app.R
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.medication.RewardStore
import com.simplechat.app.zine.ZinePosterRenderer.outputScale
import com.simplechat.app.zine.ZinePosterRenderer.redactedIssue
import com.simplechat.app.zine.ZinePosterRenderer.resolveImageFile
import com.simplechat.app.zine.ZinePosterRenderer.stampSectionHeight
import java.io.File
import kotlin.math.ceil
import kotlin.math.max

// One export owns its measurements, paints and image handles. Decode photos only while drawing them.
internal class ZinePosterLayout(
    val context: Context,
    sourceIssue: ZineIssue,
    val settings: ZineSettings,
    val options: ZinePosterOptions,
    isSystemDark: Boolean,
    brandArgb: Int,
    assistantName: String,
    val zineStore: ZineStore,
    rewardStore: RewardStore,
    medicationStore: MedicationStore,
    scale: Float,
    privateCheckIns: Boolean,
) {
    data class Palette(
        val bg: Int,
        val card: Int,
        val field: Int,
        val ink: Int,
        val sub: Int,
        val line: Int,
        val crayon: Int,
        val hard: Int,
        val tape1: Int,
        val tape2: Int,
        val memBg: Int,
        val memInk: Int,
        val gold: Int,
        val brand: Int,
        val barColors: IntArray,
        val grainColor: Int,
        val isDark: Boolean,
    )

    private fun palette(dark: Boolean, brandArgb: Int): Palette = if (!dark) {
        Palette(
            bg = 0xFFFBF6EC.toInt(),
            card = 0xFFFFFDF8.toInt(),
            field = 0xFFF3EAD8.toInt(),
            ink = 0xFF3A2E2A.toInt(),
            sub = 0xFF705D50.toInt(),
            line = 0xFFE6DAC4.toInt(),
            crayon = 0xFF3A2E2A.toInt(),
            hard = 0x243A2E2A,
            tape1 = 0xDCF2E0BD.toInt(),
            tape2 = 0xD2D6EAF3.toInt(),
            memBg = 0xFFECE3F5.toInt(),
            memInk = 0xFF7D62A6.toInt(),
            gold = 0xFFD9942A.toInt(),
            brand = brandArgb,
            barColors = intArrayOf(0xFFE07A4F.toInt(), 0xFF4F87B0.toInt(), 0xFF6B9150.toInt(), 0xFF7D62A6.toInt()),
            grainColor = 0x118C7355,
            isDark = false,
        )
    } else {
        Palette(
            bg = 0xFF1F1A16.toInt(),
            card = 0xFF29221D.toInt(),
            field = 0xFF322A24.toInt(),
            ink = 0xFFEDE3D3.toInt(),
            sub = 0xFFB2A294.toInt(),
            line = 0xFF4A3F35.toInt(),
            crayon = 0xFFCBBBA5.toInt(),
            hard = 0x6B000000,
            tape1 = 0xE0544335.toInt(),
            tape2 = 0xD0364D5C.toInt(),
            memBg = 0xFF3A3142.toInt(),
            memInk = 0xFFC1ACE3.toInt(),
            gold = 0xFFF0B85B.toInt(),
            brand = brandArgb,
            barColors = intArrayOf(0xFFEE915F.toInt(), 0xFF7FB0D3.toInt(), 0xFF92B878.toInt(), 0xFFA68FCB.toInt()),
            grainColor = 0x10EDE3D3,
            isDark = true,
        )
    }

    val hideProofs = privateCheckIns || medicationStore.read().privacyEnabled
    val issue = if (options.privacyMode) {
        redactedIssue(
            sourceIssue, context.getString(R.string.zine_tab_title),
            context.getString(R.string.zine_public_poster_note), context.resources.configuration.locales[0],
        )
    } else {
        val visible = if (hideProofs) sourceIssue.checkInCopy(zineStore.read().clippedPolaroids) else sourceIssue
        ZineCompiler.sanitizeIssueStickers(visible)
    }
    val signature = if (options.privacyMode) {
        context.getString(R.string.app_name)
    } else {
        assistantName.trim().ifBlank { context.getString(R.string.assistant_default_name) }
    }
    private val dark = when (options.paper) {
        ZinePosterPaper.DAY -> false
        ZinePosterPaper.NIGHT -> true
        ZinePosterPaper.FOLLOW -> isSystemDark
    }
    val pal = palette(dark, brandArgb)
    val kai = runCatching { ResourcesCompat.getFont(context, R.font.lxgw_wenkai_regular) }.getOrNull()
        ?: Typeface.SERIF
    val kaiBold = Typeface.create(kai, Typeface.BOLD)
    val mono = Typeface.MONOSPACE
    val monoBold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    val logicalW = 720f
    val pad = 34f
    val cw = logicalW - pad * 2f

    // Resolve file handles lazily without decoding pixels before allocating the output bitmap
    val bright = ZineStamps.isBrightTone(settings.stampTone, dark)
    val coverFile = if (options.showCover && !options.privacyMode) {
        issue.coverFile?.let { resolveImageFile(it, zineStore, rewardStore, medicationStore, !hideProofs) }
    } else null
    private val polaroidFiles = if (options.showStamps) {
        issue.polaroids.take(2).map { p ->
            p.imageFile?.let { resolveImageFile(it, zineStore, rewardStore, medicationStore, !hideProofs) }
        }
    } else emptyList()

    // Measure dynamic heights
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = kaiBold; textSize = 31f }
    val titleLines = wrapText(titlePaint, issue.title, cw - 44f)
    val epPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = kai; textSize = 20f }
    val epLines = wrapText(epPaint, issue.epigraph, cw - 68f)

    val coverH = if (options.showCover && !options.privacyMode) {
        138f + 372f + titleLines.size * 42f + epLines.size * 29f + 132f
    } else {
        132f + titleLines.size * 42f + epLines.size * 29f + 116f
    }

    private val hasPolaroids = polaroidFiles.any { it != null && hasDecodableBounds(it) }
    val stampsH = if (options.showStamps) {
        stampSectionHeight(hasPolaroids)
    } else 0f

    val memPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = kai; textSize = 18.5f }
    val displayedMemories = issue.memories.take(6)
    val memWrapped = displayedMemories.map { wrapText(memPaint, it.content, cw - 76f) }
    val topicsMemH = if (options.showMemories && (issue.topics.isNotEmpty() || displayedMemories.isNotEmpty())) {
        val tPart = if (issue.topics.isNotEmpty()) 58f + issue.topics.size * 52f + 16f else 18f
        val mPart = if (displayedMemories.isNotEmpty()) {
            54f + memWrapped.sumOf { (48 + it.size * 26 + 12) }.toFloat()
        } else 0f
        tPart + mPart + 18f
    } else 0f

    val voicePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = kai; textSize = 18.5f }
    val voiceWrapped = issue.voiceClips.take(3).map { wrapText(voicePaint, "“${it.quote}”", cw - 80f) }
    val voiceH = if (options.showVoice && issue.voiceClips.isNotEmpty()) {
        66f + voiceWrapped.sumOf { 84 + it.size * 27 + 14 }.toFloat() + 14f
    } else 0f

    val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = kai; textSize = 19.5f }
    val letterLines = buildList {
        if (issue.letter.action.isNotBlank()) addAll(wrapText(letterPaint, issue.letter.action, cw - 56f))
        issue.letter.paragraphs.forEach { p -> addAll(wrapText(letterPaint, p, cw - 56f)) }
    }
    val letterH = 128f + letterLines.size * 30f + 86f

    val totalLogicalH = 44f + coverH + 24f +
        (if (stampsH > 0f) stampsH + 24f else 0f) +
        (if (topicsMemH > 0f) topicsMemH + 24f else 0f) +
        (if (voiceH > 0f) voiceH + 24f else 0f) +
        letterH + 104f

    val renderScale = outputScale(totalLogicalH, scale)
    val bmpW = ceil(logicalW * renderScale).toInt().coerceAtLeast(1)
    val bmpH = ceil(totalLogicalH * renderScale).toInt().coerceAtMost(12_000)

    fun drawStamps(canvas: Canvas, pText: Paint, y: Float) {
        drawPaperCard(canvas, pad, y, cw, stampsH, 20f, pal.card, pal.line, pal.hard)
        var sy = y + 24f
        drawSectionHeader(canvas, pad + 22f, sy, context.getString(if (options.privacyMode || hideProofs) R.string.zp_week_habit else R.string.zp_week_med), pal, kaiBold)
        sy += 38f

        val stripX = pad + 22f
        val stripW = cw - 44f
        val stripRect = RectF(stripX, sy, stripX + stripW, sy + 132f)
        canvas.drawRoundRect(stripRect, 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.bg })
        canvas.drawRoundRect(
            stripRect, 14f, 14f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; color = pal.line; strokeWidth = 1.4f
                pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f)
            },
        )

        val issueSeason = ZineSeasonAnimal.fromId(issue.seasonAnimal)
        val neededAnimals = buildSet {
            issue.days.take(7).forEachIndexed { idx, d ->
                if (d.done) add(ZineStamps.pickAnimal(settings.stampMode, issueSeason, idx, settings.seasonOverride))
            }
        }
        val stampBitmaps = mutableMapOf<ZineSeasonAnimal, Bitmap?>()
        val cellW = stripW / 7f
        try {
            neededAnimals.forEach { animal ->
                stampBitmaps[animal] = if (options.privacyMode) null else ZineStamps.decodeFileBitmap(zineStore.seasonStampFile(settings, animal))
            }
            issue.days.take(7).forEachIndexed { idx, d ->
                val cx = stripX + cellW * idx + cellW / 2f
                pText.textAlign = Paint.Align.CENTER
                pText.color = pal.sub
                pText.typeface = kai
                pText.textSize = 14f
                canvas.drawText(d.wd, cx, sy + 24f, pText)
                if (d.done) {
                    val animal = ZineStamps.pickAnimal(settings.stampMode, issueSeason, idx, settings.seasonOverride)
                    ZineStamps.drawCutoutStampOnCanvas(
                        canvas = canvas,
                        bitmap = stampBitmaps[animal],
                        cx = cx,
                        cy = sy + 64f,
                        radius = 24f,
                        rotDeg = ZineStamps.dayTilt(idx),
                        milestone = d.milestone,
                        goldColor = pal.gold,
                        fallbackAnimal = animal,
                        bright = bright,
                    )
                    pText.color = pal.sub
                    pText.typeface = mono
                    pText.textSize = 11.5f
                    val subTxt = if (options.privacyMode) context.getString(R.string.zp_done) else d.time.ifBlank { "✓" }
                    canvas.drawText(subTxt, cx, sy + 106f, pText)
                    if (d.weather.isNotBlank()) {
                        pText.typeface = kai
                        pText.textSize = 11f
                        canvas.drawText("${d.weather} ${d.temp}".trim(), cx, sy + 123f, pText)
                    }
                } else {
                    val missP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE; color = pal.line; strokeWidth = 1.6f
                        pathEffect = DashPathEffect(floatArrayOf(5f, 4f), 0f)
                    }
                    canvas.drawCircle(cx, sy + 64f, 19f, missP)
                    pText.color = pal.sub
                    pText.typeface = mono
                    pText.textSize = 12f
                    canvas.drawText("—", cx, sy + 106f, pText)
                }
            }
        } finally {
            stampBitmaps.values.forEach { it?.recycle() }
        }
        pText.textAlign = Paint.Align.LEFT

        // Attendance paw medal box
        val pawY = sy + 148f
        val pawRect = RectF(stripX, pawY, stripX + stripW, pawY + 104f)
        canvas.drawRoundRect(pawRect, 14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.bg })
        canvas.drawRoundRect(
            pawRect, 14f, 14f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; color = pal.line; strokeWidth = 1.4f
                pathEffect = DashPathEffect(floatArrayOf(5f, 4f), 0f)
            },
        )
        val customPawBitmap = if (options.privacyMode) null else ZineStamps.decodeFileBitmap(zineStore.pawFile(settings.customPawFile))
        val hasCustomPaw = customPawBitmap != null
        try {
            ZineStamps.drawAttendanceStampOnCanvas(
                canvas = canvas,
                centerBitmap = customPawBitmap,
                isCustomImage = hasCustomPaw,
                cx = stripX + 62f,
                cy = pawY + 52f,
                radius = 44f,
                ringColor = if (issue.medSummary.full) pal.gold else pal.brand,
                topText = if (options.privacyMode) context.getString(R.string.zp_attend, issue.stats.medDone, issue.stats.medTotal)
                else if (issue.medSummary.full) context.getString(R.string.zp_stamp_full) else context.getString(R.string.zp_stamp_some, issue.stats.medDone),
                bottomText = when {
                    hasCustomPaw || options.privacyMode -> context.getString(R.string.zine_stamp_custom_label)
                    else -> context.getString(R.string.zine_stamp_assistant_label, signature.take(4))
                },
                rotDeg = -6f,
                typeface = kaiBold,
            )
        } finally {
            customPawBitmap?.recycle()
        }
        pText.color = pal.ink
        pText.typeface = kaiBold
        pText.textSize = 19f
        val pawHead = if (options.privacyMode) {
            context.getString(R.string.zp_habit_summary, issue.stats.medDone, issue.stats.medTotal)
        } else {
            issue.medSummary.headline
        }
        canvas.drawText(pawHead.take(26), stripX + 122f, pawY + 46f, pText)
        pText.color = pal.sub
        pText.typeface = kai
        pText.textSize = 15f
        val pawSub = if (options.privacyMode) {
            context.getString(R.string.zp_private)
        } else {
            val avg = issue.medSummary.avgTime.ifBlank { "--:--" }
            context.getString(R.string.zp_average, avg, if (hasCustomPaw) context.getString(R.string.zine_stamp_custom_label) else context.getString(R.string.zine_stamp_assistant_label, signature.take(4)))
        }
        canvas.drawText(pawSub.take(30), stripX + 122f, pawY + 74f, pText)

        // Up to 2 polaroids
        if (hasPolaroids) {
            val py = pawY + 120f
            val pw = (stripW - 18f) / 2f
            issue.polaroids.take(2).forEachIndexed { idx, pol ->
                val px = stripX + idx * (pw + 18f)
                val pRect = RectF(px, py, px + pw, py + 184f)
                canvas.drawRoundRect(pRect, 12f, 12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.bg })
                canvas.drawRoundRect(
                    pRect, 12f, 12f,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = pal.line; strokeWidth = 1.5f },
                )
                val bmp = polaroidFiles.getOrNull(idx)?.let { decodeSampledFile(it, 720) }
                try {
                    if (bmp != null) drawImageCover(canvas, bmp, px + 8f, py + 8f, pw - 16f, 122f, 8f)
                } finally {
                    bmp?.recycle()
                }
                pText.color = pal.ink
                pText.typeface = kaiBold
                pText.textSize = 15.5f
                canvas.drawText(pol.title.take(15), px + 10f, py + 152f, pText)
                pText.color = pal.sub
                pText.typeface = kai
                pText.textSize = 13f
                canvas.drawText(listOf(pol.date, pol.weather).filter { it.isNotBlank() }.joinToString(" · "), px + 10f, py + 173f, pText)
            }
        }
    }

    private fun hasDecodableBounds(file: File): Boolean {
        if (!file.isFile) return false
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            bounds.outWidth > 0 && bounds.outHeight > 0
        }.getOrDefault(false)
    }

    fun drawPaperCard(
        canvas: Canvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        r: Float,
        fill: Int,
        stroke: Int,
        shadow: Int,
    ) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = shadow }
        canvas.drawRoundRect(RectF(x + 3f, y + 4f, x + w + 3f, y + h + 4f), r, r, shadowPaint)
        val rect = RectF(x, y, x + w, y + h)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
        canvas.drawRoundRect(rect, r, r, fillPaint)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = stroke
            strokeWidth = 1.5f
        }
        canvas.drawRoundRect(rect, r, r, borderPaint)
    }

    fun drawDashedLine(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.color = color
            strokeWidth = 1.5f
            pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f)
        }
        canvas.drawLine(x1, y1, x2, y2, paint)
    }

    fun drawSectionHeader(canvas: Canvas, x: Float, y: Float, title: String, pal: Palette, typeface: Typeface) {
        canvas.drawRect(x, y, x + 4f, y + 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.brand })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pal.ink
            this.typeface = typeface
            textSize = 22.5f
        }
        canvas.drawText(title, x + 12f, y + 19f, p)
    }

    fun drawPostmark(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        pal: Palette,
        place: String,
        date: String,
        kaiBold: Typeface,
        mono: Typeface,
    ) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(9f)
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.brand; alpha = 26 }
        canvas.drawCircle(0f, 0f, r, fillP)
        val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = pal.brand; strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(6f, 4f), 0f)
        }
        canvas.drawCircle(0f, 0f, r, strokeP)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pal.brand; textAlign = Paint.Align.CENTER
            typeface = kaiBold; textSize = 12.5f
        }
        canvas.drawText(place.take(5), 0f, -3f, p)
        p.typeface = mono; p.textSize = 9.5f
        canvas.drawText(date, 0f, if (place.isBlank()) -(p.ascent() + p.descent()) / 2f else 12f, p)
        canvas.restore()
    }

    fun drawWashiTape(
        canvas: Canvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        rotDeg: Float,
        fill: Int,
        border: Int,
    ) {
        canvas.save()
        canvas.translate(x + w / 2f, y + h / 2f)
        canvas.rotate(rotDeg)
        val rect = RectF(-w / 2f, -h / 2f, w / 2f, h / 2f)
        canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill })
        canvas.drawRect(
            rect,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = border; strokeWidth = 1.2f },
        )
        canvas.restore()
    }

    fun drawImageCover(canvas: Canvas, bitmap: Bitmap, x: Float, y: Float, w: Float, h: Float, r: Float) {
        canvas.save()
        val clip = Path().apply { addRoundRect(RectF(x, y, x + w, y + h), r, r, Path.Direction.CW) }
        canvas.clipPath(clip)
        val bw = bitmap.width.toFloat()
        val bh = bitmap.height.toFloat()
        val scale = max(w / bw, h / bh)
        val dw = bw * scale
        val dh = bh * scale
        val left = x + (w - dw) / 2f
        val top = y + (h - dh) / 2f
        canvas.drawBitmap(bitmap, null, RectF(left, top, left + dw, top + dh), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
    }

    fun fitEllipsizedLines(paint: Paint, text: String, maxWidth: Float, maxLines: Int): List<String> {
        val wrapped = wrapText(paint, text, maxWidth)
        if (wrapped.size <= maxLines) return wrapped
        val kept = wrapped.take(maxLines - 1).toMutableList()
        val tail = splitGraphemes(wrapped.drop(maxLines - 1).joinToString(""))
        val last = StringBuilder()
        for (cluster in tail) {
            val next = last.toString() + cluster
            if (paint.measureText("$next…") > maxWidth && last.isNotEmpty()) break
            last.append(cluster)
        }
        kept += "${last.toString().trimEnd()}…"
        return kept
    }

    private fun wrapText(paint: Paint, text: String, maxWidth: Float): List<String> {
        if (text.isBlank()) return emptyList()
        val out = mutableListOf<String>()
        var line = StringBuilder()
        for (cluster in splitGraphemes(text)) {
            if (cluster == "\n" || cluster == "\r\n" || cluster == "\r") {
                out += line.toString()
                line = StringBuilder()
                continue
            }
            val candidate = line.toString() + cluster
            if (paint.measureText(candidate) > maxWidth && line.isNotEmpty()) {
                out += line.toString()
                line = StringBuilder().append(cluster)
            } else {
                line.append(cluster)
            }
        }
        if (line.isNotEmpty()) out += line.toString()
        return out
    }

    fun categoryLabel(cat: String): String = when (cat) {
        "preference" -> "偏好"
        "profile" -> "个人"
        "goal" -> "目标"
        "agreement" -> "约定"
        else -> "记忆"
    }
}
