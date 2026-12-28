package com.simplechat.app.zine

import android.graphics.DashPathEffect
import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.File
import java.util.Locale
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun rememberCustomStampImage(file: File?): ImageBitmap? {
    val validFile = file?.takeIf { it.isFile }
    val key = validFile?.let { "${it.path}@${it.lastModified()}" }
    val cached = remember(key) { key?.let { ZineStamps.getCachedStampImage(it) } }
    var image by remember(key) { mutableStateOf(cached) }
    LaunchedEffect(key) {
        if (key == null || validFile == null) {
            image = null
            return@LaunchedEffect
        }
        val hit = ZineStamps.getCachedStampImage(key)
        if (hit != null) {
            image = hit
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            decodeSampledFile(validFile, maxEdge = 384)?.asImageBitmap()
        }
        if (decoded != null) {
            ZineStamps.putCachedStampImage(key, decoded)
        }
        image = decoded
    }
    return image
}

@Composable
internal fun ZineSettings.seasonBadge(animal: ZineSeasonAnimal): File? {
    val name = customStampFile(animal) ?: return null
    val app = LocalContext.current.applicationContext as? App ?: return null
    return app.container.zineStore.seasonStampFile(name)
}

@Composable
fun ZineCutoutStamp(
    animal: ZineSeasonAnimal,
    tone: ZineStampTone,
    size: Dp = 40.dp,
    tiltDeg: Float = -5f,
    milestone: Boolean = false,
    customStampFile: File? = null,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val bright = ZineStamps.isBrightTone(tone, isDark)
    val gold = if (isDark) Color(0xFFF0B85B) else Color(0xFFD9942A)
    val cardBg = LocalChatColors.current.card
    val ringTint = ZineStamps.ringColor(animal, isDark)
    val customImage = rememberCustomStampImage(customStampFile)
    val slot = ZineBadgeSlot.fromAnimal(animal)

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .rotate(tiltDeg)
                .then(if (milestone) Modifier.border(2.dp, gold, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (customImage != null) {
                Image(
                    bitmap = customImage,
                    contentDescription = animal.id,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(size)
                        .padding(if (milestone) 2.dp else 1.dp)
                        .clip(CircleShape)
                        .border(1.2.dp, ringTint.copy(alpha = 0.65f), CircleShape),
                )
            } else {
                Canvas(
                    modifier = Modifier
                        .size(size)
                        .semantics { contentDescription = animal.id },
                ) {
                    val drawR = min(this.size.width, this.size.height) * (if (milestone) 0.45f else 0.48f)
                    drawIntoCanvas { canvas ->
                        ZineStamps.drawPlaceholderStampOnCanvas(
                            canvas = canvas.nativeCanvas,
                            slot = slot,
                            cx = this.size.width / 2f,
                            cy = this.size.height / 2f,
                            radius = drawR,
                            bright = bright,
                            rotDeg = 0f,
                            milestone = false,
                            drawOuterRings = true,
                        )
                    }
                }
            }
        }
        if (milestone) {
            val badgeSize = (size * 0.39f).coerceIn(10.dp, 15.dp)
            Image(
                painter = painterResource(R.drawable.zine_milestone_star),
                contentDescription = stringResource(R.string.zine_stamp_milestone),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(badgeSize)
                    .background(gold, CircleShape)
                    .border(1.dp, cardBg, CircleShape)
                    .padding(1.dp),
            )
        }
    }
}

/** 徽章定制工坊中用于展示任意槽位（满勤主徽章或四季徽章）当前图样的预览圆章。 */
@Composable
fun ZineBadgePreview(
    slot: ZineBadgeSlot,
    tone: ZineStampTone,
    customFile: File?,
    size: Dp = 56.dp,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val bright = ZineStamps.isBrightTone(tone, isDark)
    val colors = LocalChatColors.current
    val customImage = rememberCustomStampImage(customFile)
    val ringTint = Color(ZineStamps.stampInkColor(slot, bright))

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (customImage != null) colors.card else Color.Transparent)
            .then(
                if (customImage != null) Modifier.border(1.4.dp, ringTint.copy(alpha = 0.7f), CircleShape) else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (customImage != null) {
            Image(
                bitmap = customImage,
                contentDescription = slot.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawIntoCanvas { canvas ->
                    ZineStamps.drawPlaceholderStampOnCanvas(
                        canvas = canvas.nativeCanvas,
                        slot = slot,
                        cx = this.size.width / 2f,
                        cy = this.size.height / 2f,
                        radius = min(this.size.width, this.size.height) * 0.48f,
                        bright = bright,
                        rotDeg = if (slot == ZineBadgeSlot.ATTENDANCE) -4f else -5f,
                        drawOuterRings = true,
                    )
                }
            }
        }
    }
}

@Composable
fun ZineAttendanceStamp(
    done: Int,
    total: Int,
    tone: ZineStampTone,
    customPawFile: File?,
    privacyMode: Boolean = false,
    size: Dp = 98.dp,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val full = done >= total && total > 0
    val ringColor = if (full) {
        if (isDark) Color(0xFFF0B85B) else Color(0xFFD9942A)
    } else {
        MaterialTheme.colorScheme.primary
    }
    val customImage = rememberCustomStampImage(customPawFile)
    val topText = when {
        privacyMode -> stringResource(R.string.zine_badge_arc_privacy, done, total)
        full -> stringResource(R.string.zine_badge_arc_full, done, total)
        else -> stringResource(R.string.zine_badge_arc_progress, done, total)
    }
    val bottomText = if (customImage != null) {
        stringResource(R.string.zine_stamp_custom_label)
    } else {
        stringResource(R.string.zine_badge_default_label)
    }

    Canvas(modifier = modifier.size(size)) {
        drawIntoCanvas { canvas ->
            ZineStamps.drawAttendanceStampOnCanvas(
                canvas = canvas.nativeCanvas,
                centerBitmap = customImage?.asAndroidBitmap(),
                isCustomImage = customImage != null,
                cx = this.size.width / 2f,
                cy = this.size.height / 2f,
                radius = this.size.minDimension * 0.47f,
                ringColor = ringColor.toArgb(),
                topText = topText,
                bottomText = bottomText,
                rotDeg = -6f,
                fallbackSlot = ZineBadgeSlot.ATTENDANCE,
            )
        }
    }
}

