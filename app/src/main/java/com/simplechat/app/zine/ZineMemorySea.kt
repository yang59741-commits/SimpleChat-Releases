package com.simplechat.app.zine

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.ui.common.CrayonNoise
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class DriftBottleShape { CLASSIC, PLUMP, SLENDER, POTION, TEARDROP, JAR }
internal enum class DriftBottlePattern { SCROLL_RIBBON, STAR_DOTS, TWINE_STRIPES, WAX_FLOWER, WAVE_SCALLOP, LATTICE_MOON }

private data class DriftBottleStyle(
    val shape: DriftBottleShape,
    val pattern: DriftBottlePattern,
    val glassLight: Color,
    val glassDeep: Color,
    val accent: Color,
    val tagTint: Color,
)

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
private val SeaHorizon = 30.dp

/** 瓶前小浪画布在水线以上 / 以下各留的高度（浪尖、卷浪、水珠与浪身都落在这个范围里）。 */
private val WakeAbove = 16.dp
private val WakeBelow = 26.dp

/** 命名牌四周给手绘边线冒头留的余量。 */
private val TagBleed = 3.dp

/** 一只漂流瓶在海域里的落点（dp，相对海域左上角）：瓶子本身按它摆放，海面涌浪按它避让，瓶前小浪按它画。 */
private class BottleSpot(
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

/** 漂浮摆动的相位曲线：每只瓶子错开一点，此起彼伏。 */
private fun bobWave(phase: Float, index: Int): Float = sin(((phase + index * 0.27f) * PI).toFloat())

@Composable
private fun DriftBottleItem(
    keyword: String,
    pinned: Boolean,
    style: DriftBottleStyle,
    seed: Int,
    isDark: Boolean,
    baseTiltDeg: Float,
    bobPhase: State<Float>?,
    bobIndex: Int,
    tagOnRight: Boolean,
    contentDesc: String,
    onClick: (mouthOnScreen: Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ink = if (isDark) BottleInkNight else BottleInkDay
    val tagAnchorDp = 30.dp
    val bottleCoordinates = remember { mutableStateOf<LayoutCoordinates?>(null) }

    Box(
        modifier = modifier
            .graphicsLayer {
                translationY = if (bobPhase == null) 0f else bobWave(bobPhase.value, bobIndex) * 2.5.dp.toPx()
            }
            .semantics { contentDescription = contentDesc }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = {
                    // 瓶口在 64×92 画布的 (32, 21)，点击时再换算，计入此刻的旋转和浮动。
                    val mouth = bottleCoordinates.value?.takeIf { it.isAttached }?.let {
                        it.localToScreen(Offset(it.size.width / 2f, it.size.height * 21f / 92f))
                    }
                    onClick(mouth ?: Offset.Unspecified)
                },
            ),
    ) {
        // 瓶身只画一次，摆动时只改旋转角。
        ZineCrayonCanvas(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(x = if (tagOnRight) (-20).dp else 20.dp, y = (-2).dp)
                .size(width = 56.dp, height = 80.dp)
                .graphicsLayer {
                    rotationZ = baseTiltDeg + if (bobPhase == null) 0f else bobWave(bobPhase.value, bobIndex) * 2.1f
                }
                .onGloballyPositioned { bottleCoordinates.value = it },
        ) {
            drawCrayonDriftBottle(style = style, seed = seed, ink = ink, isDark = isDark)
        }

        // 瓶口系向命名牌穿绳孔的麻绳：一笔带压力起伏的蜡笔线，中段微微下垂
        Canvas(modifier = Modifier.fillMaxSize()) {
            val neckX = if (tagOnRight) size.width * 0.5f - 18.dp.toPx() else size.width * 0.5f + 18.dp.toPx()
            val neckY = size.height - 58.dp.toPx()
            val eyeletX = if (tagOnRight) {
                tagAnchorDp.toPx() + 4.6.dp.toPx()
            } else {
                size.width - tagAnchorDp.toPx() - 4.6.dp.toPx()
            }
            val eyeletY = 17.dp.toPx()
            val sag = if (tagOnRight) (-3).dp.toPx() else 3.dp.toPx()
            val cord = Path().apply {
                moveTo(neckX, neckY)
                quadraticTo((neckX + eyeletX) * 0.5f + sag, neckY + 2.dp.toPx(), eyeletX, eyeletY)
            }
            crayonStroke(
                cord, 1.3.dp.toPx(), ink.twine, seed + 5,
                wobble = 0.45.dp.toPx(), taper = 3.dp.toPx(), minTaper = 0.45f,
            )
        }

        // 瓶口手绘纸质命名牌（纯名词）
        BottleNeckTag(
            keyword = keyword,
            pinned = pinned,
            seed = seed + 13,
            ink = ink,
            isDark = isDark,
            eyeletOnLeft = tagOnRight,
            modifier = Modifier
                .align(if (tagOnRight) Alignment.TopStart else Alignment.TopEnd)
                .offset(
                    x = if (tagOnRight) tagAnchorDp - TagBleed else -tagAnchorDp + TagBleed,
                    y = 6.dp - TagBleed,
                )
                .rotate(if (tagOnRight) -5f else 5f),
        )
    }
}

@Composable
private fun BottleNeckTag(
    keyword: String,
    pinned: Boolean,
    seed: Int,
    ink: BottleInk,
    isDark: Boolean,
    eyeletOnLeft: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        // 只缓存蜡笔底纸；字留在图层外，随牌子旋转时仍按矢量字形绘制，不被重采样糊掉
        ZineCrayonCanvas(modifier = Modifier.matchParentSize()) {
            drawCrayonNameTag(pinned = pinned, seed = seed, ink = ink, isDark = isDark, eyeletOnLeft = eyeletOnLeft)
        }

        Row(
            modifier = Modifier
                .padding(TagBleed)
                .padding(
                    start = if (eyeletOnLeft) 10.dp else 6.dp,
                    end = if (eyeletOnLeft) 6.dp else 10.dp,
                    top = 3.dp,
                    bottom = 3.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (pinned) {
                // 珍藏星画在底下的蜡笔画布里，这里只占位
                Spacer(Modifier.size(8.dp))
                Spacer(Modifier.width(2.dp))
            }
            Text(
                text = keyword,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 12.sp,
                ),
                color = ink.tagInk,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ══════════════════════════════════════════════════════════
//  调色：日间 / 夜间两盒蜡笔
// ══════════════════════════════════════════════════════════

private class SeaInk(
    val waterLight: Color,
    val waterMid: Color,
    val waterDeep: Color,
    val waterAlpha: Float,
    val bandFill: Color,
    val horizon: Color,
    val waveMark: Color,
    val crest: Color,
    val foam: Color,
    val sky: Color,
    val moon: Color,
    val star: Color,
    val gull: Color,
)

private val SeaInkDay = SeaInk(
    waterLight = Color(0xFF8FCAE3),
    waterMid = Color(0xFF66ACCE),
    waterDeep = Color(0xFF3F86B0),
    waterAlpha = 0.92f,
    bandFill = Color(0xFF7FC0DC),
    horizon = Color(0xFF4F8FB4),
    waveMark = Color(0xFF3F80A8),
    crest = Color(0xFF2A6890),
    foam = Color.White,
    sky = Color(0xFFD9EEF5),
    moon = Color(0xFFF3D98E),
    star = Color(0xFFF5E2A8),
    gull = Color(0xFF55798C),
)

private val SeaInkNight = SeaInk(
    waterLight = Color(0xFF2B4A63),
    waterMid = Color(0xFF23405A),
    waterDeep = Color(0xFF1B3349),
    waterAlpha = 0.95f,
    bandFill = Color(0xFF2A4963),
    horizon = Color(0xFF7FA9C4),
    waveMark = Color(0xFF86B4D1),
    crest = Color(0xFF9CC6DE),
    foam = Color(0xFFD6EBF5),
    sky = Color(0xFF26374A),
    moon = Color(0xFFF3D98E),
    star = Color(0xFFF5E2A8),
    gull = Color(0xFF9FB9C9),
)

private class BottleInk(
    val outline: Color,
    val scroll: Color,
    val scrollLine: Color,
    val script: Color,
    val corkLight: Color,
    val corkDeep: Color,
    val twine: Color,
    val tagBg: Color,
    val tagLine: Color,
    val tagInk: Color,
    val pin: Color,
)

private val BottleInkDay = BottleInk(
    outline = Color(0xFF4A3427),
    scroll = Color(0xFFFFF6DF),
    scrollLine = Color(0xFFB98F62),
    script = Color(0xFF9A7A5A),
    corkLight = Color(0xFFE0B47E),
    corkDeep = Color(0xFFB07A45),
    twine = Color(0xFF8A6744),
    tagBg = Color(0xFFFFF6E2),
    tagLine = Color(0xFF4A3427),
    tagInk = Color(0xFF3D2E23),
    pin = Color(0xFFD68D24),
)

/** 夜间是深色纸上的浅色蜡笔：轮廓改用米白描线，像在黑卡纸上画画。 */
private val BottleInkNight = BottleInk(
    outline = Color(0xFFE8DCC6),
    scroll = Color(0xFFEADCBF),
    scrollLine = Color(0xFFB08A62),
    script = Color(0xFF8A6A4C),
    corkLight = Color(0xFFC99A66),
    corkDeep = Color(0xFF8E6238),
    twine = Color(0xFFD7BD94),
    tagBg = Color(0xFF3A3029),
    tagLine = Color(0xFFE8DCC6),
    tagInk = Color(0xFFF6ECDD),
    pin = Color(0xFFF0BE62),
)

/** 卷轴上的三行"字迹"：x0, y, x1（瓶身 64×92 网格）。 */
private val ScrollScript = arrayOf(floatArrayOf(28f, 50.5f, 36f), floatArrayOf(28f, 54.5f, 34.5f), floatArrayOf(28f, 66f, 35.5f))

/** 瓶颈两圈麻绳：左端 y、右端 y。 */
private val TwineWraps = arrayOf(floatArrayOf(27.2f, 26.6f), floatArrayOf(30.2f, 29.9f))

/** 软木塞上的小凹点。 */
private val CorkPits = arrayOf(floatArrayOf(29f, 12f), floatArrayOf(34.5f, 11f), floatArrayOf(31.5f, 16.5f), floatArrayOf(35.5f, 16f))

/** 夜空小星：横向比例、相对地平线的纵向比例、半径 dp。 */
private val NightStars = arrayOf(
    floatArrayOf(0.12f, 0.42f, 2.6f),
    floatArrayOf(0.30f, 0.62f, 2.0f),
    floatArrayOf(0.62f, 0.34f, 2.4f),
    floatArrayOf(0.72f, 0.70f, 1.7f),
    floatArrayOf(0.45f, 0.22f, 1.5f),
)

/** 日间海鸥：横向比例、y dp、半翼展 dp。 */
private val DayGulls = arrayOf(floatArrayOf(0.13f, 13f, 6.5f), floatArrayOf(0.21f, 20f, 4.8f), floatArrayOf(0.84f, 12f, 6f))

// ══════════════════════════════════════════════════════════
//  海面
// ══════════════════════════════════════════════════════════

private fun DrawScope.drawCrayonSeaBackdrop(
    isDark: Boolean,
    seed: Int,
    spots: List<BottleSpot>,
) {
    val ink = if (isDark) SeaInkNight else SeaInkDay
    val w = size.width
    val h = size.height
    val horizon = SeaHorizon.toPx()
    val edge = 2.5.dp.toPx()
    // 底色笔触整片随涌浪起伏：近地平线处轻、越往下越明显
    val swell = ScribbleSwell(ampTop = 1.2.dp.toPx(), ampBottom = 2.8.dp.toPx(), scaleU = 24.dp.toPx(), scaleV = 30.dp.toPx())

    // 1. 天空：零星几笔淡色斜涂，大半留给纸面
    crayonLayer(CrayonTooth.Light.onPaper(isDark), alpha = if (isDark) 0.75f else 0.8f) {
        for (i in 0 until 9) {
            val x = unitNoise(i * 1.7f, seed * 0.11f, seed + 301) * w
            val y = 4.dp.toPx() + unitNoise(i * 2.3f, seed * 0.17f, seed + 307) * (horizon - 10.dp.toPx())
            val len = (14f + 26f * unitNoise(i * 0.9f, seed * 0.2f, seed + 311)).dp.toPx()
            val stroke = Path().apply {
                moveTo(x - len / 2f, y + 1.5.dp.toPx())
                lineTo(x + len / 2f, y - 1.5.dp.toPx())
            }
            crayonStroke(stroke, 3.2.dp.toPx(), ink.sky, seed + 320 + i, taper = 5.dp.toPx(), minTaper = 0.25f)
        }
    }

    // 2. 水体底色：大面积横向来回涂，左右两侧留出参差的纸边
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = ink.waterAlpha) {
        val region = Path().apply {
            for (i in 0..12) {
                val x = (i / 12f * w).coerceIn(edge, w - edge)
                val y = horizon + CrayonNoise.sample(i * 0.8f, seed * 0.13f, seed + 331) * 2.5.dp.toPx()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            lineTo(w - edge, h - 2.dp.toPx())
            lineTo(edge, h - 2.dp.toPx())
            close()
        }
        crayonScribbleFill(
            region, ink.waterLight, angleDeg = -4f, spacing = 3.1.dp.toPx(), width = 4.dp.toPx(), seed = seed + 341,
            extend = 2.2.dp.toPx(), wobble = 0.9.dp.toPx(), passAlphaMin = 0.62f, swell = swell,
        )
    }

    // 3. 深水：下半部分再叠一层（上缘参差），海面上浅下深
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = 0.9f) {
        val topY = horizon + (h - horizon) * 0.42f
        val region = Path().apply {
            for (i in 0..10) {
                val x = edge + i / 10f * (w - edge * 2f)
                val y = topY + CrayonNoise.sample(i * 0.9f, seed * 0.21f, seed + 345) * 14.dp.toPx()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            lineTo(w - edge, h - 2.dp.toPx())
            lineTo(edge, h - 2.dp.toPx())
            close()
        }
        crayonScribbleFill(
            region, ink.waterMid, angleDeg = -3f, spacing = 3.4.dp.toPx(), width = 3.6.dp.toPx(), seed = seed + 347,
            extend = 3.dp.toPx(), wobble = 0.9.dp.toPx(), passAlphaMin = 0.25f, passAlphaMax = 0.75f, skip = 0.12f,
            swell = swell,
        )
    }

    // 4. 满海涌浪：一排排错落的长浪线（远小近大），浪下压暗、部分浪顶一笔白；瓶身背后与瓶前小浪处留空
    drawSeaSwells(buildSeaSwells(horizon, seed, SwellBlockers(this, spots)), seed, isDark, ink)

    // 5. 地平线（分三笔，笔间留缝）
    crayonLayer(CrayonTooth.Heavy.onPaper(isDark), alpha = 0.9f) {
        val horizonPts = FloatArray(34)
        for (i in 0..16) {
            horizonPts[2 * i] = 4.dp.toPx() + i / 16f * (w - 8.dp.toPx())
            horizonPts[2 * i + 1] = horizon + CrayonNoise.sample(i * 0.6f, seed * 0.19f, seed + 371) * 1.6.dp.toPx()
        }
        val line = polylinePath(horizonPts).flatContours(0.5.dp.toPx()).firstOrNull()
        if (line != null) {
            for (k in 0 until 3) {
                val a = line.length * k / 3f - if (k == 0) 0f else 3.dp.toPx()
                val b = line.length * (k + 1) / 3f - (4f + 6f * unitNoise(k.toFloat(), seed * 0.3f, seed + 373)).dp.toPx()
                crayonRibbon(
                    line.sampleArc(a, b, 0.9.dp.toPx()), 1.25.dp.toPx(), ink.horizon, seed + 380 + k,
                    taper = 6.dp.toPx(), minTaper = 0.2f,
                )
            }
        }
    }

    // 6. 远景：日间海鸥；夜间弯月与十字小星
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = 0.95f) {
        if (isDark) {
            val mx = w * 0.86f
            val my = 16.dp.toPx()
            val mr = 7.5.dp.toPx()
            val crescent = Path().apply {
                for (i in 0..20) {
                    val a = (-PI * 0.62 + i / 20.0 * PI * 1.24).toFloat()
                    val x = mx - cos(a) * mr * 0.95f
                    val y = my + sin(a) * mr
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                for (i in 20 downTo 0) {
                    val a = (-PI * 0.62 + i / 20.0 * PI * 1.24).toFloat()
                    lineTo(mx - cos(a) * mr * 0.38f - 1.2.dp.toPx(), my + sin(a) * mr * 0.86f)
                }
                close()
            }
            crayonScribbleFill(
                crescent, ink.moon, angleDeg = -60f, spacing = 1.3.dp.toPx(), width = 1.7.dp.toPx(), seed = seed + 601,
                extend = 0.5.dp.toPx(),
            )
            crayonClosedOutline(crescent, 1.1.dp.toPx(), ink.moon, seed + 607, strokes = 2)
            NightStars.forEachIndexed { i, star ->
                val x = w * star[0]
                val y = horizon * star[1]
                val r = star[2].dp.toPx()
                val across = Path().apply {
                    moveTo(x - r, y)
                    lineTo(x + r, y)
                }
                val down = Path().apply {
                    moveTo(x, y - r)
                    lineTo(x, y + r)
                }
                crayonStroke(across, 0.9.dp.toPx(), ink.star, seed + 620 + i, wobble = 0.15.dp.toPx(), taper = 1.5.dp.toPx(), minTaper = 0.3f)
                crayonStroke(down, 0.9.dp.toPx(), ink.star, seed + 630 + i, wobble = 0.15.dp.toPx(), taper = 1.5.dp.toPx(), minTaper = 0.3f)
            }
        } else {
            DayGulls.forEachIndexed { i, gull ->
                val x = w * gull[0]
                val y = gull[1].dp.toPx()
                val s = gull[2].dp.toPx()
                val wings = Path().apply {
                    moveTo(x - s, y + s * 0.1f)
                    quadraticTo(x - s * 0.5f, y - s * 0.62f, x, y + s * 0.12f)
                    quadraticTo(x + s * 0.48f, y - s * 0.55f, x + s, y - s * 0.02f)
                }
                crayonStroke(wings, 1.3.dp.toPx(), ink.gull, seed + 640 + i, wobble = 0.2.dp.toPx(), taper = 2.5.dp.toPx(), minTaper = 0.3f)
            }
        }
    }
}

/** 一节浪峰：起止 x / 两端 y、浪高、前倾比例，以及给本节取样用的噪声值 [n]。 */
private class WaveHump(
    val x0: Float,
    val x1: Float,
    val y0: Float,
    val y1: Float,
    val lift: Float,
    val lean: Float,
    val n: Float,
)

/** 一段长涌浪线：折线点 x0,y0,x1,y1…；[t] 为远近（0 = 地平线，1 = 海域底边），[amp] 浪高，[lam] 波长。 */
private class SeaSwell(val pts: FloatArray, val t: Float, val amp: Float, val lam: Float)

/** 可增长的折线点表。 */
private class FloatPoints {
    private var data = FloatArray(128)
    var size = 0
        private set

    fun add(x: Float, y: Float) {
        if (size + 2 > data.size) data = data.copyOf(data.size * 2)
        data[size++] = x
        data[size++] = y
    }

    fun clear() {
        size = 0
    }

    fun toArray(): FloatArray = data.copyOf(size)
}

/** 涌浪的避让区：瓶身背后，以及瓶前小浪与两侧涟漪所在的一圈（px）。 */
private class SwellBlockers(density: Density, spots: List<BottleSpot>) {
    private val data = FloatArray(spots.size * 3).also { out ->
        with(density) {
            spots.forEachIndexed { i, spot ->
                out[3 * i] = spot.centerX.toPx()
                out[3 * i + 1] = spot.top.toPx()
                out[3 * i + 2] = spot.waterY.toPx()
            }
        }
    }
    private val bodyHalfW = with(density) { 21.dp.toPx() }
    private val bodyTopPad = with(density) { 20.dp.toPx() }
    private val ringRx = with(density) { 54.dp.toPx() }
    private val ringRy = with(density) { 17.dp.toPx() }
    private val ringDrop = with(density) { 4.dp.toPx() }

    fun blocked(x: Float, y: Float): Boolean {
        var i = 0
        while (i < data.size) {
            val dx = x - data[i]
            val waterY = data[i + 2]
            if (abs(dx) < bodyHalfW && y > data[i + 1] + bodyTopPad && y < waterY) return true
            val ex = dx / ringRx
            val ey = (y - waterY - ringDrop) / ringRy
            if (ex * ex + ey * ey < 1f) return true
            i += 3
        }
        return false
    }
}

/**
 * 满海涌浪：自远而近一排排（越近波长越长、浪越高、排距越宽），每排断成长短不一的几段，段间留空、排与排错开；
 * 浪形浪顶圆阔、浪谷收窄（∩∩，与瓶前小浪同一种画法），沿途波长与浪高随噪声缓缓变化，不是等距正弦；
 * 碰到瓶身与瓶前小浪的范围就断开。
 */
private fun DrawScope.buildSeaSwells(horizon: Float, seed: Int, blockers: SwellBlockers): List<SeaSwell> {
    val w = size.width
    val h = size.height
    val ds = 1.2.dp.toPx()
    val twoPi = 2f * PI.toFloat()
    val swells = ArrayList<SeaSwell>()
    val buf = FloatPoints()
    var y = horizon + 8.dp.toPx()
    var k = 0
    while (y < h - 6.dp.toPx()) {
        val t = ((y - horizon) / (h - horizon)).coerceIn(0f, 1f)
        val lam = (22f + 38f * t).dp.toPx() * (0.85f + 0.3f * unitNoise(k * 1.37f, seed * 0.11f, seed + 701))
        val amp = (1.1f + 2.5f * t).dp.toPx()
        var x = -lam * 1.5f * unitNoise(k * 2.71f, seed * 0.07f, seed + 703)
        var r = 0
        while (x < w) {
            val len = lam * (0.8f + 1.5f * unitNoise(k * 3.1f + r * 1.7f, seed * 0.13f, seed + 707))
            val phase = unitNoise(k * 1.9f + r * 2.3f, seed * 0.19f, seed + 711) * twoPi
            val yOff = CrayonNoise.sample(k * 0.7f + r * 1.3f, seed * 0.17f, seed + 713) * 2.5.dp.toPx()
            val ampR = amp * (0.75f + 0.5f * unitNoise(k * 1.1f + r * 0.9f, seed * 0.37f, seed + 715))
            val q = 0.42f + 0.2f * unitNoise(k * 0.7f + r * 2.9f, seed * 0.41f, seed + 721)
            val sid = k * 7.3f + r * 3.1f
            var theta = phase
            var s = 0f
            buf.clear()
            while (s <= len) {
                val local = 1f + 0.28f * CrayonNoise.sample(s / (lam * 1.1f), sid, seed + 723)
                val a = ampR * (0.65f + 0.7f * unitNoise(s / (lam * 1.4f), sid, seed + 727))
                val px = x + s + lam / twoPi * q * sin(theta)
                val py = y + yOff - a * cos(theta)
                if (blockers.blocked(px, py)) {
                    if (buf.size >= 16) swells += SeaSwell(buf.toArray(), t, ampR, lam)
                    buf.clear()
                } else {
                    buf.add(px, py)
                }
                theta += twoPi / lam * local * ds
                s += ds
            }
            if (buf.size >= 16) swells += SeaSwell(buf.toArray(), t, ampR, lam)
            x += len + lam * (0.7f + 1.8f * unitNoise(k * 2.3f + r * 3.7f, seed * 0.23f, seed + 717))
            r++
        }
        y += (11f + 19f * t).dp.toPx() * (0.8f + 0.4f * unitNoise(k * 0.83f, seed * 0.29f, seed + 719))
        k++
    }
    return swells
}

/** 涌浪三层：浪下宽而淡的暗面 → 浪线（远处淡而细、近处深而粗）→ 部分浪顶一笔白。 */
private fun DrawScope.drawSeaSwells(swells: List<SeaSwell>, seed: Int, isDark: Boolean, ink: SeaInk) {
    crayonLayer(CrayonTooth.Light.onPaper(isDark), alpha = 0.6f) {
        swells.forEachIndexed { i, swell ->
            val n = swell.pts.size / 2
            val a = (n * 0.1f).toInt()
            val b = ceil(n * 0.9f).toInt().coerceAtMost(n)
            if (b - a < 2) return@forEachIndexed
            val drop = swell.amp + (1.8f + 1.5f * swell.t).dp.toPx()
            val shift = swell.lam * 0.06f
            val pts = FloatArray((b - a) * 2)
            for (j in a until b) {
                pts[(j - a) * 2] = swell.pts[2 * j] + shift
                pts[(j - a) * 2 + 1] = swell.pts[2 * j + 1] + drop
            }
            crayonRibbon(
                pts, (2.4f + 2.2f * swell.t).dp.toPx(), ink.waterMid, seed + 730 + i,
                wobble = 0.5.dp.toPx(), taper = 8.dp.toPx(), minTaper = 0.1f,
            )
        }
    }
    crayonLayer(CrayonTooth.Heavy.onPaper(isDark), alpha = 0.85f) {
        swells.forEachIndexed { i, swell ->
            crayonRibbon(
                swell.pts, (0.95f + 0.6f * swell.t).dp.toPx(),
                mixSrgb(ink.waterMid, ink.waveMark, (0.35f + swell.t * 1.1f).coerceIn(0f, 1f)), seed + 760 + i,
                wobble = 0.3.dp.toPx(), taper = (6f + 6f * swell.t).dp.toPx(), minTaper = 0.12f,
            )
        }
    }
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = if (isDark) 0.6f else 0.9f) {
        val capLift = 1.dp.toPx()
        swells.forEachIndexed { i, swell ->
            val n = swell.pts.size / 2
            val half = max(2, (swell.lam * 0.11f / 1.2.dp.toPx()).roundToInt())
            for (j in half until n - half) {
                val y = swell.pts[2 * j + 1]
                // 只在浪顶（局部最高点）落笔
                if (!(y <= swell.pts[2 * j - 1] && y < swell.pts[2 * j + 3])) continue
                if (unitNoise(i * 1.31f + j * 0.37f, seed * 0.31f, seed + 790) < 0.45f - 0.15f * swell.t) continue
                val pts = FloatArray((2 * half + 1) * 2)
                for (m in j - half..j + half) {
                    val o = (m - j + half) * 2
                    pts[o] = swell.pts[2 * m]
                    pts[o + 1] = swell.pts[2 * m + 1] + capLift
                }
                crayonRibbon(
                    pts, (1.1f + 0.7f * swell.t).dp.toPx(), ink.foam, seed + 800 + i * 5 + j,
                    wobble = 0.25.dp.toPx(), taper = 3.dp.toPx(), minTaper = 0.2f,
                )
            }
        }
    }
}

/** 一串浪峰连成的浪脊线。 */
private fun crestPath(humps: List<WaveHump>): Path = Path().apply {
    moveTo(humps[0].x0, humps[0].y0)
    for (h in humps) {
        val w = h.x1 - h.x0
        val top = min(h.y0, h.y1)
        cubicTo(h.x0 + w * h.lean * 0.55f, top - h.lift, h.x0 + w * (h.lean + 0.28f), top - h.lift * 0.9f, h.x1, h.y1)
    }
}

/** 顺着浪峰弧度、压在浪脊下方 [drop] 处的一笔（浪的背光面），取本节 [a]~[b] 一段。 */
private fun underCrestPath(h: WaveHump, a: Float, b: Float, drop: Float, liftK: Float): Path {
    val pts = FloatArray(18)
    for (s in 0..8) {
        val t = a + (b - a) * s / 8f
        pts[2 * s] = h.x0 + (h.x1 - h.x0) * t
        pts[2 * s + 1] = max(h.y0, h.y1) - h.lift * sin(PI.toFloat() * t) * liftK + drop
    }
    return polylinePath(pts)
}

/** 贴着浪脊内侧的一笔白（浪尖受光），取本节 [a]~[b] 一段。 */
private fun DrawScope.foamCapPath(h: WaveHump, a: Float, b: Float, below: Float): Path {
    val top = min(h.y0, h.y1)
    val pts = FloatArray(18)
    for (s in 0..8) {
        val t = a + (b - a) * s / 8f
        val bump = sin(PI.toFloat() * ((t - 0.02f) / 0.96f).coerceIn(0f, 1f))
        pts[2 * s] = h.x0 + (h.x1 - h.x0) * t
        pts[2 * s + 1] = top + (1f - bump) * 1.8.dp.toPx() - h.lift * bump * 0.74f + below
    }
    return polylinePath(pts)
}

/** 两色在 sRGB 下按比例混合（与实验台一致；Compose 自带的 lerp 走 Oklab，中间色会偏）。 */
private fun mixSrgb(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)

/**
 * 一只漂流瓶身前的小浪（[centerX] 瓶身中心、[waterY] 它的水线，都是本画布内的 px；[depth] 为水线远近 0~1）：
 * 三节浪峰，中间一节最高、正挡在瓶身前；浪身半透明横涂盖过瓶底，颜色随远近压暗、两端收进水里；
 * 浪脊分两笔画完，两侧各荡开两圈涟漪，浪顶点白、中间一节带小卷浪和水珠。
 */
private fun DrawScope.drawCrayonBottleWake(
    centerX: Float,
    waterY: Float,
    depth: Float,
    seed: Int,
    isDark: Boolean,
) {
    val ink = if (isDark) SeaInkNight else SeaInkDay
    fun n(i: Int): Float = unitNoise(i * 1.37f + 0.2f, seed * 0.13f, seed + 801)
    val left = (30f + 13f * n(1)).dp.toPx()
    val right = (30f + 13f * n(2)).dp.toPx()
    val centerOffset = (-5f + 10f * n(3)).dp.toPx()
    val centerW = (25f + 9f * n(4)).dp.toPx()
    val endDip = 2.5.dp.toPx()
    val xs = floatArrayOf(centerX - left, centerX + centerOffset - centerW / 2f, centerX + centerOffset + centerW / 2f, centerX + right)
    val ys = floatArrayOf(
        waterY + endDip,
        waterY + CrayonNoise.sample(1.7f, seed * 0.3f, seed + 809) * 1.3.dp.toPx(),
        waterY + CrayonNoise.sample(3.1f, seed * 0.3f, seed + 809) * 1.3.dp.toPx(),
        waterY + endDip,
    )
    val lifts = floatArrayOf((3.6f + 2.4f * n(5)).dp.toPx(), (8.2f + 2.8f * n(6)).dp.toPx(), (3.6f + 2.4f * n(7)).dp.toPx())
    val humps = List(3) { i -> WaveHump(xs[i], xs[i + 1], ys[i], ys[i + 1], lifts[i], 0.38f + 0.2f * n(8 + i), n(11 + i)) }
    val crest = crestPath(humps)
    val bodyDepth = (14f + 4f * n(14)).dp.toPx()
    val body = Path().apply {
        addPath(crest)
        for (i in 12 downTo 0) {
            val tt = i / 12f
            // sin(π) 在 Float 下是个极小的负数，先夹到 0 再开方，免得得到 NaN
            val s = sin(PI.toFloat() * tt).coerceAtLeast(0f).pow(0.75f)
            val noiseY = CrayonNoise.sample(i * 0.9f, seed * 0.2f, seed + 821) * 1.8.dp.toPx()
            lineTo(xs[0] + (xs[3] - xs[0]) * tt, waterY + endDip + s * (bodyDepth + noiseY))
        }
        close()
    }
    // 越往下海水越深：浪身跟着周围水色压暗，免得成了一块亮斑
    val bodyColor = mixSrgb(ink.bandFill, ink.waterMid, ((depth - 0.35f) * 1.2f).coerceIn(0f, 0.5f))

    // 1. 浪身半透明横涂 + 浪峰下的弧形暗笔
    crayonLayer(CrayonTooth.Medium.onPaper(isDark)) {
        crayonScribbleFill(
            body, bodyColor, angleDeg = -3f, spacing = 2.4.dp.toPx(), width = 3.1.dp.toPx(), seed = seed + 823,
            extend = 1.2.dp.toPx(), wobble = 0.5.dp.toPx(), passAlphaMin = 0.6f, passAlphaMax = 0.92f,
        )
        humps.forEachIndexed { i, h ->
            val reps = if (i == 1) 2 else 1
            for (rr in 1..reps) {
                val a = 0.14f + 0.12f * h.n
                val b = 0.86f - 0.12f * (1f - h.n) - (rr - 1) * 0.16f
                crayonStroke(
                    underCrestPath(h, a, b, (2.4f + 3f * rr).dp.toPx(), 0.8f), 1.5.dp.toPx(),
                    if (rr == 1) ink.waterMid else ink.waterDeep, seed + 830 + i * 3 + rr,
                    wobble = 0.4.dp.toPx(), taper = 5.dp.toPx(), minTaper = 0.2f,
                )
            }
        }
    }

    // 2. 浪脊：分两笔画完，两笔在接口处略错开
    crayonLayer(CrayonTooth.Heavy.onPaper(isDark), alpha = 0.95f) {
        val line = crest.flatContours(0.5.dp.toPx()).firstOrNull()
        if (line != null) {
            val total = line.length
            val cut = total * (0.38f + 0.24f * n(15))
            crayonRibbon(
                line.sampleArc(0f, cut + 2.dp.toPx(), 0.9.dp.toPx()), 1.7.dp.toPx(), ink.crest, seed + 841,
                taper = 7.dp.toPx(), minTaper = 0.15f, offset = -0.3.dp.toPx(),
            )
            crayonRibbon(
                line.sampleArc(cut - 2.5.dp.toPx(), total, 0.9.dp.toPx()), 1.7.dp.toPx(), ink.crest, seed + 843,
                taper = 7.dp.toPx(), minTaper = 0.15f, offset = 0.35.dp.toPx(),
            )
        }
    }

    // 3. 两侧各荡开两圈涟漪（压扁的椭圆弧，外圈更淡）
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = 0.85f) {
        for (side in intArrayOf(-1, 1)) {
            for (j in 0 until 2) {
                val rx = (if (side < 0) left else right) + (4f + 9f * j + 2f * n(16 + j)).dp.toPx()
                val ry = (3.4f + 2f * j).dp.toPx()
                val a0 = if (side > 0) -0.5f else PI.toFloat() - 0.62f
                val a1 = if (side > 0) 0.62f else PI.toFloat() + 0.5f
                val pts = FloatArray(22)
                for (s in 0..10) {
                    val a = a0 + (a1 - a0) * s / 10f
                    pts[2 * s] = centerX + cos(a) * rx
                    pts[2 * s + 1] = waterY + 1.5.dp.toPx() + sin(a) * ry
                }
                crayonStroke(
                    polylinePath(pts), (1.35f - 0.3f * j).dp.toPx(), ink.waveMark.copy(alpha = 1f - 0.3f * j),
                    seed + 850 + j * 2 + (if (side > 0) 1 else 0),
                    wobble = 0.25.dp.toPx(), taper = 3.dp.toPx(), minTaper = 0.2f,
                )
            }
        }
    }

    // 4. 浪顶点白，中间一节带小卷浪和水珠
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = if (isDark) 0.8f else 0.95f) {
        humps.forEachIndexed { i, h ->
            if (i != 1 && n(20 + i) < 0.4f) return@forEachIndexed
            val a = 0.14f + 0.1f * h.n
            val b = 0.56f + 0.2f * n(23 + i)
            crayonStroke(
                foamCapPath(h, a, b, 1.8.dp.toPx()), (if (i == 1) 2.3f else 1.6f).dp.toPx(), ink.foam, seed + 860 + i,
                wobble = 0.3.dp.toPx(), taper = 4.dp.toPx(), minTaper = 0.25f,
            )
        }
        val h = humps[1]
        val cx = h.x0 + (h.x1 - h.x0) * (h.lean + 0.1f)
        val cy = min(h.y0, h.y1) - h.lift * 0.74f
        val curl = Path().apply {
            moveTo(cx - 4.dp.toPx(), cy + 1.dp.toPx())
            quadraticTo(cx + 1.5.dp.toPx(), cy - 4.2.dp.toPx(), cx + 4.5.dp.toPx(), cy - 0.2.dp.toPx())
            quadraticTo(cx + 2.4.dp.toPx(), cy + 1.6.dp.toPx(), cx + 0.8.dp.toPx(), cy - 0.4.dp.toPx())
        }
        crayonStroke(curl, 1.2.dp.toPx(), ink.foam, seed + 870, wobble = 0.2.dp.toPx(), taper = 2.dp.toPx(), minTaper = 0.3f)
        crayonBlob(Offset(cx + 7.5.dp.toPx(), cy - 3.2.dp.toPx()), 0.9.dp.toPx(), ink.foam, seed + 871)
        crayonBlob(Offset(cx - 6.5.dp.toPx(), cy - 2.dp.toPx()), 0.7.dp.toPx(), ink.foam, seed + 872)
    }
}

// ══════════════════════════════════════════════════════════
//  漂流瓶与命名牌
// ══════════════════════════════════════════════════════════

/**
 * 一只蜡笔漂流瓶（64×92 网格按画布等比缩放），分四层：
 * 颜色（玻璃来回涂、背光面压暗、擦出高光留白、卷轴与木塞）→ 细节（卷轴描边与字迹、花纹、麻绳）
 * → 轮廓（瓶身三笔错位复描、木塞逐边冒头）→ 白蜡笔反光。
 */
private fun DrawScope.drawCrayonDriftBottle(
    style: DriftBottleStyle,
    seed: Int,
    ink: BottleInk,
    isDark: Boolean,
) {
    val sx = size.width / 64f
    val sy = size.height / 92f
    val body = buildBottleBodyPath(style.shape, sx, sy)
    val corkCorners = floatArrayOf(25.4f * sx, 8.6f * sy, 38.6f * sx, 8.1f * sy, 37.3f * sx, 19.8f * sy, 26.6f * sx, 20.1f * sy)
    val cork = polylinePath(corkCorners, close = true)
    val lip = Path().apply {
        addRoundRect(RoundRect(22.8f * sx, 18.6f * sy, 41.2f * sx, 24f * sy, CornerRadius(2.6f * sx, 2.6f * sx)))
    }
    val scroll = Path().apply {
        moveTo(25.5f * sx, 45f * sy)
        quadraticTo(32f * sx, 43.6f * sy, 38.8f * sx, 45.2f * sy)
        lineTo(39.4f * sx, 71f * sy)
        quadraticTo(32f * sx, 72.6f * sy, 24.8f * sx, 71.2f * sy)
        close()
    }
    val sheen = Path().apply {
        moveTo(19.5f * sx, 46f * sy)
        quadraticTo(17.6f * sx, 57f * sy, 19.6f * sx, 69f * sy)
    }
    val glassLight = style.glassLight.copy(alpha = 1f)
    val glassDeep = style.glassDeep.copy(alpha = 1f)

    // 1. 颜色：玻璃来回涂 → 背光一侧压暗 → 擦出高光留白 → 卷轴纸、软木塞、瓶口
    crayonLayer(CrayonTooth.Light.onPaper(isDark), alpha = if (isDark) 0.9f else 0.92f, grainAngle = -32f) {
        crayonScribbleFill(
            body, glassLight, angleDeg = -32f, spacing = 2.2f * sx, width = 2.6f * sx, seed = seed + 1,
            extend = 1.4f * sx, wobble = 0.45f * sx, passAlphaMin = 0.7f,
        )
        crayonScribbleFill(
            body, glassDeep, angleDeg = -64f, spacing = 2.1f * sx, width = 2.4f * sx, seed = seed + 2,
            extend = 1f * sx, passAlphaMin = 0.75f, bandSide = 1, bandFraction = 0.4f,
        )
        crayonStroke(
            sheen, 3.8f * sx, Color.Black, seed + 3,
            wobble = 0.5f * sx, taper = 4f * sx, minTaper = 0.25f, blendMode = BlendMode.DstOut,
        )
        crayonScribbleFill(
            scroll, ink.scroll, angleDeg = 82f, spacing = 1.9f * sx, width = 2.3f * sx, seed = seed + 4,
            extend = 0.7f * sx, wobble = 0.3f * sx,
        )
        crayonScribbleFill(cork, ink.corkLight, angleDeg = -58f, spacing = 1.7f * sx, width = 2.1f * sx, seed = seed + 5, extend = 0.6f * sx)
        crayonScribbleFill(
            cork, ink.corkDeep, angleDeg = -58f, spacing = 1.8f * sx, width = 1.9f * sx, seed = seed + 6,
            extend = 0.4f * sx, bandSide = 1, bandFraction = 0.4f,
        )
        crayonScribbleFill(lip, glassLight, angleDeg = 0f, spacing = 1.7f * sx, width = 2f * sx, seed = seed + 7, extend = 0.5f * sx)
    }

    // 2. 细节：卷轴描边与字迹、专属花纹、瓶颈两圈麻绳、木塞凹点
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = 0.95f) {
        crayonClosedOutline(scroll, 1.05f * sx, ink.scrollLine, seed + 11, strokes = 2, misregister = 0.4f * sx)
        ScrollScript.forEachIndexed { i, line ->
            val script = Path().apply {
                moveTo(line[0] * sx, line[1] * sy)
                quadraticTo((line[0] + line[2]) / 2f * sx, (line[1] - 1.1f) * sy, line[2] * sx, (line[1] + 0.4f) * sy)
            }
            crayonStroke(script, 0.95f * sx, ink.script, seed + 12 + i, wobble = 0.35f * sx, taper = 1.2f * sx, minTaper = 0.4f)
        }
        drawBottlePattern(style.pattern, style.accent.copy(alpha = 1f), seed + 23, sx, sy)
        TwineWraps.forEachIndexed { i, wrap ->
            val twine = Path().apply {
                moveTo(23.6f * sx, wrap[0] * sy)
                quadraticTo(32f * sx, (wrap[0] + 2.2f) * sy, 40.4f * sx, wrap[1] * sy)
            }
            crayonStroke(
                twine, 1.5f * sx, ink.twine, seed + 27 + i,
                overshoot = 0.8f * sx, wobble = 0.25f * sx, taper = 1.6f * sx, minTaper = 0.45f,
            )
        }
        CorkPits.forEachIndexed { i, pit ->
            crayonBlob(Offset(pit[0] * sx, pit[1] * sy), 0.55f * sx, ink.corkDeep, seed + 40 + i)
        }
    }

    // 3. 轮廓：瓶身分三笔错位复描，瓶口两笔，木塞逐边冒头
    crayonLayer(CrayonTooth.Heavy.onPaper(isDark), alpha = 0.96f) {
        crayonClosedOutline(body, 2.45f * sx, ink.outline, seed + 31, strokes = 3, misregister = 0.75f * sx, wobble = 0.55f * sx)
        crayonClosedOutline(lip, 1.75f * sx, ink.outline, seed + 37, strokes = 2, misregister = 0.45f * sx)
        crayonPolygonSides(corkCorners, 1.7f * sx, ink.outline, seed + 41, overshoot = 1f * sx, wobble = 0.3f * sx)
    }

    // 4. 白蜡笔反光：高光留白里再补一小笔，瓶底一点闪光
    crayonLayer(CrayonTooth.Medium.onPaper(isDark), alpha = if (isDark) 0.7f else 0.95f) {
        val glint = Path().apply {
            moveTo(19.8f * sx, 49f * sy)
            quadraticTo(18.6f * sx, 55f * sy, 19.4f * sx, 61f * sy)
        }
        crayonStroke(glint, 1.5f * sx, Color.White, seed + 51, wobble = 0.2f * sx, taper = 2.5f * sx, minTaper = 0.2f)
        val tick = Path().apply {
            moveTo(21.5f * sx, 75f * sy)
            lineTo(22.6f * sx, 78.5f * sy)
        }
        crayonStroke(tick, 1.2f * sx, Color.White, seed + 53, taper = 1f * sx, minTaper = 0.3f)
    }
}

