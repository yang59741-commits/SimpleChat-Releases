package com.simplechat.app.zine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import com.simplechat.app.data.exifOrientationMatrix
import com.simplechat.app.media.MediaApi
import com.simplechat.app.medication.RewardState
import com.simplechat.app.medication.RewardStyle
import com.simplechat.app.medication.RewardStyles
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

private const val MAGAZINE_ARTWORK_MAX_EDGE = 1536

internal fun ZineSettings.allowsAutoCover(scheduled: Boolean): Boolean = autoCover && allowsCloud(scheduled)

internal fun ZineIssue.redrawPrompt(memoryEnabled: Boolean, privateCheckIns: Boolean = false): String =
    if (memoryEnabled) coverForRequest(privateCheckIns, coverPrompt.ifBlank { title })
    else ZineCompiler.seasonalCoverPrompt(ZineSeasonAnimal.fromId(seasonAnimal))

internal fun ZineIssue.coverForRequest(privateCheckIns: Boolean, prompt: String = coverPrompt): String =
    if (privateCheckIns && prompt.checkInText() != prompt) ZineCompiler.seasonalCoverPrompt(ZineSeasonAnimal.fromId(seasonAnimal))
    else prompt

internal fun loadNormalizedCoverArtwork(file: File): Pair<ByteArray, String>? {
    if (!file.isFile) return null
    val size = file.length()
    if (size <= 0L || size > MediaApi.MAX_IMAGE.toLong()) return null
    val raw = runCatching { file.readBytes() }.getOrNull() ?: return null
    if (raw.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
    val longest = max(bounds.outWidth, bounds.outHeight)
    if (longest <= 0) return null
    // 只上传重新编码的像素，避免将原图的 EXIF 定位和设备信息一并传出。
    var sample = 1
    while (longest / (sample * 2) >= MAGAZINE_ARTWORK_MAX_EDGE) sample *= 2
    val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    var oriented: Bitmap? = null
    var scaled: Bitmap? = null
    var flattened: Bitmap? = null
    return try {
        val matrix = exifOrientationMatrix { raw.inputStream() }
        val upright = if (matrix != null) {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also { oriented = it }
        } else {
            decoded
        }
        val edge = max(upright.width, upright.height)
        val resized = if (edge > MAGAZINE_ARTWORK_MAX_EDGE) {
            val ratio = MAGAZINE_ARTWORK_MAX_EDGE.toFloat() / edge
            Bitmap.createScaledBitmap(
                upright,
                (upright.width * ratio).roundToInt().coerceAtLeast(1),
                (upright.height * ratio).roundToInt().coerceAtLeast(1),
                true,
            ).also { scaled = it }
        } else {
            upright
        }
        val solid = if (resized.hasAlpha()) {
            Bitmap.createBitmap(resized.width, resized.height, Bitmap.Config.ARGB_8888).also {
                flattened = it
                Canvas(it).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(resized, 0f, 0f, null)
                }
            }
        } else {
            resized
        }
        val out = ByteArrayOutputStream()
        if (!solid.compress(Bitmap.CompressFormat.JPEG, 92, out) || out.size() <= 0) return null
        out.toByteArray() to "image/jpeg"
    } finally {
        flattened?.recycle()
        scaled?.recycle()
        oriented?.recycle()
        decoded.recycle()
    }
}

internal fun pickCoverStyle(rewardState: RewardState): RewardStyle? {
    val candidates = if (rewardState.settings.characterRefs.isEmpty()) {
        rewardState.settings.styles.filter { it.ref != null }
    } else {
        rewardState.settings.styles
    }
    return RewardStyles.pick(candidates, Random.Default)
}

internal fun buildCoverPrompt(
    basePrompt: String,
    rewardState: RewardState,
    style: RewardStyle?,
    privateCheckIns: Boolean = false,
    hasFallbackCharacterRef: Boolean = false,
): String {
    val parts = mutableListOf<String>()
    val charCount = rewardState.settings.characterRefs.size
    if (charCount > 0) {
        val idxDesc = if (charCount == 1) "Image 1" else "Images 1 to $charCount"
        parts += "Featuring the companion character from $idxDesc."
    } else if (hasFallbackCharacterRef) {
        parts += "Featuring the companion character from Image 1."
    }
    val charNote = rewardState.settings.characterNote.trim().let {
        if (privateCheckIns) it.checkInText() else it
    }
    if (charNote.isNotBlank()) parts += "Character: $charNote."
    parts += basePrompt.trim()
    if (style == null) parts += "Warm pastel crayon storybook journal cover art, soft handmade paper texture."
    else {
        if (style.ref != null) parts += "Use Image ${charCount + 1} solely for brushwork, line, texture and shading. Preserve the character's identity and inherent colours."
        style.note.trim().let { if (privateCheckIns) it.checkInText() else it }
            .takeIf { it.isNotBlank() }?.let { parts += "Render in this style: $it." }
    }
    parts += "Horizontal 4:3 composition, zero text, zero letters, zero numbers."
    return parts.joinToString(" ")
}
