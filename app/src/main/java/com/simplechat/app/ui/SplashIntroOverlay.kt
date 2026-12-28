package com.simplechat.app.ui

import android.content.res.Resources
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.viewinterop.AndroidView
import com.simplechat.app.R
import com.simplechat.app.data.SplashBirthday
import com.simplechat.app.ui.common.rememberMotionEnabled
import com.simplechat.app.ui.common.CharacterKitStore
import com.simplechat.app.ui.common.CharacterAssetSlot
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.first
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async

@Composable
fun SplashIntroOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    birthday: SplashBirthday? = null,
    date: LocalDate = LocalDate.now(),
) {
    val currentOnFinished by rememberUpdatedState(onFinished)
    if (!rememberMotionEnabled()) {
        LaunchedEffect(Unit) { currentOnFinished() }
        return
    }

    var skipAt by remember { mutableStateOf<Long?>(null) }
    val requestSkip: () -> Unit = {
        if (skipAt == null) skipAt = SystemClock.uptimeMillis()
    }
    BackHandler(onBack = requestSkip)

    val resources = LocalResources.current
    val kit = CharacterKitStore.get(LocalContext.current)
    val dark = LocalIsDarkTheme.current
    var greeting by remember { mutableStateOf<SplashArtwork?>(null) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var turn by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        // A slow decoder must never keep the already-running chat behind a blank sheet.
        val deadline = SystemClock.uptimeMillis() + 350L
        val loading = async(Dispatchers.IO) {
            val state = kit.state.first { it.initialized }
            val available = CharacterAssetSlot.SplashSlots.filter(state::hasSlot)
            val appearance = kit.loadOverrideBitmap(540)
            val slots = if (appearance != null || available.isEmpty()) emptyList() else {
                val start = Math.floorMod(date.toEpochDay(), available.size.toLong()).toInt()
                (available.drop(start) + available.take(start)).take(2)
            }
            val poses = slots.mapNotNull { kit.loadSlotBitmap(it, 540) }
            loadGreeting(resources, splashDay(date, birthday), appearance ?: poses.firstOrNull(), appearance ?: poses.lastOrNull())
        }
        while (!loading.isCompleted && skipAt == null && SystemClock.uptimeMillis() < deadline) {
            withFrameMillis { }
        }
        if (loading.isCompleted && skipAt == null) greeting = loading.await() else loading.cancel()
        if (greeting != null) {
            // 以首个绘制帧为起点，创建字母视图的时间不计入角色和翻页动画。
            val start = withFrameMillis { it }
            do {
                withFrameMillis { frame ->
                    val time = frame - start
                    // 字母 WebP 自行播放。角色露面前只有光晕变化，跳过时立即恢复逐帧绘制。
                    if (skipAt == null && time < SplashIntroSpec.PeekMs &&
                        (time < SplashIntroSpec.GlowMs || time - elapsed < 1000L / 60)
                    ) return@withFrameMillis
                    elapsed = time
                    turn = SplashIntroSpec.turnProgress(elapsed, skipAt?.minus(start))
                }
            } while (turn < 1f)
        }
        currentOnFinished()
    }

    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer()
            .splashSkipInput(requestSkip)
            .splashPaper(dark) { turn },
    ) {
        greeting?.let { art ->
            AndroidView(
                modifier = Modifier.fillMaxSize().splashGreeting(art, dark) { elapsed },
                factory = { context ->
                    ImageView(context).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageDrawable(art.letters)
                        if (art.letters is Animatable) {
                            art.letters.start()
                        } else {
                            // Android 8 pops the still letters in under the same seasonal animation.
                            scaleX = .76f
                            scaleY = .76f
                            alpha = 0f
                            animate().alpha(1f).scaleX(1f).scaleY(1f)
                                .setInterpolator(OvershootInterpolator(1.34f)).setDuration(440).start()
                        }
                    }
                },
                onReset = null,
                onRelease = { view ->
                    view.animate().cancel()
                    (view.drawable as? Animatable)?.stop()
                    view.setImageDrawable(null)
                },
            )
        }
    }
}

internal class SplashArtwork(
    val letters: Drawable,
    val entrance: ImageBitmap,
    val character: ImageBitmap,
    val overlay: ImageBitmap,
    val look: SplashLook,
    val wish: SplashBirthdayWish?,
)

private fun loadGreeting(
    resources: Resources,
    day: SplashDay,
    customEntrance: ImageBitmap?,
    customCharacter: ImageBitmap?,
): SplashArtwork? {
    val look = day.look()
    fun image(id: Int) = BitmapFactory.decodeResource(resources, id)?.asImageBitmap()
    return try {
        val letters = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeDrawable(ImageDecoder.createSource(resources, R.drawable.splash_greeting))
        } else {
            resources.getDrawable(R.drawable.splash_greeting, null)
        }
        val entrance = customEntrance ?: image(look.entrance) ?: return null
        val character = customCharacter ?: image(look.character) ?: return null
        val overlay = image(look.layer) ?: return null
        entrance.prepareToDraw()
        if (character !== entrance) character.prepareToDraw()
        overlay.prepareToDraw()
        SplashArtwork(
            letters,
            entrance,
            character,
            overlay,
            look,
            if (day.occasion == SplashOccasion.BIRTHDAY) SplashBirthdayWish(resources) else null,
        )
    } catch (_: IOException) {
        null
    } catch (_: Resources.NotFoundException) {
        null
    }
}
