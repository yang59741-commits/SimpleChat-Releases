package com.simplechat.app.zine

import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal object ZineStampEmblems {
    // ── 5 种手账蜡笔矢量徽记路径实现 ────────────────────────────

    /** 春日花芽：柔和弯曲枝梗 + 两片圆润嫩叶 + 顶部五瓣花朵。 */
    fun drawSpringBloomEmblem(canvas: AndroidCanvas, r: Float, ink: Int) {
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink
            strokeWidth = (r * 0.14f).coerceIn(1.2f, 3.4f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink
        }
        // Gently curved stem
        val stem = AndroidPath().apply {
            moveTo(0f, r * 0.86f)
            quadTo(-r * 0.08f, r * 0.32f, 0f, -r * 0.10f)
        }
        canvas.drawPath(stem, stroke)

        // Left & right tender sprout leaves
        val leftLeaf = AndroidPath().apply {
            moveTo(-r * 0.02f, r * 0.56f)
            quadTo(-r * 0.72f, r * 0.52f, -r * 0.68f, r * 0.08f)
            quadTo(-r * 0.24f, r * 0.10f, -r * 0.02f, r * 0.56f)
            close()
        }
        val rightLeaf = AndroidPath().apply {
            moveTo(r * 0.02f, r * 0.48f)
            quadTo(r * 0.72f, r * 0.44f, r * 0.68f, 0f)
            quadTo(r * 0.24f, r * 0.02f, r * 0.02f, r * 0.48f)
            close()
        }
        canvas.drawPath(leftLeaf, fill)
        canvas.drawPath(rightLeaf, fill)

        // Five-petal blossom crown
        val flowerCy = -r * 0.36f
        val petalDist = r * 0.27f
        val petalR = r * 0.19f
        for (i in 0 until 5) {
            val a = -PI / 2.0 + i * (2.0 * PI / 5.0)
            canvas.drawCircle(
                (cos(a) * petalDist).toFloat(),
                flowerCy + (sin(a) * petalDist).toFloat(),
                petalR,
                fill,
            )
        }
        val centerCut = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = withAlpha(0xFFFFFFFF.toInt(), 185)
        }
        canvas.drawCircle(0f, flowerCy, r * 0.11f, centerCut)
    }

    /** 夏日晴阳：手绘双环太阳核 + 8 道长短交替光芒。 */
    fun drawSummerSunEmblem(canvas: AndroidCanvas, r: Float, ink: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink
        }
        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink
            strokeWidth = (r * 0.155f).coerceIn(1.3f, 3.8f)
            strokeCap = Paint.Cap.ROUND
        }
        // Central sun disc with crisp cutout ring
        canvas.drawCircle(0f, 0f, r * 0.43f, fill)
        val innerRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = withAlpha(0xFFFFFFFF.toInt(), 165)
            strokeWidth = (r * 0.075f).coerceIn(0.8f, 2.0f)
        }
        canvas.drawCircle(0f, 0f, r * 0.26f, innerRing)

        // 8 alternating long and short rays
        for (i in 0 until 8) {
            val angle = i * (PI / 4.0)
            val startR = r * 0.58f
            val endR = if (i % 2 == 0) r * 0.94f else r * 0.78f
            canvas.drawLine(
                (cos(angle) * startR).toFloat(),
                (sin(angle) * startR).toFloat(),
                (cos(angle) * endR).toFloat(),
                (sin(angle) * endR).toFloat(),
                rayPaint,
            )
        }
    }

    /** 秋日枫叶：经典五裂枫叶剪影 + 清晰中脉与微弯叶柄。 */
    fun drawAutumnMapleEmblem(canvas: AndroidCanvas, r: Float, ink: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink
        }
        val leaf = AndroidPath().apply {
            moveTo(0f, -r * 0.92f)            // top center tip
            lineTo(r * 0.19f, -r * 0.36f)
            lineTo(r * 0.72f, -r * 0.50f)     // upper right lobe
            lineTo(r * 0.48f, -r * 0.06f)
            lineTo(r * 0.86f, r * 0.18f)      // lower right lobe
            lineTo(r * 0.34f, r * 0.36f)
            lineTo(r * 0.40f, r * 0.56f)
            lineTo(0f, r * 0.46f)             // base center
            lineTo(-r * 0.40f, r * 0.56f)
            lineTo(-r * 0.34f, r * 0.36f)
            lineTo(-r * 0.86f, r * 0.18f)     // lower left lobe
            lineTo(-r * 0.48f, -r * 0.06f)
            lineTo(-r * 0.72f, -r * 0.50f)    // upper left lobe
            lineTo(-r * 0.19f, -r * 0.36f)
            close()
        }
        canvas.drawPath(leaf, fill)

        // Curved maple stem
        val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink
            strokeWidth = (r * 0.13f).coerceIn(1.2f, 3.2f)
            strokeCap = Paint.Cap.ROUND
        }
        val stem = AndroidPath().apply {
            moveTo(0f, r * 0.42f)
            quadTo(r * 0.06f, r * 0.70f, -r * 0.12f, r * 0.92f)
        }
        canvas.drawPath(stem, stemPaint)

        // Delicate bright interior veins
        val veinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = withAlpha(0xFFFFFFFF.toInt(), 160)
            strokeWidth = (r * 0.065f).coerceIn(0.8f, 1.8f)
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(0f, r * 0.34f, 0f, -r * 0.48f, veinPaint)
        canvas.drawLine(0f, r * 0.14f, r * 0.38f, -r * 0.16f, veinPaint)
        canvas.drawLine(0f, r * 0.14f, -r * 0.38f, -r * 0.16f, veinPaint)
    }

    /** 冬日星雪：六角雪花晶体 + 细折枝 + 中心菱星。 */
    fun drawWinterSnowEmblem(canvas: AndroidCanvas, r: Float, ink: Int) {
        val branchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink
            strokeWidth = (r * 0.135f).coerceIn(1.2f, 3.3f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val twigPaint = Paint(branchPaint).apply {
            strokeWidth = (r * 0.105f).coerceIn(1.0f, 2.5f)
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink
        }

        for (i in 0 until 6) {
            val angle = -PI / 2.0 + i * (PI / 3.0)
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()
            // Main arm
            canvas.drawLine(0f, 0f, cosA * r * 0.92f, sinA * r * 0.92f, branchPaint)
            // Twin crystalline chevron twigs
            val anchor = r * 0.56f
            val twigLen = r * 0.28f
            for (dir in intArrayOf(-1, 1)) {
                val twigAngle = angle + dir * (PI / 4.2)
                canvas.drawLine(
                    cosA * anchor,
                    sinA * anchor,
                    cosA * anchor + cos(twigAngle).toFloat() * twigLen,
                    sinA * anchor + sin(twigAngle).toFloat() * twigLen,
                    twigPaint,
                )
            }
        }
        // Center crystal hexagon dot
        canvas.drawCircle(0f, 0f, r * 0.21f, fill)
        val centerCut = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = withAlpha(0xFFFFFFFF.toInt(), 180)
        }
        canvas.drawCircle(0f, 0f, r * 0.09f, centerCut)
    }

    /** 满勤主徽章占位符：厚实手账五角星印 + 细星芒与微颗粒点缀。 */
    fun drawAttendanceStarEmblem(canvas: AndroidCanvas, r: Float, ink: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink
        }
        val starPath = AndroidPath()
        val outerR = r * 0.88f
        val innerR = r * 0.39f
        for (i in 0 until 10) {
            val angle = -PI / 2.0 + i * (PI / 5.0)
            val rad = if (i % 2 == 0) outerR else innerR
            val x = (cos(angle) * rad).toFloat()
            val y = (sin(angle) * rad).toFloat()
            if (i == 0) starPath.moveTo(x, y) else starPath.lineTo(x, y)
        }
        starPath.close()
        canvas.drawPath(starPath, fill)

        // Accent dots in the star valleys
        val dotR = (r * 0.068f).coerceIn(0.8f, 2.2f)
        for (i in 0 until 5) {
            val angle = -PI / 2.0 + PI / 5.0 + i * (2.0 * PI / 5.0)
            canvas.drawCircle(
                (cos(angle) * r * 0.78f).toFloat(),
                (sin(angle) * r * 0.78f).toFloat(),
                dotR,
                fill,
            )
        }
    }

    fun withAlpha(argb: Int, alpha: Int): Int =
        AndroidColor.argb(
            alpha.coerceIn(0, 255),
            AndroidColor.red(argb),
            AndroidColor.green(argb),
            AndroidColor.blue(argb),
        )

}