/**
 * 封底落款处的时间胶囊印章：未盖章显示虚线轮廓与「点此盖章」胶囊，点击后播放轻压落印与纸面回弹动效。
 */
@Composable
fun ZineCapsuleSeal(
    vol: Int,
    animal: ZineSeasonAnimal,
    tone: ZineStampTone,
    sealed: Boolean,
    onStamp: () -> Unit,
    customStampFile: File? = null,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalIsDarkTheme.current
    val colors = LocalChatColors.current
    val ringColor = ZineStamps.ringColor(animal, isDark)
    val customImage = rememberCustomStampImage(customStampFile)
    val fallbackSlot = ZineBadgeSlot.fromAnimal(animal)

    val pressScale = remember(vol) { Animatable(if (sealed) 1f else 1.28f) }
    val pressAlpha = remember(vol) { Animatable(if (sealed) 1f else 0f) }
    val ringRipple = remember(vol) { Animatable(0f) }
    var previousSealed by remember(vol) { mutableStateOf(sealed) }

    LaunchedEffect(vol, sealed) {
        if (sealed && !previousSealed) {
            previousSealed = true
            pressScale.snapTo(1.32f)
            pressAlpha.snapTo(0.15f)
            ringRipple.snapTo(0.01f)
            pressAlpha.animateTo(1f, tween(160))
            pressScale.animateTo(0.92f, tween(140, easing = FastOutSlowInEasing))
            pressScale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
            ringRipple.animateTo(1f, tween(420))
        } else {
            previousSealed = sealed
            pressScale.snapTo(if (sealed) 1f else 1.28f)
            pressAlpha.snapTo(if (sealed) 1f else 0f)
            ringRipple.snapTo(0f)
        }
    }

    val volLabel = String.format(Locale.US, "VOL.%02d", vol)
    val sealText = stringResource(R.string.zine_capsule_sealed_arc)

    Box(
        modifier = modifier
            .size(88.dp)
            .clickable(
                enabled = !sealed,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onStamp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // 虚线待盖章轮廓
        if (!sealed) {
            Canvas(modifier = Modifier.size(82.dp).rotate(-4f)) {
                val r = size.minDimension * 0.45f
                drawIntoCanvas { c ->
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        color = ringColor.copy(alpha = 0.62f).toArgb()
                        strokeWidth = 3.2f
                        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
                    }
                    c.nativeCanvas.drawCircle(size.width / 2f, size.height / 2f, r, paint)
                    val inner = Paint(paint).apply {
                        alpha = 110
                        strokeWidth = 2f
                    }
                    c.nativeCanvas.drawCircle(size.width / 2f, size.height / 2f, r * 0.72f, inner)
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .background(colors.card, RoundedCornerShape(999.dp))
                    .border(1.3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = stringResource(R.string.zine_capsule_tap_stamp),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        // 扩散印泥光环
        if (sealed && ringRipple.value in 0.01f..0.99f) {
            Canvas(modifier = Modifier.size(88.dp)) {
                val progress = ringRipple.value
                val alpha = (1f - progress) * 0.45f
                val rad = size.minDimension * (0.32f + progress * 0.24f)
                drawCircle(
                    color = ringColor.copy(alpha = alpha),
                    radius = rad,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }

        // 真实印痕层
        if (sealed) {
            Canvas(
                modifier = Modifier
                    .size(84.dp)
                    .graphicsLayer {
                        scaleX = pressScale.value
                        scaleY = pressScale.value
                        alpha = pressAlpha.value
                    },
            ) {
                drawIntoCanvas { canvas ->
                    ZineStamps.drawAttendanceStampOnCanvas(
                        canvas = canvas.nativeCanvas,
                        centerBitmap = customImage?.asAndroidBitmap(),
                        isCustomImage = customImage != null,
                        cx = size.width / 2f,
                        cy = size.height / 2f,
                        radius = size.minDimension * 0.46f,
                        ringColor = ringColor.toArgb(),
                        topText = volLabel,
                        bottomText = sealText,
                        rotDeg = -8f,
                        fallbackSlot = fallbackSlot,
                    )
                }
            }
        }
    }
}

/** 无自定义贴纸时，周报语音碎片与周尾寄语的中性手账星标/引号小徽记。 */
@Composable
fun ZineNeutralEmblem(
    kind: ZineEmblemKind,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val surfaceTint = LocalChatColors.current.capsuleSelected
    Canvas(modifier = modifier.size(size)) {
        drawIntoCanvas { canvas ->
            ZineStamps.drawJournalEmblemOnCanvas(
                canvas = canvas.nativeCanvas,
                kind = kind,
                cx = this.size.width / 2f,
                cy = this.size.height / 2f,
                radius = min(this.size.width, this.size.height) * 0.48f,
                accentColor = accent.toArgb(),
                surfaceTint = surfaceTint.toArgb(),
            )
        }
    }
}
