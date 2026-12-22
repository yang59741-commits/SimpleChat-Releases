package com.simplechat.app.zine

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.abs

private val SeaFrameShape = RoundedCornerShape(16.dp)

private val BottleKeywordPunctuation = Regex("[\\[\\]【】「」『』《》\"'“”‘’#]")
private val BottleKeywordWhitespace = Regex("\\s+")
private val BottleKeywordSeparator = Regex("[，。！？；、,:：·—]|并通过|并且|以及|辅助|用于|相关|与|和")
private val BottleLeadingPhrases = listOf(
    "用户偏好使用", "用户喜欢使用", "用户习惯使用", "用户倾向于", "用户偏好", "用户喜欢", "用户习惯", "用户",
    "偏好使用", "喜欢使用", "习惯使用", "倾向于", "希望使用", "想要使用",
    "保持每日按时", "坚持每日按时", "保持每日", "坚持每日", "每日按时", "每天按时", "按时", "每日", "每天",
    "保持", "坚持", "偏爱", "偏好", "喜欢", "习惯", "常用", "使用", "采用", "选择", "尝试", "开始", "继续", "进行",
    "用 AI ", "用AI", "使用 AI ", "使用AI", "关于", "我的", "高中", "初中", "大学", "最近", "日常",
    "手绘", "预制",
)
private val BottleTrailingRegexes = listOf(
    Regex("前?的?(经历|故事|习惯|偏好|想法|体验|问候|陪伴|过程|记录|计划|安排|感受|方式|问题|风格).*$"),
    Regex("(初版|版本|功能|内容|描述|习惯|经历)$"),
)
private val BottleLeadingVerbs = setOf(
    '写', '做', '用', '看', '买', '学', '读', '听', '画', '记', '聊', '发', '拍',
    '练', '跑', '睡', '穿', '戴', '带', '选', '试', '换', '调', '配', '设', '存',
    '删', '找', '查', '去', '来', '玩', '开', '关', '建', '改', '吃', '喝', '打',
)

/**
 * 将记忆主题浓缩为瓶口命名牌上的单个纯名词（去动词，2~4 个字或 1 个短词）。
 *
 * 例：
 * - `"高中写日记的经历"` -> `"日记"`
 * - `"偏好使用预制模板辅助描述"` -> `"模板"`
 * - `"用 AI 做 App 初版并通过实际使用迭代"` -> `"App"`
 * - `"晚安前的问候与陪伴"` -> `"晚安"`
 * - `"保持每日按时打卡"` -> `"打卡"`
 * - `"偏爱手绘蜡笔与暖纸手账风格"` -> `"蜡笔"`
 */
internal fun extractBottleKeyword(
    topic: String,
    content: String,
    category: String = "",
): String {
    val raw = topic.trim().ifBlank { content.trim() }
    if (raw.isEmpty()) return fallbackCategoryWord(category)

    var cleaned = raw
        .replace(BottleKeywordPunctuation, " ")
        .replace(BottleKeywordWhitespace, " ")
        .trim()

    // 取核心前半句，切掉并列与补充说明
    cleaned = cleaned.split(BottleKeywordSeparator).first().trim()

    // 1. 去掉叙事/时间/动宾前缀短语
    var changed = true
    while (changed) {
        changed = false
        for (prefix in BottleLeadingPhrases) {
            if (cleaned.startsWith(prefix, ignoreCase = true) && cleaned.length >= prefix.length + 2) {
                cleaned = cleaned.drop(prefix.length).trim()
                changed = true
                break
            }
        }
    }

    // 2. 去掉常见抽象尾巴（如「的经历」「前的问候」「初版」「风格」）
    for (rx in BottleTrailingRegexes) {
        val candidate = cleaned.replace(rx, "").trim()
        if (candidate.length >= 2 && !(cleaned.length == 4 && cleaned.endsWith("计划"))) cleaned = candidate
    }

    // 3. 若仍含「的」，优先取中心名词部分（通常在「的」后，或取 2~3 字纯名词侧）
    if ('的' in cleaned && cleaned.length > 3) {
        val parts = cleaned.split('的').map(String::trim).filter { it.isNotEmpty() }
        val best = parts.lastOrNull { it.length in 2..4 } ?: parts.firstOrNull { it.length in 2..4 } ?: cleaned
        cleaned = best
    }

    // 4. 剥离单个领头动词（如「写日记」->「日记」、「做 App」->「App」、「画手账」->「手账」），确保落到名词
    while (cleaned.length >= 3 && cleaned[0] in BottleLeadingVerbs && !cleaned.startsWith("睡眠") && !cleaned.startsWith("学习")) {
        val rest = cleaned.substring(1).trim()
        if (rest.length >= 2) {
            cleaned = rest
        } else {
            break
        }
    }

    val compact = cleaned.replace(BottleKeywordWhitespace, " ").trim()
    if (compact.isEmpty()) return fallbackCategoryWord(category)

    val hasCjk = compact.any { it.code in 0x4E00..0x9FFF }
    return if (hasCjk) {
        compact.replace(" ", "").take(4)
    } else {
        compact.split(' ').firstOrNull { it.isNotEmpty() }?.take(8) ?: fallbackCategoryWord(category)
    }
}