/** 瓶口纸质命名牌：牛皮纸来回涂底、五条边各自落笔并在交角冒头、手绘穿绳孔，珍藏时添一颗蜡笔星。 */
private fun DrawScope.drawCrayonNameTag(
    pinned: Boolean,
    seed: Int,
    ink: BottleInk,
    isDark: Boolean,
    eyeletOnLeft: Boolean,
) {
    val bleed = TagBleed.toPx()
    val w = size.width - bleed * 2f
    val h = size.height - bleed * 2f
    if (w <= 0f || h <= 0f) return
    val tip = min(7.dp.toPx(), w * 0.24f)
    val corners = if (eyeletOnLeft) {
        floatArrayOf(tip, 0.3.dp.toPx(), w - 0.6.dp.toPx(), 0f, w, h - 0.4.dp.toPx(), tip + 0.3.dp.toPx(), h, 0f, h * 0.52f)
    } else {
        floatArrayOf(0.4.dp.toPx(), 0f, w - tip, 0.3.dp.toPx(), w, h * 0.48f, w - tip - 0.2.dp.toPx(), h, 0f, h - 0.3.dp.toPx())
    }
    for (i in corners.indices) corners[i] += bleed
    val shape = polylinePath(corners, close = true)

    crayonLayer(CrayonTooth.Light.onPaper(isDark), alpha = 0.97f, grainAngle = -14f) {
        crayonScribbleFill(
            shape, ink.tagBg, angleDeg = -14f, spacing = 1.9.dp.toPx(), width = 2.4.dp.toPx(), seed = seed + 1,
            extend = 0.6.dp.toPx(), wobble = 0.3.dp.toPx(),
        )
    }
    crayonLayer(CrayonTooth.Heavy.onPaper(isDark), alpha = 0.92f) {
        crayonPolygonSides(corners, 1.25.dp.toPx(), ink.tagLine, seed + 3, overshoot = 1.dp.toPx(), wobble = 0.25.dp.toPx())
        val ex = bleed + if (eyeletOnLeft) tip * 0.78f else w - tip * 0.78f
        val ey = bleed + h * 0.5f
        val ring = FloatArray(22)
        for (i in 0..10) {
            val a = i / 10f * PI.toFloat() * 2.15f
            val r = 1.7.dp.toPx() * (0.9f + 0.2f * unitNoise(i * 0.8f, seed * 0.3f, seed + 9))
            ring[2 * i] = ex + cos(a) * r
            ring[2 * i + 1] = ey + sin(a) * r
        }
        crayonStroke(polylinePath(ring), 0.9.dp.toPx(), ink.twine, seed + 11, wobble = 0.1.dp.toPx(), taper = 1.dp.toPx(), minTaper = 0.5f)
        if (pinned) {
            val starX = bleed + (if (eyeletOnLeft) 10.dp.toPx() else 6.dp.toPx()) + 3.6.dp.toPx()
            val star = crayonStarPath(starX, bleed + h / 2f, 3.6.dp.toPx(), seed + 13)
            drawPath(star, ink.pin)
            crayonClosedOutline(star, 0.7.dp.toPx(), ink.pin, seed + 15, strokes = 1, misregister = 0f)
        }
    }
}

