package com.simplechat.app.memory

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.simplechat.app.R

/**
 * 2.5D 绘本大脑拼图与底部侧拉单格档案抽屉的分区契约与像素级命中掩码。
 *
 * 命中掩码以 96×75 网格压缩为 RLE 字符串（`0` = 透明背景，`1..6` = 对应脑块），
 * 仅在首次命中查询时惰性解码一次并缓存。
 */
internal enum class MemoryZone(
    val id: String,
    val maskId: Int,
    @StringRes val shortLabelRes: Int,
    @StringRes val sheetTitleRes: Int,
    @DrawableRes val clayDrawableRes: Int,
    val anchorX: Float,
    val anchorY: Float,
    val pieceColor: Color,
) {
    GOAL(
        id = "goal",
        maskId = 1,
        shortLabelRes = R.string.memory_zone_short_goal,
        sheetTitleRes = R.string.memory_category_goal,
        clayDrawableRes = R.drawable.memory_brain_goal,
        anchorX = 0.3238f,
        anchorY = 0.2407f,
        pieceColor = Color(0xFFF4C27E),
    ),
    AGREEMENT(
        id = "agreement",
        maskId = 2,
        shortLabelRes = R.string.memory_zone_short_agreement,
        sheetTitleRes = R.string.memory_category_agreement,
        clayDrawableRes = R.drawable.memory_brain_agreement,
        anchorX = 0.1624f,
        anchorY = 0.5149f,
        pieceColor = Color(0xFFADCA91),
    ),
    PROFILE(
        id = "profile",
        maskId = 3,
        shortLabelRes = R.string.memory_zone_short_profile,
        sheetTitleRes = R.string.memory_category_profile,
        clayDrawableRes = R.drawable.memory_brain_profile,
        anchorX = 0.6204f,
        anchorY = 0.2382f,
        pieceColor = Color(0xFF93BFD2),
    ),
    PREFERENCE(
        id = "preference",
        maskId = 4,
        shortLabelRes = R.string.memory_zone_short_preference,
        sheetTitleRes = R.string.memory_category_preference,
        clayDrawableRes = R.drawable.memory_brain_preference,
        anchorX = 0.5103f,
        anchorY = 0.6405f,
        pieceColor = Color(0xFFF0977C),
    ),
    DAILY(
        id = "daily",
        maskId = 5,
        shortLabelRes = R.string.memory_zone_short_daily,
        sheetTitleRes = R.string.memory_category_daily,
        clayDrawableRes = R.drawable.memory_brain_daily,
        anchorX = 0.8573f,
        anchorY = 0.4510f,
        pieceColor = Color(0xFFC3A7D3),
    ),
    PINNED(
        id = "pinned",
        maskId = 6,
        shortLabelRes = R.string.memory_zone_short_pinned,
        sheetTitleRes = R.string.memory_category_pinned,
        clayDrawableRes = R.drawable.memory_brain_pinned,
        anchorX = 0.7416f,
        anchorY = 0.8338f,
        pieceColor = Color(0xFFE6C49E),
    ),
    WAREHOUSE(
        id = "warehouse",
        maskId = 0,
        shortLabelRes = R.string.memory_zone_short_warehouse,
        sheetTitleRes = R.string.memory_zone_warehouse_title,
        clayDrawableRes = R.drawable.memory_warehouse_drawer_box_lip,
        anchorX = 0.5f,
        anchorY = 0.5f,
        pieceColor = Color(0xFFCEA47C),
    ),
    ;

    val isBrainLobe: Boolean get() = maskId > 0

    // 活跃区的日常记忆以空分类存储，只有仓库使用 "daily"。
    val newEntryCategory: String get() = id.takeIf { it in MemoryRules.CATEGORIES }.orEmpty()

    /** 未选中时标签描边：拼图块主色 55% 叠在卡片底色上。 */
    fun pillBorderColor(card: Color): Color = pieceColor.copy(alpha = 0.55f).compositeOver(card)

    fun layerZ(selectedZone: MemoryZone?, lift: Float): Float = when {
        this == selectedZone -> 10f
        lift > 0.05f -> 8.5f
        else -> BRAIN_DRAW_ORDER.indexOf(this).toFloat()
    }

    companion object {
        const val BRAIN_ASPECT_RATIO = 768f / 597f
        const val CABINET_ASPECT_RATIO = 600f / 309f
        const val HIT_MASK_WIDTH = 96
        const val HIT_MASK_HEIGHT = 75

        val BRAIN_DRAW_ORDER: List<MemoryZone> = listOf(GOAL, PROFILE, DAILY, AGREEMENT, PREFERENCE, PINNED)

        fun lobeScale(lift: Float) = 1f + 0.035f * lift

        private val BRAIN_HIT_MASK_RLE =
            "0x233,1x6,0x86,1x12,0x3,3x9,0x70,1x15,0x2,3x11,0x61,1x22,0,3x14,0x57,1x24,0,3x19,0x50,1x26,0," +
                "3x21,0x46,1x28,0,3x23,0x43,1x28,0x2,3x24,0x41,1x29,0x2,3x25,0x40,1x29,0,3x27,0x35,1x32,0x2," +
                "3x28,0x33,1x33,0,3x29,0x31,1x34,0,3x29,0x31,1x34,0,3x30,0x2,5x3,0x25,1x34,0x2,3x29,0,5x6," +
                "0x23,1x34,0x2,3x29,0,5x8,0x22,1x34,0,3x29,0,5x10,0x21,1x33,0x2,3x28,0x2,5x11,0x19,1x34,0," +
                "3x28,0x2,5x12,0x19,1x33,0x2,3x28,0x2,5x13,0x18,1x33,0x2,3x28,0,5x14,0x18,1x33,0x2,3x28,0," +
                "5x14,0x16,2,0x2,1x32,0x2,3x28,0,5x15,0x14,2x3,0x2,1x31,0x2,3x27,0x2,5x16,0x12,2x5,0,1x31," +
                "0x2,3x28,0,5x17,0x10,2x7,0x2,1x29,0x2,3x27,0x2,5x18,0x9,2x9,0x2,1x27,0x2,3x27,0x2,5x18,0x9," +
                "2x12,0x8,1x19,0,3x27,0x2,5x19,0x8,2x21,0x2,1x16,0,3x27,0x2,5x19,0x8,2x22,0x2,1x15,0,3x26," +
                "0x2,5x20,0x7,2x24,0x2,1x14,0x2,3x25,0x2,5x20,0x7,2x25,0x2,1x14,0,3x8,0x7,3x9,0x2,5x22,0x5," +
                "2x26,0x2,1x14,0x2,3x4,0x3,4x7,0x3,3x6,0,5x23,0x5,2x27,0x2,1x13,0x2,3x2,0x2,4x12,0x2,3x4," +
                "0x2,5x22,0x6,2x27,0x2,1x13,0x5,4x15,0x6,5x22,0x6,2x28,0,1x12,0x4,4x18,0x5,5x23,0x5,2x28," +
                "0x2,1x7,0x5,4x25,0x2,5x22,0x5,2x29,0,1x5,0x2,4x31,0x2,5x21,0x5,2x29,0x6,4x34,0x2,5x21,0x5," +
                "2x28,0x4,4x37,0,5x21,0x5,2x28,0x2,4x39,0x2,5x20,0x5,2x27,0x2,4x41,0,5x20,0x6,2x25,0x2,4x42," +
                "0x2,5x19,0x6,2x24,0x2,4x43,0x2,5x19,0x7,2x22,0x2,4x44,0x2,5x19,0x7,2x22,0,4x45,0x2,5x18," +
                "0x9,2x20,0,4x46,0x2,5x18,0x9,2x19,0x2,4x46,0x2,5x18,0x10,2x18,0,4x47,0,5x18,0x12,2x17,0," +
                "4x46,0x2,5x18,0x13,2x15,0x2,4x46,0x2,5x17,0x15,2x14,0x2,4x45,0x5,5x2,0,5x11,0x19,2x11,0x2," +
                "4x44,0x3,6x7,0x3,5x6,0x33,4x43,0x2,6x12,0x3,5x2,0x34,4x41,0x3,6x15,0x37,4x39,0x3,6x17,0x37," +
                "4x32,0x7,6x20,0x38,4x26,0x5,6x27,0x38,4x24,0x5,6x29,0x39,4x22,0x6,6x29,0x40,4x19,0x8,6x29," +
                "0x42,4x15,0x10,6x29,0x44,4x11,0x12,6x28,0x49,4x3,0x16,6x28,0x69,6x26,0x70,6x25,0x72,6x23," +
                "0x74,6x21,0x77,6x17,0x80,6x14,0x86,6x7,0x215"

        internal val hitMask: ByteArray by lazy { decodeHitMask(BRAIN_HIT_MASK_RLE) }

        fun hitTestBrain(normX: Float, normY: Float): MemoryZone? {
            if (normX !in 0f..1f || normY !in 0f..1f) return null
            val x = (normX * HIT_MASK_WIDTH).toInt().coerceIn(0, HIT_MASK_WIDTH - 1)
            val y = (normY * HIT_MASK_HEIGHT).toInt().coerceIn(0, HIT_MASK_HEIGHT - 1)
            return zoneByMaskId(hitMask[y * HIT_MASK_WIDTH + x].toInt())
        }

        /** 将触点逆变换回各图层的原图，切区时新旧两块可能同时浮起。 */
        fun hitTestDisplayedBrain(
            normX: Float,
            normY: Float,
            liftHeightRatio: Float,
            selectedZone: MemoryZone?,
            liftFor: (MemoryZone) -> Float,
        ): MemoryZone? {
            var hit: MemoryZone? = null
            var topZ = -1f
            for (zone in BRAIN_DRAW_ORDER) {
                val lift = liftFor(zone)
                val scale = lobeScale(lift)
                val x = (normX - 0.5f) / scale + 0.5f
                val y = (normY + lift * liftHeightRatio - 0.5f) / scale + 0.5f
                if (hitTestBrain(x, y) != zone) continue
                val z = zone.layerZ(selectedZone, lift)
                if (z >= topZ) {
                    topZ = z
                    hit = zone
                }
            }
            return hit
        }

        fun countFor(zone: MemoryZone, entries: List<MemoryEntry>, warehouseState: MemoryWarehouseState): Int =
            when (zone) {
                WAREHOUSE -> warehouseState.totalEntryCount
                else -> entries.count { matchesZone(it, zone) }
            }

        fun entriesFor(zone: MemoryZone, entries: List<MemoryEntry>): List<MemoryEntry> =
            when (zone) {
                WAREHOUSE -> emptyList()
                else -> entries.filter { matchesZone(it, zone) }
            }

        fun zoneForMemoryId(
            targetId: String,
            entries: List<MemoryEntry>,
            warehouseState: MemoryWarehouseState,
        ): MemoryZone? {
            if (targetId.isBlank()) return null
            entries.firstOrNull { it.id == targetId }?.let { entry ->
                return categoryZoneFor(entry.category)
            }
            val inWarehouse = warehouseState.entries.any { it.entry.id == targetId } ||
                warehouseState.pending.any { it.entry.id == targetId } ||
                warehouseState.clusters.any { it.id == targetId }
            return if (inWarehouse) WAREHOUSE else null
        }

        private fun matchesZone(entry: MemoryEntry, zone: MemoryZone): Boolean = when (zone) {
            PINNED -> entry.pinned
            WAREHOUSE -> false
            else -> categoryZoneFor(entry.category) == zone
        }

        private fun categoryZoneFor(category: String): MemoryZone = when (category) {
            "goal" -> GOAL
            "agreement" -> AGREEMENT
            "profile" -> PROFILE
            "preference" -> PREFERENCE
            else -> DAILY
        }

        private fun zoneByMaskId(maskId: Int): MemoryZone? = when (maskId) {
            1 -> GOAL
            2 -> AGREEMENT
            3 -> PROFILE
            4 -> PREFERENCE
            5 -> DAILY
            6 -> PINNED
            else -> null
        }

        private fun decodeHitMask(rle: String): ByteArray {
            val expected = HIT_MASK_WIDTH * HIT_MASK_HEIGHT
            val result = ByteArray(expected)
            var cursor = 0
            for (token in rle.split(',')) {
                val sep = token.indexOf('x')
                val value: Byte
                val count: Int
                if (sep >= 0) {
                    value = token.substring(0, sep).toInt().toByte()
                    count = token.substring(sep + 1).toInt()
                } else {
                    value = token.toInt().toByte()
                    count = 1
                }
                val end = cursor + count
                require(end <= expected) { "Brain hit mask RLE overflow: $end > $expected" }
                result.fill(value, cursor, end)
                cursor = end
            }
            require(cursor == expected) { "Brain hit mask RLE length mismatch: $cursor != $expected" }
            return result
        }
    }
}

internal data class BrainLabelTransform(val scale: Float, val rise: Float)

/** 两枚顶排标签中心的间距为图宽的 29.66%，相邻上下两排最少相距图高的 19.33%。 */
internal fun MemoryZone.labelTransform(
    width: Int,
    height: Int,
    labelWidth: Int,
    labelHeight: Int,
    lift: Float,
    liftDistance: Float,
): BrainLabelTransform {
    val progress = lift.coerceIn(0f, 1f)
    val maxHeight = height * 0.15f
    val scale = minOf(1f + 0.04f * progress, width * 0.28f / labelWidth, maxHeight / labelHeight)
    val above = when (this) {
        MemoryZone.AGREEMENT -> MemoryZone.GOAL
        MemoryZone.DAILY -> MemoryZone.PROFILE
        MemoryZone.PINNED -> MemoryZone.PREFERENCE
        else -> return BrainLabelTransform(scale, liftDistance * progress)
    }
    val gap = height * (anchorY - above.anchorY) - (maxHeight + labelHeight * scale) / 2f
    val rise = (gap - height * 0.015f).coerceIn(0f, liftDistance)
    return BrainLabelTransform(scale, rise * progress)
}