private fun fallbackCategoryWord(category: String): String = when (category) {
    "preference" -> "偏好"
    "profile" -> "资料"
    "goal" -> "目标"
    "agreement" -> "约定"
    else -> "记忆"
}

/** 地平线离海域顶边的距离（上方是天空）。 */
internal val SeaHorizon = 30.dp

/** 瓶前小浪画布在水线以上 / 以下各留的高度（浪尖、卷浪、水珠与浪身都落在这个范围里）。 */
private val WakeAbove = 16.dp
private val WakeBelow = 26.dp

/** 一只漂流瓶在海域里的落点（dp，相对海域左上角）：瓶子本身按它摆放，海面涌浪按它避让，瓶前小浪按它画。 */
internal class BottleSpot(
    val memory: ZineMemoryItem,
    val rowIdx: Int,
    val globalIdx: Int,
    val left: Dp,
    val top: Dp,
    val baseTilt: Float,
    val tagOnRight: Boolean,
    /** 瓶身中心 x。 */
    val centerX: Dp,
    /** 这只瓶子的水线（每只略有高低，彼此连不成一条线）。 */
    val waterY: Dp,
)

/** 随性不对称的散落分布（故意打散上下错位，避免排队感）。 */
private fun layoutBottleSpots(
    rows: List<List<ZineMemoryItem>>,
    seaW: Dp,
    slotW: Dp,
    seaTopSky: Dp,
    rowBandHeight: Dp,
): List<BottleSpot> {
    val spots = ArrayList<BottleSpot>()
    rows.forEachIndexed { rowIdx, rowMemories ->
        val bandTop = seaTopSky + rowBandHeight * rowIdx
        val centerFracs = when (rowMemories.size) {
            1 -> listOf(0.50f)
            2 -> if (rowIdx % 2 == 0) listOf(0.28f, 0.74f) else listOf(0.25f, 0.71f)
            else -> if (rowIdx % 2 == 0) listOf(0.16f, 0.50f, 0.85f) else listOf(0.18f, 0.47f, 0.83f)
        }
        rowMemories.forEachIndexed { colIdx, mem ->
            val globalIdx = rowIdx * 3 + colIdx
            val yJitter = when (globalIdx % 6) {
                0 -> 7.dp
                1 -> (-6).dp
                2 -> 10.dp
                3 -> (-4).dp
                4 -> 9.dp
                else -> (-2).dp
            }
            val baseTilt = when (globalIdx % 6) {
                0 -> -13f
                1 -> 10f
                2 -> -9f
                3 -> 14f
                4 -> -11f
                else -> 8f
            }
            val left = (seaW * centerFracs[colIdx] - slotW / 2f).coerceIn(2.dp, (seaW - slotW - 2.dp).coerceAtLeast(2.dp))
            val top = (bandTop + yJitter).coerceAtLeast(10.dp)
            val tagOnRight = colIdx != rowMemories.lastIndex || rowMemories.size == 1
            spots += BottleSpot(
                memory = mem,
                rowIdx = rowIdx,
                globalIdx = globalIdx,
                left = left,
                top = top,
                baseTilt = baseTilt,
                tagOnRight = tagOnRight,
                // 与 DriftBottleItem 里瓶身画布的偏移一致
                centerX = left + slotW / 2f + if (tagOnRight) (-20).dp else 20.dp,
                waterY = top + (76f + 5f * unitNoise(globalIdx * 1.7f, 0.3f, 977)).dp,
            )
        }
    }
    return spots
}

/**
 * 周刊第 3 页「本周新增长期记忆」蜡笔手绘漂流瓶海域：
 * - 海面用蓝色蜡笔大面积来回横涂（笔触本身随涌浪起伏），纸齿处露出底纸、上浅下深；
 *   整片水面铺满一排排错落的长涌浪（远小近大），浪下压暗、部分浪顶一笔白；远景有海鸥 / 弯月星星；
 * - 每条记忆装在色彩、瓶型与花纹各异的漂流瓶里：瓶身来回涂色、背光面压暗、高光处留白，
 *   轮廓由几笔错位复描而成；瓶口麻绳系着纸质命名牌，只写 1 个名词；
 * - 每只瓶子身前各有一道拍着瓶身的小浪，两侧荡开涟漪；点击漂流瓶，从瓶口展开写有这条记忆的信纸。
 *
 * 蜡笔画只在首次绘制时计算：各块画布用离屏图层缓存；漂浮摆动只在 graphicsLayer 里读取动画值，
 * 每帧只改图层的位移与旋转，不重组也不重画。
 */
