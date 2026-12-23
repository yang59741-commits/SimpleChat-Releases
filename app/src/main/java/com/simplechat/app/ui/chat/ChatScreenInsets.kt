package com.simplechat.app.ui.chat

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.BottomTabInsetState
import com.simplechat.app.ui.ImeSuppressedState
import com.simplechat.app.ui.LocalBottomTabInset
import com.simplechat.app.ui.LocalImeSuppressed
import com.simplechat.app.ui.effectiveBottomInsetPx

internal class ChatScreenBounds {
    val hostOriginHolder = HostOriginHolder()
    val hostHeightPxHolder = intArrayOf(0)
    var hostWidthPx by mutableIntStateOf(0)
    val fabBoundsHolder = AnchorBoundsHolder()
    val readingResumeBoundsHolder = AnchorBoundsHolder()
    val backToBottomCoords = arrayOfNulls<LayoutCoordinates>(1)
    val readingResumeCoords = arrayOfNulls<LayoutCoordinates>(1)
    var topBarHeight by mutableIntStateOf(0)
    var composerTopInRoot by mutableFloatStateOf(Float.NaN)
    var statsChipRectInRoot by mutableStateOf(Rect.Zero)
    val composerInset = ComposerInsetState()
}

internal class ChatScreenInsets(
    val bounds: ChatScreenBounds,
    val density: Density,
    val screenHeightPx: Int,
    val bottomTabInset: BottomTabInsetState,
    val imeSuppressed: ImeSuppressedState,
    val navBarInsets: WindowInsets,
    val imeInsets: WindowInsets,
    val compactComposer: State<Boolean>,
    val showComposerFade: State<Boolean>,
) {
    val topBarPadding get() = with(density) { bounds.topBarHeight.toDp() }
    val compactHeaderWidth get() = if (compactComposer.value) 300.dp else 0.dp

    @Composable
    fun padding(fixed: PaddingValues): PaddingValues = rememberComposerPadding(
        fixed, bounds.composerInset, bottomTabInset, imeSuppressed, navBarInsets, imeInsets,
    )
}

@Composable
internal fun rememberChatScreenInsets(): ChatScreenInsets {
    val density = LocalDensity.current
    val bottomTabInset = LocalBottomTabInset.current
    val imeSuppressed = LocalImeSuppressed.current
    val navBarInsets = WindowInsets.navigationBars
    val imeInsets = WindowInsets.ime
    val bounds = remember { ChatScreenBounds() }
    val composerInset = bounds.composerInset
    val showComposerFade = remember(composerInset) { derivedStateOf { composerInset.contentHeightPx > 0 } }
    val config = LocalConfiguration.current
    val landscape = config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val screenHeightPx = with(density) { config.screenHeightDp.dp.roundToPx() }
    val compactComposer = remember(landscape, screenHeightPx, density, imeInsets, imeSuppressed) {
        derivedStateOf {
            val imeHeight = if (imeSuppressed.suppressed) 0 else imeInsets.getBottom(density)
            needsCompactChatComposer(
                landscape, screenHeightPx, imeHeight, bounds.topBarHeight, with(density) { 120.dp.roundToPx() },
            )
        }
    }

    return remember(bounds, density, screenHeightPx, bottomTabInset, imeSuppressed, navBarInsets, imeInsets, compactComposer) {
        ChatScreenInsets(
            bounds, density, screenHeightPx, bottomTabInset, imeSuppressed, navBarInsets,
            imeInsets, compactComposer, showComposerFade,
        )
    }
}

@Stable
internal class ComposerInsetState {
    /** 输入区自身内容高度（不含底栏 / 导航栏 / 输入法留白）。 */
    var contentHeightPx by mutableIntStateOf(0)
}

@Composable
private fun rememberComposerPadding(
    fixed: PaddingValues,
    composerInset: ComposerInsetState,
    bottomTabInset: BottomTabInsetState,
    imeSuppressed: ImeSuppressedState,
    navBarInsets: WindowInsets,
    imeInsets: WindowInsets,
): PaddingValues {
    val density = LocalDensity.current
    return remember(fixed, composerInset, bottomTabInset, imeSuppressed, navBarInsets, imeInsets, density) {
        object : PaddingValues by fixed {
            // Read composer content height and animated IME / tab bar inset during measurement, without recomposing.
            override fun calculateBottomPadding(): Dp {
                val totalPx = composerInset.contentHeightPx + with(density) {
                    effectiveBottomInsetPx(bottomTabInset, imeSuppressed, navBarInsets, imeInsets)
                }
                return fixed.calculateBottomPadding() + with(density) { totalPx.toDp() }
            }
        }
    }
}
