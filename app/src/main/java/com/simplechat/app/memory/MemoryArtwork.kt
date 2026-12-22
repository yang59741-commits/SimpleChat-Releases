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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.imageResource
import com.simplechat.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun Resources.memoryLayer(@DrawableRes id: Int) =
    BitmapPainter(ImageBitmap.imageResource(this, id).apply { prepareToDraw() })

/** 由记忆页持有。切换到周刊时保留图层，退出整个页面后即可回收。 */
@Stable
internal class MemoryArtwork {
    private val blank = ColorPainter(Color.Transparent)
    private var pictures by mutableStateOf<Map<Int, Painter>>(emptyMap())
    var drawer by mutableStateOf<DrawerArtwork?>(null)
        private set

    val ready: Boolean get() = pictures.isNotEmpty()
    operator fun get(@DrawableRes id: Int): Painter = if (ready) pictures.getValue(id) else blank

    suspend fun load(resources: Resources) {
        // 先一并交付首屏拼图与树枝，屏外抽屉不阻塞首屏。
        if (!ready) pictures = withContext(Dispatchers.Default) {
            val ids = MemoryZone.BRAIN_DRAW_ORDER.map { it.clayDrawableRes } + listOf(
                R.drawable.memory_tidy_leaf_btn,
                R.drawable.memory_history_branch,
                R.drawable.memory_history_leaf_1,
                R.drawable.memory_history_leaf_2,
                R.drawable.memory_history_leaf_3,
            )
            ids.associateWith { resources.memoryLayer(it) }
        }
        if (drawer == null) drawer = withContext(Dispatchers.Default) { DrawerArtwork(resources) }
    }
}

@Composable
internal fun rememberMemoryArtwork(active: Boolean = true): MemoryArtwork {
    val resources = LocalResources.current
    val artwork = remember(resources) { MemoryArtwork() }
    if (active) LaunchedEffect(artwork) { artwork.load(resources) }
    return artwork
}
