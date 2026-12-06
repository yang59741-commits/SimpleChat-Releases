package com.simplechat.app.zine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.res.ResourcesCompat
import com.simplechat.app.R
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.medication.RewardStore
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.CustomStickerStore
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ZinePosterPaper { FOLLOW, DAY, NIGHT }

data class ZinePosterOptions(
    val paper: ZinePosterPaper = ZinePosterPaper.FOLLOW,
    val showCover: Boolean = true,
    val showStamps: Boolean = true,
    val showMemories: Boolean = true,
    val showVoice: Boolean = true,
    val privacyMode: Boolean = false,
) : java.io.Serializable

/**
 * 2x 高清长图留念渲染器（忠实对齐 `design/weekly-zine-demo/poster.js`）：
 * 逻辑宽度 720px × scale(2) = 1440px 宽 PNG，完整保留纸纹、蜡笔手绘边框、胶带、邮戳、
 * 实绘剪纸印章、满勤圆章、拍立得、话题条、记忆便签、语音波形与封底寄语。
 */
object ZinePosterRenderer {

    private data class Palette(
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

    /** 脱敏长图只取日期与统计。来源文字和图片路径不会传入画布。 */
    internal fun redactedIssue(source: ZineIssue, title: String, note: String, locale: Locale): ZineIssue {
        val window = try {
            ZineCompiler.weekWindow(LocalDate.parse(source.weekStartIso))
        } catch (_: DateTimeParseException) {
            null
        }
        return ZineIssue(
            id = window?.id.orEmpty(),
            vol = source.vol,
            monthGroup = "",
            weekStartIso = window?.start?.toString().orEmpty(),
            weekEndIso = window?.end?.toString().orEmpty(),
            dateRange = window?.dateRange.orEmpty(),
            postmarkPlace = "",
            postmarkDate = window?.postmarkDate.orEmpty(),
            title = title,
            epigraph = window?.dateRange.orEmpty(),
            seasonAnimal = window?.seasonAnimal?.id ?: ZineSeasonAnimal.WOLF.id,
            stats = source.stats,
            days = source.days.take(7).mapIndexed { index, day ->
                val date = window?.start?.plusDays(index.toLong())
                ZineDayStamp(
                    wd = date?.dayOfWeek?.getDisplayName(TextStyle.SHORT, locale).orEmpty(),
                    date = date?.toString().orEmpty(),
                    done = day.done,
                    milestone = day.milestone,
                )
            },
            medSummary = ZineMedSummary(done = source.stats.medDone, total = source.stats.medTotal),
            letter = ZineLetter(paragraphs = listOf(note)),
            capsuleSealed = source.capsuleSealed,
        )
    }

    suspend fun renderBitmap(
        context: Context,
        sourceIssue: ZineIssue,
        settings: ZineSettings,
        options: ZinePosterOptions,
        isSystemDark: Boolean,
        brandArgb: Int,
        assistantName: String,
        zineStore: ZineStore,
        rewardStore: RewardStore,
        medicationStore: MedicationStore,
        scale: Float = 2f,
    ): Bitmap = withContext(Dispatchers.Default) {
        val issue = if (options.privacyMode) {
            redactedIssue(
                sourceIssue, context.getString(R.string.zine_tab_title),
                context.getString(R.string.zine_public_poster_note), context.resources.configuration.locales[0],
            )
        } else sourceIssue
        val signature = if (options.privacyMode) context.getString(R.string.app_name) else assistantName
        val dark = when (options.paper) {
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

        // Preload assets safely (custom badges when configured; otherwise crisp crayon vector placeholders)
        val bright = ZineStamps.isBrightTone(settings.stampTone, dark)
        val customSeasonBitmaps = if (options.privacyMode) {
            emptyMap()
        } else {
            ZineSeasonAnimal.entries.associateWith { animal ->
                ZineStamps.decodeFileBitmap(zineStore.seasonStampFile(settings, animal))
            }
        }
        val customPawBitmap = if (options.privacyMode) {
            null
        } else {
            ZineStamps.decodeFileBitmap(zineStore.pawFile(settings.customPawFile))
        }
        val coverBitmap = issue.coverFile?.let { resolveImageFile(it, zineStore, rewardStore, medicationStore) }
            ?.let { decodeSampled(it, 1280) }
        val polaroidBitmaps = issue.polaroids.take(2).map { p ->
            p.imageFile?.let { resolveImageFile(it, zineStore, rewardStore, medicationStore) }
                ?.let { decodeSampled(it, 720) }
        }
        val stickerBitmap = if (options.privacyMode) {
            null
        } else {
            val customSticker = issue.letter.stickerId.takeIf { it.isNotBlank() }
                ?.let { AlieStickers.byId[it]?.takeIf { s -> s.isCustom } }
                ?: AlieStickers.all.firstOrNull { it.isCustom }
            customSticker?.customFile?.let { fileName ->
                val stickerDir = File(context.applicationContext.filesDir, CustomStickerStore.DIR_NAME)
                ZineStore.imageFile(stickerDir, fileName)?.takeIf { it.isFile }?.let { decodeSampled(it, 256) }
            }
        }

        // Measure dynamic heights
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = kaiBold; textSize = 31f }
        val titleLines = wrapText(titlePaint, issue.title, cw - 44f)
        val epPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = kai; textSize = 20f }
        val epLines = wrapText(epPaint, issue.epigraph, cw - 68f)

        val coverH = if (options.showCover) {
            138f + 372f + titleLines.size * 42f + epLines.size * 29f + 132f
        } else {
            132f + titleLines.size * 42f + epLines.size * 29f + 116f
        }

        val hasPolaroids = polaroidBitmaps.any { it != null }
        val stampsH = if (options.showStamps) {
            if (hasPolaroids) 504f else 306f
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

        val bmpW = (logicalW * scale).toInt()
        val bmpH = ceil(totalLogicalH * scale).toInt().coerceAtMost(12_000)
        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)

        // Background + warm paper grain
        canvas.drawColor(pal.bg)
        val grainPaint = Paint().apply { color = pal.grainColor }
        var seed = 17
        var gy = 10f
        while (gy < totalLogicalH) {
            var gx = 10f
            while (gx < logicalW) {
                seed = (seed * 1103515245 + 12345) and 0x7fffffff
                if (seed % 5 == 0) {
                    canvas.drawRect(gx, gy, gx + 1.6f, gy + 1.6f, grainPaint)
                }
                gx += 14f
            }
            gy += 14f
        }

        var y = 34f

        // ===== 1. COVER / MASTHEAD CARD =====
        drawCrayonCard(canvas, pad, y, cw, coverH, 20f, pal.card, pal.crayon, pal.hard, 11)
        val pText = Paint(Paint.ANTI_ALIAS_FLAG)
        pText.color = pal.brand
        pText.typeface = monoBold
        pText.textSize = 14f
        canvas.drawText(
            "WEEKLY ZINE · VOL.${String.format(Locale.US, "%02d", issue.vol)}",
            pad + 24f,
            y + 38f,
            pText,
        )
        pText.color = pal.sub
        pText.typeface = mono
        pText.textSize = 14.5f
        canvas.drawText(issue.dateRange, pad + 24f, y + 62f, pText)

        // Postmark circle on top-right
        drawPostmark(canvas, pad + cw - 58f, y + 48f, 34f, pal, issue.postmarkPlace, issue.postmarkDate, kaiBold, mono)

        var cy = y + 92f
        drawDashedLine(canvas, pad + 22f, cy, pad + cw - 22f, cy, pal.line)
        cy += 22f

        if (options.showCover) {
            val imgX = pad + 22f
            val imgW = cw - 44f
            val imgH = 344f
            if (coverBitmap != null) {
                drawImageCover(canvas, coverBitmap, imgX, cy, imgW, imgH, 14f)
            } else {
                // Warm postcard fallback
                val bgP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.field }
                canvas.drawRoundRect(RectF(imgX, cy, imgX + imgW, cy + imgH), 14f, 14f, bgP)
                pText.color = pal.sub
                pText.typeface = kaiBold
                pText.textSize = 24f
                pText.textAlign = Paint.Align.CENTER
                canvas.drawText(issue.coverCaption.ifBlank { issue.dateRange }, imgX + imgW / 2f, cy + imgH / 2f + 8f, pText)
                pText.textAlign = Paint.Align.LEFT
            }
            // Decorative washi tapes
            drawWashiTape(canvas, imgX + 18f, cy - 8f, 82f, 20f, -8f, pal.tape1, pal.line)
            drawWashiTape(canvas, imgX + imgW - 92f, cy - 7f, 74f, 20f, 10f, pal.tape2, pal.line)
            cy += imgH + 28f
        }

