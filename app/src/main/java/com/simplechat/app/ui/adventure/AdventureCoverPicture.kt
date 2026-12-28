package com.simplechat.app.ui.adventure

import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val CloudTrainArt = "cloud_train"

// 内置封面按 344×152 的三倍尺寸导出。
@DrawableRes
private fun coverArt(id: String?, dark: Boolean): Int = when (id) {
    "zombie" -> R.drawable.adventure_cover_zombie
    "apocalypse" -> R.drawable.adventure_cover_apocalypse
    "space" -> R.drawable.adventure_cover_space
    "comedy" -> R.drawable.adventure_cover_comedy
    "horror" -> R.drawable.adventure_cover_horror
    "mystery" -> R.drawable.adventure_cover_mystery
    "bread" -> R.drawable.adventure_cover_bread
    "scifi" -> R.drawable.adventure_cover_scifi
    "healing" -> R.drawable.adventure_cover_healing
    "absurd" -> R.drawable.adventure_cover_absurd
    CloudTrainArt -> if (dark) R.drawable.adventure_cover_cloud_train_night else R.drawable.adventure_cover_cloud_train
    else -> R.drawable.adventure_cover_custom
}

private val NightCover = ColorFilter.colorMatrix(
    ColorMatrix().apply {
        setToScale(0.74f, 0.74f, 0.74f, 1f)
        timesAssign(ColorMatrix().apply { setToSaturation(0.88f) })
    },
)

/** 内置封面。回忆和云端列车有独立夜色，其余在夜间压暗。 */
@Composable
internal fun AdventureCoverArt(artId: String?, modifier: Modifier = Modifier) {
    val dark = LocalIsDarkTheme.current
    if (artId == "yi_hui") {
        YiHuiCover(dark, modifier)
        return
    }
    Image(
        painter = painterResource(coverArt(artId, dark)),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        colorFilter = NightCover.takeIf { dark && artId != CloudTrainArt },
        modifier = modifier,
    )
}

/** 一本书的封面：用户自选图优先，没有就用内置插画。[version] 变化时重新读取自选图。 */
@Composable
internal fun AdventureCoverPicture(
    book: AdventureBlueprint,
    coverFile: File?,
    modifier: Modifier = Modifier,
    version: Int = 0,
) {
    val custom by produceState<ImageBitmap?>(null, coverFile?.path, version) {
        value = withContext(Dispatchers.IO) {
            coverFile?.takeIf { it.isFile && it.length() > 0L }?.let { file ->
                runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull()
            }
        }
    }
    val image = custom
    if (image == null) {
        AdventureCoverArt(book.coverArtId, modifier)
    } else {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            colorFilter = NightCover.takeIf { LocalIsDarkTheme.current },
            modifier = modifier,
        )
    }
}