@Composable
internal fun ZineMemoryDriftSea(
    memories: List<ZineMemoryItem>,
    onOpenLetter: (memory: ZineMemoryItem, mouthOnScreen: Offset) -> Unit,
    modifier: Modifier = Modifier,
    animateSea: Boolean = true,
) {
    val colors = LocalChatColors.current
    val isDark = LocalIsDarkTheme.current
    val inPreview = LocalInspectionMode.current

    val bobPhase: State<Float>? = if (!animateSea || inPreview || !rememberMotionEnabled()) {
        null
    } else {
        val transition = rememberInfiniteTransition(label = "driftSeaBob")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 4400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bobPhase",
        )
    }

    val rows = remember(memories) {
        when (memories.size) {
            0 -> emptyList()
            1, 2, 3 -> listOf(memories)
            4 -> listOf(memories.take(2), memories.drop(2))
            else -> memories.chunked(3)
        }
    }

    val rowBandHeight = 122.dp
    val seaTopSky = 34.dp
    val seaBottomPad = 24.dp
    val totalHeight: Dp = (seaTopSky + rowBandHeight * rows.size + seaBottomPad).coerceAtLeast(188.dp)
    val seaSeed = remember(memories) { abs(memories.joinToString("|") { it.id }.hashCode()) + 17 }
    // 蜡笔画在纸上：海水的颜色全靠笔触涂出来，纸齿留白处露出的就是这张底纸
    val paperBase = if (isDark) Color(0xFF19222C) else Color(0xFFFBF7EE)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(totalHeight)
            .hardShadow(SeaFrameShape, offsetX = 2.dp, offsetY = 3.dp)
            .clip(SeaFrameShape)
            .background(paperBase)
            .crayonBorder(
                shape = SeaFrameShape,
                color = colors.crayonLine.copy(alpha = if (isDark) 0.58f else 0.68f),
                width = 1.5.dp,
                seed = 73,
            ),
    ) {
        val seaW = maxWidth
        val bottleSlotW = (seaW / 3f).coerceIn(92.dp, 118.dp)
        val spots = remember(rows, seaW) { layoutBottleSpots(rows, seaW, bottleSlotW, seaTopSky, rowBandHeight) }

        // ── 第 1 层：蜡笔横涂海面 + 满海错落的涌浪（避开瓶子）+ 远景海鸥 / 弯月星星 ──
        ZineCrayonCanvas(modifier = Modifier.fillMaxSize()) {
            drawCrayonSeaBackdrop(isDark = isDark, seed = seaSeed, spots = spots)
        }

        // ── 第 2 & 3 层：按海域前后层次放漂流瓶，再给这一排每只瓶子画上身前的小浪与涟漪 ──
        rows.indices.forEach { rowIdx ->
            val rowSpots = remember(spots, rowIdx) { spots.filter { it.rowIdx == rowIdx } }

            rowSpots.forEach { spot ->
                val mem = spot.memory
                val keyword = remember(mem.id, mem.topic, mem.content, mem.category) {
                    extractBottleKeyword(mem.topic, mem.content, mem.category)
                }
                DriftBottleItem(
                    keyword = keyword,
                    pinned = mem.pinned,
                    style = driftBottleStyleFor(spot.globalIdx, isDark),
                    seed = seaSeed + spot.globalIdx * 37 + 11,
                    isDark = isDark,
                    baseTiltDeg = spot.baseTilt,
                    bobPhase = bobPhase,
                    bobIndex = spot.globalIdx,
                    tagOnRight = spot.tagOnRight,
                    contentDesc = mem.topic.ifBlank { keyword },
                    onClick = { mouth -> onOpenLetter(mem, mouth) },
                    modifier = Modifier
                        .offset(x = spot.left, y = spot.top)
                        .width(bottleSlotW)
                        .height(106.dp),
                )
            }

            // 瓶前小浪只占这一排水线附近一窄条；浪与浪之间留着空，不再连成横贯海面的浪带
            if (rowSpots.isNotEmpty()) {
                val wakeTop = rowSpots.minOf { it.waterY } - WakeAbove
                val wakeBottom = rowSpots.maxOf { it.waterY } + WakeBelow
                ZineCrayonCanvas(
                    modifier = Modifier
                        .offset(y = wakeTop)
                        .fillMaxWidth()
                        .height(wakeBottom - wakeTop),
                ) {
                    val originY = wakeTop.toPx()
                    val horizon = SeaHorizon.toPx()
                    val seaH = totalHeight.toPx()
                    rowSpots.forEach { spot ->
                        val waterY = spot.waterY.toPx()
                        drawCrayonBottleWake(
                            centerX = spot.centerX.toPx(),
                            waterY = waterY - originY,
                            depth = ((waterY - horizon) / (seaH - horizon)).coerceIn(0f, 1f),
                            seed = seaSeed + spot.globalIdx * 53 + 29,
                            isDark = isDark,
                        )
                    }
                }
            }
        }
    }
}