        // Title
        titlePaint.color = pal.ink
        titleLines.forEach { line ->
            canvas.drawText(line, pad + 24f, cy + 28f, titlePaint)
            cy += 42f
        }
        cy += 8f

        // Epigraph box
        val epH = epLines.size * 29f + 22f
        val epBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.field }
        canvas.drawRoundRect(RectF(pad + 24f, cy, pad + cw - 24f, cy + epH), 10f, 10f, epBoxPaint)
        val epBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.brand }
        canvas.drawRect(pad + 24f, cy, pad + 29f, cy + epH, epBarPaint)
        epPaint.color = pal.sub
        epLines.forEachIndexed { idx, l ->
            canvas.drawText(l, pad + 42f, cy + 29f + idx * 29f, epPaint)
        }
        cy += epH + 18f

        // 4 Stat boxes
        val statItems = listOf(
            "${issue.stats.turns}" to "对话轮数",
            "+${issue.stats.newMemories}" to "新增记忆",
            "${issue.stats.medDone}/${issue.stats.medTotal}" to (if (options.privacyMode) "习惯星章" else "每日打卡"),
            "${issue.stats.voiceMinutes}m" to "语音拾光",
        )
        val statGap = 10f
        val statW = (cw - 48f - statGap * 3f) / 4f
        statItems.forEachIndexed { idx, (value, label) ->
            val sx = pad + 24f + idx * (statW + statGap)
            val rect = RectF(sx, cy, sx + statW, cy + 68f)
            val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.bg }
            canvas.drawRoundRect(rect, 12f, 12f, fillP)
            val dashP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = pal.line
                strokeWidth = 1.4f
                pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f)
            }
            canvas.drawRoundRect(rect, 12f, 12f, dashP)
            pText.textAlign = Paint.Align.CENTER
            pText.color = pal.brand
            pText.typeface = monoBold
            pText.textSize = 22f
            canvas.drawText(value, sx + statW / 2f, cy + 32f, pText)
            pText.color = pal.sub
            pText.typeface = kai
            pText.textSize = 13.5f
            canvas.drawText(label, sx + statW / 2f, cy + 56f, pText)
        }
        pText.textAlign = Paint.Align.LEFT
        y += coverH + 24f

        // ===== 2. 7-DAY STAMPS & POLAROIDS =====
        if (options.showStamps) {
            drawCrayonCard(canvas, pad, y, cw, stampsH, 20f, pal.card, pal.crayon, pal.hard, 23)
            var sy = y + 24f
            drawSectionHeader(canvas, pad + 22f, sy, if (options.privacyMode) "七日习惯星章" else "七日每日打卡印章", pal, kaiBold)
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
            val cellW = stripW / 7f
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
                        bitmap = customSeasonBitmaps[animal],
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
                    val subTxt = if (options.privacyMode) "完成" else d.time.ifBlank { "✓" }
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
            ZineStamps.drawAttendanceStampOnCanvas(
                canvas = canvas,
                centerBitmap = customPawBitmap,
                isCustomImage = customPawBitmap != null,
                cx = stripX + 62f,
                cy = pawY + 52f,
                radius = 44f,
                ringColor = if (issue.medSummary.full) pal.gold else pal.brand,
                topText = if (options.privacyMode) "${issue.stats.medDone}/${issue.stats.medTotal} 完成"
                else if (issue.medSummary.full) "★ 7/7 满勤 ★" else "${issue.stats.medDone}/7 打卡",
                bottomText = if (customPawBitmap != null) "专属满勤章" else "手账星印",
                rotDeg = -6f,
                typeface = kaiBold,
                fallbackSlot = ZineBadgeSlot.ATTENDANCE,
            )
            pText.color = pal.ink
            pText.typeface = kaiBold
            pText.textSize = 19f
            val pawHead = if (options.privacyMode) {
                "本周 ${issue.stats.medDone}/${issue.stats.medTotal} 每日打卡 · 徽章已盖"
            } else {
                issue.medSummary.headline
            }
            canvas.drawText(pawHead.take(26), stripX + 122f, pawY + 46f, pText)
            pText.color = pal.sub
            pText.typeface = kai
            pText.textSize = 15f
            val pawSub = if (options.privacyMode) {
                "已按分享脱敏模式隐藏具体时间"
            } else {
                val avg = issue.medSummary.avgTime.ifBlank { "--:--" }
                "平均打卡 $avg · ${if (customPawBitmap != null) "自定义满勤徽章已盖印" else "手账满勤星印已盖印"}"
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
                    polaroidBitmaps.getOrNull(idx)?.let { bmp ->
                        drawImageCover(canvas, bmp, px + 8f, py + 8f, pw - 16f, 122f, 8f)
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
            y += stampsH + 24f
        }

        // ===== 3. TOPICS & NEW MEMORIES =====
        if (topicsMemH > 0f) {
            drawCrayonCard(canvas, pad, y, cw, topicsMemH, 20f, pal.card, pal.crayon, pal.hard, 37)
            var my = y + 24f
            if (issue.topics.isNotEmpty()) {
                drawSectionHeader(canvas, pad + 22f, my, "本周高频话题", pal, kaiBold)
                my += 42f
                issue.topics.forEachIndexed { idx, t ->
                    pText.color = pal.ink
                    pText.typeface = kaiBold
                    pText.textSize = 18f
                    canvas.drawText("# ${t.name.take(22)}", pad + 24f, my + 16f, pText)
                    pText.color = pal.brand
                    pText.typeface = monoBold
                    pText.textSize = 14f
                    pText.textAlign = Paint.Align.RIGHT
                    canvas.drawText("${t.turns} 轮", pad + cw - 24f, my + 16f, pText)
                    pText.textAlign = Paint.Align.LEFT
                    canvas.drawRoundRect(
                        RectF(pad + 24f, my + 26f, pad + cw - 24f, my + 36f),
                        5f, 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.field },
                    )
                    val barW = max(26f, (cw - 48f) * (t.pct.coerceIn(10, 100) / 100f))
                    canvas.drawRoundRect(
                        RectF(pad + 24f, my + 26f, pad + 24f + barW, my + 36f),
                        5f, 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.barColors[idx % pal.barColors.size] },
                    )
                    my += 52f
                }
            }
            if (displayedMemories.isNotEmpty()) {
                if (issue.topics.isNotEmpty()) {
                    drawDashedLine(canvas, pad + 22f, my + 2f, pad + cw - 22f, my + 2f, pal.line)
                    my += 22f
                }
                val barP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.memInk }
                canvas.drawRect(pad + 22f, my, pad + 26f, my + 22f, barP)
                pText.color = pal.ink
                pText.typeface = kaiBold
                pText.textSize = 21.5f
                val memoryTitle = if (issue.memories.size > displayedMemories.size) {
                    "本周新增长期记忆 (${displayedMemories.size}/${issue.memories.size})"
                } else {
                    "本周新增长期记忆 (${displayedMemories.size})"
                }
                canvas.drawText(memoryTitle, pad + 34f, my + 19f, pText)
                my += 34f
                displayedMemories.forEachIndexed { idx, m ->
                    val ls = memWrapped[idx]
                    val mh = 46f + ls.size * 26f
                    val mRect = RectF(pad + 22f, my, pad + cw - 22f, my + mh)
                    canvas.drawRoundRect(mRect, 13f, 13f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.memBg })
                    canvas.drawRoundRect(
                        mRect, 13f, 13f,
                        Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE; color = pal.memInk; alpha = 120; strokeWidth = 1.4f
                            pathEffect = DashPathEffect(floatArrayOf(5f, 4f), 0f)
                        },
                    )
                    pText.color = pal.memInk
                    pText.typeface = kaiBold
                    pText.textSize = 14.5f
                    canvas.drawText("[${categoryLabel(m.category)}] ${m.topic.take(24)}", pad + 36f, my + 24f, pText)
                    memPaint.color = pal.ink
                    ls.forEachIndexed { li, line ->
                        canvas.drawText(line, pad + 36f, my + 50f + li * 26f, memPaint)
                    }
                    my += mh + 12f
                }
            }
            y += topicsMemH + 24f
        }

        // ===== 4. VOICE CALL FRAGMENTS =====
        if (voiceH > 0f) {
            drawCrayonCard(canvas, pad, y, cw, voiceH, 20f, pal.card, pal.crayon, pal.hard, 51)
            var vy = y + 24f
            drawSectionHeader(canvas, pad + 22f, vy, "语音通话拾光碎片", pal, kaiBold)
            vy += 42f
            issue.voiceClips.take(3).forEachIndexed { idx, v ->
                val ls = voiceWrapped[idx]
                val vh = 84f + ls.size * 27f
                canvas.drawRoundRect(
                    RectF(pad + 22f, vy, pad + cw - 22f, vy + vh),
                    14f, 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.bg },
                )
                pText.color = pal.ink
                pText.typeface = kaiBold
                pText.textSize = 18f
                canvas.drawText(v.title.take(20), pad + 38f, vy + 28f, pText)
                pText.color = pal.sub
                pText.typeface = mono
                pText.textSize = 13.5f
                pText.textAlign = Paint.Align.RIGHT
                canvas.drawText("${v.whenLabel} · ${v.duration}", pad + cw - 38f, vy + 28f, pText)
                pText.textAlign = Paint.Align.LEFT

                val wx = pad + 38f
                val ww = cw - 76f
                val bars = v.bars.ifEmpty { ZineVoiceClip.DEFAULT_WAVE_BARS }
                bars.forEachIndexed { bi, bh ->
                    val bx = wx + (bi.toFloat() / bars.size) * ww
                    val barH = max(5f, (bh / 100f) * 20f)
                    val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (bi < 11) pal.brand else pal.line }
                    canvas.drawRoundRect(RectF(bx, vy + 50f - barH / 2f, bx + 10f, vy + 50f + barH / 2f), 3f, 3f, bp)
                }

                voicePaint.color = pal.ink
                ls.forEachIndexed { li, line ->
                    canvas.drawText(line, pad + 38f, vy + 84f + li * 27f, voicePaint)
                }
                vy += vh + 14f
            }
            y += voiceH + 24f
        }

        // ===== 5. HANDWRITTEN LETTER & CAPSULE SEAL =====
        drawCrayonCard(canvas, pad, y, cw, letterH, 20f, pal.card, pal.crayon, pal.hard, 67)
        var ly = y + 22f
        if (stickerBitmap != null) {
            canvas.drawBitmap(stickerBitmap, null, RectF(pad + 22f, ly, pad + 84f, ly + 62f), Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            ZineStamps.drawJournalEmblemOnCanvas(
                canvas = canvas,
                kind = ZineEmblemKind.LETTER,
                cx = pad + 53f,
                cy = ly + 31f,
                radius = 29f,
                accentColor = pal.brand,
                surfaceTint = pal.field,
            )
        }
        pText.color = pal.ink
        pText.typeface = kaiBold
        pText.textSize = 22f
        canvas.drawText("${signature}的周尾手写寄语", pad + 96f, ly + 30f, pText)
        pText.color = pal.sub
        pText.typeface = kai
        pText.textSize = 15f
        canvas.drawText("写于周日晚", pad + 96f, ly + 54f, pText)
        ly += 82f

        letterPaint.color = pal.ink
        letterLines.forEachIndexed { idx, line ->
            drawDashedLine(canvas, pad + 24f, ly + idx * 30f + 24f, pad + cw - 24f, ly + idx * 30f + 24f, pal.line)
            canvas.drawText(line, pad + 26f, ly + idx * 30f + 18f, letterPaint)
        }

        pText.textAlign = Paint.Align.RIGHT
        pText.color = pal.brand
        pText.typeface = kaiBold
        pText.textSize = 17f
        canvas.drawText(
            "—— $signature",
            pad + cw - (if (issue.capsuleSealed) 104f else 28f),
            y + letterH - 26f,
            pText,
        )
        pText.textAlign = Paint.Align.LEFT

        if (issue.capsuleSealed) {
            val issueSeason = ZineSeasonAnimal.fromId(issue.seasonAnimal)
            val sealAnimal = ZineStamps.pickAnimal(settings.stampMode, issueSeason, 6, settings.seasonOverride)
            ZineStamps.drawCutoutStampOnCanvas(
                canvas = canvas,
                bitmap = customSeasonBitmaps[sealAnimal],
                cx = pad + cw - 60f,
                cy = y + letterH - 42f,
                radius = 32f,
                rotDeg = -9f,
                fallbackAnimal = sealAnimal,
                bright = bright,
            )
        }

        // Colophon footer
        y += letterH + 34f
        drawDashedLine(canvas, pad, y - 14f, logicalW - pad, y - 14f, pal.line)
        pText.textAlign = Paint.Align.CENTER
        pText.color = pal.sub
        pText.typeface = mono
        pText.textSize = 14f
        canvas.drawText(
            "FU CHAT · 蜡笔手账周刊 VOL.${String.format(Locale.US, "%02d", issue.vol)} · ${issue.dateRange}",
            logicalW / 2f,
            y + 14f,
            pText,
        )
        pText.typeface = kai
        pText.textSize = 14.5f
        canvas.drawText("聊得越久，越像一本活的个人编年史", logicalW / 2f, y + 40f, pText)

        // Recycle temporary bitmaps
        customSeasonBitmaps.values.forEach { it?.recycle() }
        customPawBitmap?.recycle()
        coverBitmap?.recycle()
        polaroidBitmaps.forEach { it?.recycle() }
        stickerBitmap?.recycle()

        bitmap
    }

    @Suppress("DEPRECATION")
    suspend fun saveToGallery(context: Context, bitmap: Bitmap, issue: ZineIssue): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val week = issue.id.takeIf(ZineStore::isWeekId)?.let { "-$it" }.orEmpty()
                val stem = "SimpleChat-Zine-VOL${String.format(Locale.US, "%02d", issue.vol)}$week"
                val legacy = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) reserveLegacyPng(stem) else null
                val name = legacy?.name ?: "$stem.png"
                val resolver = context.contentResolver
                var inserted: Uri? = null
                try {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SimpleChat")
                            put(MediaStore.Images.Media.IS_PENDING, 1)
                        } else {
                            put(MediaStore.Images.Media.DATA, requireNotNull(legacy).absolutePath)
                        }
                    }
                    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: error("MediaStore insert returned null")
                    inserted = uri
                    resolver.openOutputStream(uri)?.use { out ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG compress failed" }
                    } ?: error("Cannot open MediaStore output stream")
                    values.clear()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    } else {
                        values.put(MediaStore.Images.Media.SIZE, requireNotNull(legacy).length())
                        values.put(MediaStore.Images.Media.WIDTH, bitmap.width)
                        values.put(MediaStore.Images.Media.HEIGHT, bitmap.height)
                    }
                    check(resolver.update(uri, values, null, null) == 1) { "Cannot publish poster" }
                    name
                } catch (error: Exception) {
                    try {
                        inserted?.let { resolver.delete(it, null, null) }
                    } finally {
                        legacy?.delete()
                    }
                    throw error
                }
            }
        }

    @Suppress("DEPRECATION")
    private fun reserveLegacyPng(stem: String): File {
        val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "SimpleChat")
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create Pictures/SimpleChat" }
        var index = 0
        var file = File(directory, "$stem.png")
        while (!file.createNewFile()) {
            index++
            file = File(directory, "$stem ($index).png")
        }
        return file
    }

    internal fun resolveImageFile(
        name: String,
        zineStore: ZineStore,
        rewardStore: RewardStore,
        medicationStore: MedicationStore,
    ): File? {
        if (ZineStore.isCoverName(name)) return zineStore.coverFile(name)?.takeIf { it.isFile }
        if (ZineStore.isClipName(name)) return zineStore.clipFile(name)?.takeIf { it.isFile }
        return listOfNotNull(
            ZineStore.imageFile(rewardStore.dir, name),
            ZineStore.imageFile(medicationStore.photoDir, name),
        ).firstOrNull { it.isFile }
    }

    private fun decodeSampled(file: File, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null
        var sample = 1
        while (longest / (sample * 2) >= maxEdge) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun drawCrayonCard(
        canvas: Canvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        r: Float,
        fill: Int,
        stroke: Int,
        shadow: Int,
        seed: Int,
    ) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = shadow }
        canvas.drawRoundRect(RectF(x + 4f, y + 5f, x + w + 4f, y + h + 5f), r, r, shadowPaint)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
        canvas.drawRoundRect(RectF(x, y, x + w, y + h), r, r, fillPaint)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = stroke
            strokeWidth = 2.2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val path = jitteredRoundRect(x, y, w, h, r, seed)
        canvas.drawPath(path, borderPaint)
    }

    private fun jitteredRoundRect(x: Float, y: Float, w: Float, h: Float, r: Float, seed: Int): Path {
        val path = Path()
        val steps = 36
        fun jitter(i: Int): Float = sin(i * 1.9 + seed * 3.1).toFloat() * 1.15f + cos(i * 0.7 - seed).toFloat() * 0.65f
        val rect = RectF(x, y, x + w, y + h)
        val base = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
        val pm = android.graphics.PathMeasure(base, true)
        val len = pm.length
        val pos = FloatArray(2)
        for (i in 0..steps) {
            pm.getPosTan(len * i / steps, pos, null)
            val px = pos[0] + jitter(i)
            val py = pos[1] + jitter(i + 19)
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        return path
    }

    private fun drawDashedLine(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.color = color
            strokeWidth = 1.5f
            pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f)
        }
        canvas.drawLine(x1, y1, x2, y2, paint)
    }

    private fun drawSectionHeader(canvas: Canvas, x: Float, y: Float, title: String, pal: Palette, typeface: Typeface) {
        canvas.drawRect(x, y, x + 4f, y + 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.brand })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pal.ink
            this.typeface = typeface
            textSize = 22.5f
        }
        canvas.drawText(title, x + 12f, y + 19f, p)
    }

    private fun drawPostmark(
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
        canvas.drawText(date, 0f, 12f, p)
        canvas.restore()
    }

    private fun drawWashiTape(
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

    private fun drawImageCover(canvas: Canvas, bitmap: Bitmap, x: Float, y: Float, w: Float, h: Float, r: Float) {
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

    private fun wrapText(paint: Paint, text: String, maxWidth: Float): List<String> {
        if (text.isBlank()) return emptyList()
        val out = mutableListOf<String>()
        var line = StringBuilder()
        for (ch in text) {
            if (ch == '\n') {
                out += line.toString()
                line = StringBuilder()
                continue
            }
            val candidate = line.toString() + ch
            if (paint.measureText(candidate) > maxWidth && line.isNotEmpty()) {
                out += line.toString()
                line = StringBuilder().append(ch)
            } else {
                line.append(ch)
            }
        }
        if (line.isNotEmpty()) out += line.toString()
        return out
    }

    private fun categoryLabel(cat: String): String = when (cat) {
        "preference" -> "偏好"
        "profile" -> "个人"
        "goal" -> "目标"
        "agreement" -> "约定"
        else -> "记忆"
    }
}