private fun DrawScope.drawBottlePattern(
    pattern: DriftBottlePattern,
    accent: Color,
    seed: Int,
    sx: Float,
    sy: Float,
) {
    when (pattern) {
        DriftBottlePattern.SCROLL_RIBBON -> {
            // 卷轴腰间系一道丝带，打个蝴蝶结
            val band = Path().apply {
                moveTo(24.5f * sx, 58.5f * sy)
                quadraticTo(32f * sx, 60.2f * sy, 39.5f * sx, 58f * sy)
            }
            crayonStroke(band, 2f * sx, accent, seed, wobble = 0.3f * sx, taper = 1.5f * sx, minTaper = 0.6f)
            val loopLeft = Path().apply {
                moveTo(32f * sx, 59f * sy)
                cubicTo(27.5f * sx, 53.5f * sy, 25.5f * sx, 58.5f * sy, 31.5f * sx, 59.4f * sy)
            }
            val loopRight = Path().apply {
                moveTo(32f * sx, 59f * sy)
                cubicTo(36.5f * sx, 53.5f * sy, 38.5f * sx, 58.8f * sy, 32.4f * sx, 59.5f * sy)
            }
            crayonStroke(loopLeft, 1.4f * sx, accent, seed + 1, wobble = 0.2f * sx, taper = 1f * sx, minTaper = 0.5f)
            crayonStroke(loopRight, 1.4f * sx, accent, seed + 2, wobble = 0.2f * sx, taper = 1f * sx, minTaper = 0.5f)
            val tailLeft = Path().apply {
                moveTo(31.6f * sx, 60f * sy)
                lineTo(29.5f * sx, 64.5f * sy)
            }
            val tailRight = Path().apply {
                moveTo(32.6f * sx, 60f * sy)
                lineTo(35f * sx, 64f * sy)
            }
            crayonStroke(tailLeft, 1.3f * sx, accent, seed + 3, taper = 1.2f * sx, minTaper = 0.3f)
            crayonStroke(tailRight, 1.3f * sx, accent, seed + 4, taper = 1.2f * sx, minTaper = 0.3f)
        }
        DriftBottlePattern.STAR_DOTS -> {
            StarDots.forEachIndexed { i, dot ->
                val star = crayonStarPath(dot[0] * sx, dot[1] * sy, dot[2] * sx, seed + i * 5)
                drawPath(star, accent)
                crayonClosedOutline(star, 0.7f * sx, accent, seed + 30 + i, strokes = 1, misregister = 0f)
            }
        }
        DriftBottlePattern.TWINE_STRIPES -> {
            floatArrayOf(50f, 61f, 72f).forEachIndexed { i, y ->
                val stripe = Path().apply {
                    moveTo(18f * sx, (y + 3.2f) * sy)
                    quadraticTo(31f * sx, (y + 1.2f) * sy, 46f * sx, (y - 3f) * sy)
                }
                crayonStroke(stripe, 2.1f * sx, accent, seed + i, wobble = 0.4f * sx, taper = 3f * sx, minTaper = 0.35f)
            }
        }
        DriftBottlePattern.WAX_FLOWER -> {
            // 右肩上一朵五瓣小花：每瓣一笔圈出再涂满
            val cx = 43.5f * sx
            val cy = 53f * sy
            for (i in 0 until 5) {
                val a = (-PI / 2 + i * PI * 2 / 5 + 0.2).toFloat()
                val px = cx + cos(a) * 2.8f * sx
                val py = cy + sin(a) * 2.8f * sx
                val petal = Path().apply {
                    moveTo(cx, cy)
                    quadraticTo(px + cos(a + 0.9f) * 2.6f * sx, py + sin(a + 0.9f) * 2.6f * sx, px + cos(a) * 1.4f * sx, py + sin(a) * 1.4f * sx)
                    quadraticTo(px + cos(a - 0.9f) * 2.6f * sx, py + sin(a - 0.9f) * 2.6f * sx, cx, cy)
                }
                drawPath(petal, accent)
                crayonStroke(petal, 0.8f * sx, accent, seed + i, wobble = 0.15f * sx, taper = 0.8f * sx, minTaper = 0.5f)
            }
            crayonBlob(Offset(cx, cy), 1.5f * sx, Color(0xFFFFF0C6), seed + 9)
        }
        DriftBottlePattern.WAVE_SCALLOP -> {
            floatArrayOf(52f, 63f).forEachIndexed { i, y ->
                val scallop = Path().apply {
                    moveTo(17.5f * sx, y * sy)
                    quadraticTo(21.5f * sx, (y - 4f) * sy, 25.5f * sx, y * sy)
                    quadraticTo(29.5f * sx, (y + 4f) * sy, 33.5f * sx, y * sy)
                    quadraticTo(37.5f * sx, (y - 4f) * sy, 41.5f * sx, y * sy)
                    quadraticTo(44f * sx, (y + 2.5f) * sy, 46.5f * sx, (y + 0.5f) * sy)
                }
                crayonStroke(scallop, 1.8f * sx, accent, seed + i, wobble = 0.25f * sx, taper = 2f * sx, minTaper = 0.4f)
            }
        }
        DriftBottlePattern.LATTICE_MOON -> {
            // 瓶身罩一张粗绳网，网眼上方挂一弯小月亮
            LatticeCords.forEachIndexed { i, cord ->
                val line = Path().apply {
                    moveTo(cord[0] * sx, cord[1] * sy)
                    lineTo(cord[2] * sx, cord[3] * sy)
                }
                crayonStroke(line, 1.2f * sx, accent, seed + 1 + i, wobble = 0.35f * sx, taper = 2f * sx, minTaper = 0.4f)
            }
            val mx = 32f * sx
            val my = 46.5f * sy
            val r = 3.6f * sx
            val moon = Path().apply {
                for (i in 0..14) {
                    val a = (-PI * 0.6 + i / 14.0 * PI * 1.2).toFloat()
                    val x = mx - cos(a) * r
                    val y = my + sin(a) * r
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
                for (i in 14 downTo 0) {
                    val a = (-PI * 0.6 + i / 14.0 * PI * 1.2).toFloat()
                    lineTo(mx - cos(a) * r * 0.35f - 0.8f * sx, my + sin(a) * r * 0.85f)
                }
                close()
            }
            drawPath(moon, Color(0xFFF3D98E))
            crayonClosedOutline(moon, 0.7f * sx, Color(0xFFE2BF62), seed + 7, strokes = 1, misregister = 0f)
        }
    }
}

/** 星点花纹：x, y, 半径（瓶身 64×92 网格）。 */
private val StarDots = arrayOf(floatArrayOf(21.5f, 50f, 3f), floatArrayOf(42f, 54f, 3.4f), floatArrayOf(36f, 76f, 2.6f), floatArrayOf(20.5f, 66f, 2.3f))

/** 绳网四根绳：x0, y0, x1, y1。 */
private val LatticeCords = arrayOf(
    floatArrayOf(16.5f, 52f, 45f, 78f),
    floatArrayOf(47f, 53f, 20f, 79f),
    floatArrayOf(15.5f, 64f, 33f, 82f),
    floatArrayOf(48f, 66f, 34f, 83f),
)

private fun buildBottleBodyPath(shape: DriftBottleShape, sx: Float, sy: Float): Path = Path().apply {
    when (shape) {
        DriftBottleShape.CLASSIC -> {
            moveTo(25.5f * sx, 22f * sy)
            lineTo(25.5f * sx, 34f * sy)
            cubicTo(25.5f * sx, 39f * sy, 14f * sx, 40f * sy, 14f * sx, 50f * sy)
            lineTo(14f * sx, 76f * sy)
            cubicTo(14f * sx, 84f * sy, 22f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(42f * sx, 86f * sy, 50f * sx, 84f * sy, 50f * sx, 76f * sy)
            lineTo(50f * sx, 50f * sy)
            cubicTo(50f * sx, 40f * sy, 38.5f * sx, 39f * sy, 38.5f * sx, 34f * sy)
            lineTo(38.5f * sx, 22f * sy)
            close()
        }
        DriftBottleShape.PLUMP -> {
            moveTo(26f * sx, 22f * sy)
            lineTo(26f * sx, 34f * sy)
            cubicTo(16f * sx, 38f * sy, 9.5f * sx, 50f * sy, 11.5f * sx, 66f * sy)
            cubicTo(13.5f * sx, 80f * sy, 22f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(42f * sx, 86f * sy, 50.5f * sx, 80f * sy, 52.5f * sx, 66f * sy)
            cubicTo(54.5f * sx, 50f * sy, 48f * sx, 38f * sy, 38f * sx, 34f * sy)
            lineTo(38f * sx, 22f * sy)
            close()
        }
        DriftBottleShape.SLENDER -> {
            moveTo(26.5f * sx, 22f * sy)
            lineTo(26.5f * sx, 36f * sy)
            cubicTo(26.5f * sx, 42f * sy, 18f * sx, 44f * sy, 18f * sx, 54f * sy)
            lineTo(17f * sx, 78f * sy)
            cubicTo(17f * sx, 84.5f * sy, 23f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(41f * sx, 86f * sy, 47f * sx, 84.5f * sy, 47f * sx, 78f * sy)
            lineTo(46f * sx, 54f * sy)
            cubicTo(46f * sx, 44f * sy, 37.5f * sx, 42f * sy, 37.5f * sx, 36f * sy)
            lineTo(37.5f * sx, 22f * sy)
            close()
        }
        DriftBottleShape.POTION -> {
            moveTo(26f * sx, 22f * sy)
            lineTo(26f * sx, 36f * sy)
            cubicTo(15f * sx, 41f * sy, 10f * sx, 54f * sy, 13f * sx, 68f * sy)
            cubicTo(16f * sx, 80f * sy, 23f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(41f * sx, 86f * sy, 48f * sx, 80f * sy, 51f * sx, 68f * sy)
            cubicTo(54f * sx, 54f * sy, 49f * sx, 41f * sy, 38f * sx, 36f * sy)
            lineTo(38f * sx, 22f * sy)
            close()
        }
        DriftBottleShape.TEARDROP -> {
            moveTo(26f * sx, 22f * sy)
            lineTo(26f * sx, 32f * sy)
            cubicTo(23f * sx, 40f * sy, 11f * sx, 55f * sy, 13.5f * sx, 72f * sy)
            cubicTo(15.5f * sx, 82f * sy, 23f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(41f * sx, 86f * sy, 48.5f * sx, 82f * sy, 50.5f * sx, 72f * sy)
            cubicTo(53f * sx, 55f * sy, 41f * sx, 40f * sy, 38f * sx, 32f * sy)
            lineTo(38f * sx, 22f * sy)
            close()
        }
        DriftBottleShape.JAR -> {
            moveTo(24.5f * sx, 22f * sy)
            lineTo(24.5f * sx, 31f * sy)
            cubicTo(19f * sx, 33f * sy, 13.5f * sx, 38f * sy, 13.5f * sx, 46f * sy)
            lineTo(13.5f * sx, 75f * sy)
            cubicTo(13.5f * sx, 83f * sy, 20f * sx, 86f * sy, 32f * sx, 86f * sy)
            cubicTo(44f * sx, 86f * sy, 50.5f * sx, 83f * sy, 50.5f * sx, 75f * sy)
            lineTo(50.5f * sx, 46f * sy)
            cubicTo(50.5f * sx, 38f * sy, 45f * sx, 33f * sy, 39.5f * sx, 31f * sy)
            lineTo(39.5f * sx, 22f * sy)
            close()
        }
    }
}

private fun driftBottleStyleFor(index: Int, isDark: Boolean): DriftBottleStyle = when (index % 6) {
    0 -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.CLASSIC, DriftBottlePattern.SCROLL_RIBBON, Color(0xE07CCAB9), Color(0xE0367B6E), Color(0xFFE98967), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.CLASSIC, DriftBottlePattern.SCROLL_RIBBON, Color(0xE6C6EFE3), Color(0xE664B3A2), Color(0xFFDF6F49), Color(0xFFFFF8E8))
    }
    1 -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.PLUMP, DriftBottlePattern.STAR_DOTS, Color(0xE0E4BA6C), Color(0xE0926624), Color(0xFFFFF0B8), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.PLUMP, DriftBottlePattern.STAR_DOTS, Color(0xE6FDE8B4), Color(0xE6CFA042), Color(0xFFFFF8D6), Color(0xFFFFF6E0))
    }
    2 -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.SLENDER, DriftBottlePattern.TWINE_STRIPES, Color(0xE080BAE0), Color(0xE0396F94), Color(0xFFE7D0A4), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.SLENDER, DriftBottlePattern.TWINE_STRIPES, Color(0xE6C9E8FA), Color(0xE65FA0CA), Color(0xFFB38754), Color(0xFFFDF8EC))
    }
    3 -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.POTION, DriftBottlePattern.WAX_FLOWER, Color(0xE0BA9EE2), Color(0xE0684C92), Color(0xFFF09878), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.POTION, DriftBottlePattern.WAX_FLOWER, Color(0xE6E6D7FA), Color(0xE69A7AC9), Color(0xFFE37859), Color(0xFFFAF4FF))
    }
    4 -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.TEARDROP, DriftBottlePattern.WAVE_SCALLOP, Color(0xE0E49B80), Color(0xE0924E37), Color(0xFFFFE5CC), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.TEARDROP, DriftBottlePattern.WAVE_SCALLOP, Color(0xE6FBD5C4), Color(0xE6D37E5F), Color(0xFFFFF4E6), Color(0xFFFFF5EB))
    }
    else -> if (isDark) {
        DriftBottleStyle(DriftBottleShape.JAR, DriftBottlePattern.LATTICE_MOON, Color(0xE091B0DC), Color(0xE0466494), Color(0xFFE8D3A8), Color(0xFF352C24))
    } else {
        DriftBottleStyle(DriftBottleShape.JAR, DriftBottlePattern.LATTICE_MOON, Color(0xE6D1E2FA), Color(0xE67093C6), Color(0xFF9C7B52), Color(0xFFF6F8FF))
    }
}
