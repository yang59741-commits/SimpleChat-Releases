package com.simplechat.app.memory

import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.imageResource
import com.simplechat.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun Resources.memoryLayer(@DrawableRes id: Int) =
    BitmapPainter(ImageBitmap.imageResource(this, id).apply { prepareToDraw() })

private const val NightSaturation = 0.90f
private const val NightInvSaturation = 1f - NightSaturation
private const val NightLumaR = 0.213f * NightInvSaturation
private const val NightLumaG = 0.715f * NightInvSaturation
private const val NightLumaB = 0.072f * NightInvSaturation
private const val NightScaleR = 0.78f
private const val NightScaleG = 0.76f
private const val NightScaleB = 0.73f

private val MemoryNightColorMatrix = ColorMatrix(
    floatArrayOf(
        NightScaleR * (NightLumaR + NightSaturation), NightScaleR * NightLumaG, NightScaleR * NightLumaB, 0f, 0f,
        NightScaleG * NightLumaR, NightScaleG * (NightLumaG + NightSaturation), NightScaleG * NightLumaB, 0f, 0f,
        NightScaleB * NightLumaR, NightScaleB * NightLumaG, NightScaleB * (NightLumaB + NightSaturation), 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    ),
)

/** 夜间记忆插画统一压暗滤镜：轻降饱和并暖调压暗，各区插画同幅度变暗以保持叶色新旧层次。 */
internal val MemoryNightArtworkFilter: ColorFilter = ColorFilter.colorMatrix(MemoryNightColorMatrix)

internal fun memoryNightArtworkFilter(dark: Boolean): ColorFilter? =
    if (dark) MemoryNightArtworkFilter else null

internal fun Color.applyMemoryNightDim(dark: Boolean): Color {
    if (!dark) return this
    val m = MemoryNightColorMatrix.values
    return Color(
        red = (m[0] * red + m[1] * green + m[2] * blue).coerceIn(0f, 1f),
        green = (m[5] * red + m[6] * green + m[7] * blue).coerceIn(0f, 1f),
        blue = (m[10] * red + m[11] * green + m[12] * blue).coerceIn(0f, 1f),
        alpha = alpha,
    )
}

/** 左侧连续树干的三段透明位图（顶部入画弯段、中段无缝循环树皮、底部盘根）。 */
internal class TrunkBitmaps(
    val top: ImageBitmap,
    val mid: ImageBitmap,
    val roots: ImageBitmap,
)

/** 由记忆页持有。切换到周刊时保留图层，退出整个页面后即可回收。 */
@Stable
internal class MemoryArtwork {
    private val blank = ColorPainter(Color.Transparent)
    private var pictures by mutableStateOf<Map<Int, Painter>>(emptyMap())
    var trunk by mutableStateOf<TrunkBitmaps?>(null)
        private set
    var drawer by mutableStateOf<DrawerArtwork?>(null)
        private set

    val ready: Boolean get() = pictures.isNotEmpty()
    operator fun get(@DrawableRes id: Int): Painter = if (ready) pictures.getValue(id) else blank

    private fun decodePictures(resources: Resources): Map<Int, Painter> {
        val ids = MemoryZone.BRAIN_DRAW_ORDER.map { it.clayDrawableRes } + listOf(
            R.drawable.memory_tidy_leaf_btn,
            R.drawable.memory_history_branch,
            R.drawable.memory_history_leaf_1,
            R.drawable.memory_history_leaf_2,
            R.drawable.memory_history_leaf_3,
        )
        return ids.associateWith { resources.memoryLayer(it) }
    }

    private fun decodeTrunk(resources: Resources): TrunkBitmaps = TrunkBitmaps(
        top = ImageBitmap.imageResource(resources, R.drawable.memory_tree_trunk_top).apply { prepareToDraw() },
        mid = ImageBitmap.imageResource(resources, R.drawable.memory_tree_trunk_mid).apply { prepareToDraw() },
        roots = ImageBitmap.imageResource(resources, R.drawable.memory_tree_trunk_roots).apply { prepareToDraw() },
    )

    /** 静态 `@Preview` 渲染不会执行异步 `LaunchedEffect`，同步载入以立即显示拼图、树干、叶子与树枝。 */
    fun loadSync(resources: Resources) {
        if (!ready) {
            trunk = decodeTrunk(resources)
            pictures = decodePictures(resources)
        }
        if (drawer == null) drawer = DrawerArtwork(resources)
    }

    suspend fun load(resources: Resources) {
        // 先一并交付首屏拼图、树干与树枝，屏外抽屉不阻塞首屏。
        if (!ready) {
            val (decodedPictures, decodedTrunk) = withContext(Dispatchers.Default) {
                decodePictures(resources) to decodeTrunk(resources)
            }
            trunk = decodedTrunk
            pictures = decodedPictures
        }
        if (drawer == null) drawer = withContext(Dispatchers.Default) { DrawerArtwork(resources) }
    }
}

@Composable
internal fun rememberMemoryArtwork(active: Boolean = true): MemoryArtwork {
    val resources = LocalResources.current
    val inspection = LocalInspectionMode.current
    val artwork = remember(resources, inspection) { MemoryArtwork() }
    if (active && inspection) artwork.loadSync(resources)
    if (active && !inspection) LaunchedEffect(artwork) { artwork.load(resources) }
    return artwork
}
