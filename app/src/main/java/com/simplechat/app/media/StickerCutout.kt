package com.simplechat.app.media

import kotlin.math.max
import kotlin.math.min

/**
 * 只处理四边完整、底色可辨的黑白底贴纸。像素为非预乘 ARGB，无法确定时原样交还。
 * 轮廓内的白毛、牙齿和黑眼睛不能按颜色直接擦除。
 */
internal fun cutOutStickerBackground(pixels: IntArray, width: Int, height: Int): Boolean {
    val shortSide = min(width, height)
    if (shortSide < 32 || pixels.any { it ushr 24 != 255 }) return false
    val black = brightest(pixels.first()) <= 24
    fun isPaper(i: Int) = if (black) brightest(pixels[i]) <= 24 else darkest(pixels[i]) >= 235
    for (x in 0 until width) if (!isPaper(x) || !isPaper(pixels.size - width + x)) return false
    for (y in 0 until height) if (!isPaper(y * width) || !isPaper((y + 1) * width - 1)) return false

    val region = StickerMask(width, height)
    // 距离以十分之一像素计。1K 的奶油色贴纸边约 18 像素。
    val radius = max(10, shortSide * 18 / 100)
    var tracePaper = true
    if (black) {
        // 黑底 JPEG 常把原本的透明边缘变成一圈带噪点的白色方块。
        for (i in pixels.indices) if (brightest(pixels[i]) > 28) region.mask[i] = ART
        val outside = region.fill(0, OPEN, OUTSIDE)
        if (outside == pixels.size) return false
        region.distancesTo(OUTSIDE)
        // 只有内侧紧邻彩色线稿的窄白边需要重整。宽白物件、深色主体沿原轮廓保留。
        tracePaper = region.hasPaperRim(pixels, radius)
    }
    if (tracePaper) {
        for (i in pixels.indices) {
            val nearBlackEdge = black && region.distance[i] < radius / 2
            region.mask[i] = if (nearBlackEdge || darkest(pixels[i]) >= 199) OPEN else ART
        }
    } else {
        for (i in pixels.indices) region.mask[i] = if (region.mask[i] == OUTSIDE) OPEN else ART
    }

    region.removeSpecks()
    val outside = region.fill(0, OPEN, OUTSIDE)
    // 四周留白且有足够大小的主体才输出，避免纯色或压缩噪点变成空表情。
    if (outside < pixels.size / 20 || pixels.size - outside < pixels.size / 40) return false
    if (!tracePaper) {
        for (i in pixels.indices) if (region.mask[i] == OUTSIDE) pixels[i] = 0
        return true
    }

    region.distancesTo(OUTSIDE, invert = true)
    for (i in pixels.indices) {
        val d = region.distance[i]
        if (d == 0) continue
        val alpha = ((radius + 10 - d) * 255 / 20).coerceIn(0, 255)
        pixels[i] = if (alpha == 0) 0 else (alpha shl 24) or 0xFCF5E9
    }
    return true
}

private const val OPEN: Byte = 0
private const val ART: Byte = 1
private const val KEPT: Byte = 2
private const val OUTSIDE: Byte = 3

private fun brightest(rgb: Int): Int = maxOf(rgb ushr 16 and 255, rgb ushr 8 and 255, rgb and 255)
private fun darkest(rgb: Int): Int = minOf(rgb ushr 16 and 255, rgb ushr 8 and 255, rgb and 255)

private class StickerMask(private val width: Int, private val height: Int) {
    val mask = ByteArray(width * height)
    // 填色队列与两次距离变换错开使用，在手机上只分配一个整型工作区。
    val distance = IntArray(mask.size)

    fun fill(start: Int, from: Byte, to: Byte): Int {
        val queue = distance
        var count = 0
        fun add(i: Int) {
            if (mask[i] == from) {
                mask[i] = to
                queue[count++] = i
            }
        }
        add(start)
        var head = 0
        while (head < count) {
            val i = queue[head++]
            val x = i % width
            if (x > 0) add(i - 1)
            if (x < width - 1) add(i + 1)
            if (i >= width) add(i - width)
            if (i < mask.size - width) add(i + width)
        }
        return count
    }

    fun removeSpecks() {
        val minimum = max(3, mask.size / 8000)
        for (i in mask.indices) {
            if (mask[i] != ART) continue
            val count = fill(i, ART, KEPT)
            if (count < minimum) for (j in 0 until count) mask[distance[j]] = OPEN
        }
    }

    fun hasPaperRim(pixels: IntArray, radius: Int): Boolean {
        var near = 0
        var lightNear = 0
        var far = 0
        var lightFar = 0
        for (i in mask.indices) {
            val d = distance[i]
            if (d in radius / 2 until radius / 2 + 10) {
                near++
                if (darkest(pixels[i]) >= 199) lightNear++
            }
            if (d in radius * 2 until radius * 2 + 10) {
                far++
                if (darkest(pixels[i]) >= 199) lightFar++
            }
        }
        return lightNear * 5 > near * 4 && lightFar * 4 < far * 3
    }

    /** 两遍扫描近似欧氏距离，直走代价 10，斜走 14。 */
    fun distancesTo(target: Byte, invert: Boolean = false) {
        val d = distance
        for (i in mask.indices) d[i] = if ((mask[i] == target) != invert) 0 else 1_000_000
        for (y in 1 until height - 1) {
            for (i in y * width + 1 until (y + 1) * width - 1) {
                if (d[i] == 0) continue
                val up = i - width
                d[i] = minOf(d[i], min(d[i - 1], d[up]) + 10, min(d[up - 1], d[up + 1]) + 14)
            }
        }
        for (y in height - 2 downTo 1) {
            for (i in (y + 1) * width - 2 downTo y * width + 1) {
                if (d[i] == 0) continue
                val down = i + width
                d[i] = minOf(d[i], min(d[i + 1], d[down]) + 10, min(d[down - 1], d[down + 1]) + 14)
            }
        }
    }
}
