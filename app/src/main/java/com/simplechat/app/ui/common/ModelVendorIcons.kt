package com.simplechat.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * Monochrome 24×24 Compose [ImageVector] company-level AI vendor marks.
 *
 * Rendered crisp without `.crayonized()` jitter so intricate brand silhouettes stay legible at
 * 13–14dp inside a V3 paper-styled [ModelVendorBadge] container.
 *
 * Design notes & attribution:
 * - Clean monochrome geometric marks inspired by Simple Icons (CC0 1.0) and Lobe Icons (MIT).
 * - All brand trademarks belong to their respective owners and are used descriptively to identify
 *   the model manufacturer connected by the user.
 * - Strictly avoids four-pointed star motifs (see `AGENTS.md`): Google uses the "G" lettermark
 *   and [ModelVendor.UNKNOWN] uses a neutral isometric cube (overridable via `fallbackIcon`).
 */
internal object ModelVendorIcons {

    private fun vendorVector(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()

    private fun ImageVector.Builder.svgFill(
        d: String,
        fillType: PathFillType = PathFillType.NonZero,
    ) {
        addPath(
            pathData = addPathNodes(d),
            pathFillType = fillType,
            fill = SolidColor(Color.Black),
        )
    }

    private fun ImageVector.Builder.svgStroke(
        d: String,
        width: Float = 1.9f,
        cap: StrokeCap = StrokeCap.Round,
        join: StrokeJoin = StrokeJoin.Round,
    ) {
        addPath(
            pathData = addPathNodes(d),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = cap,
            strokeLineJoin = join,
        )
    }

    /** OpenAI: 6-fold interlocking hexagonal blossom knot. */
    private val OpenAi: ImageVector by lazy {
        vendorVector("VendorOpenAi") {
            svgStroke(
                "M 9.85 13.24 L 9.85 6.72 A 4.30 4.30 0 1 1 18.44 7.00 " +
                    "M 9.85 10.76 L 15.50 7.50 A 4.30 4.30 0 1 1 19.55 15.08 " +
                    "M 12.00 9.52 L 17.65 12.78 A 4.30 4.30 0 1 1 13.11 20.08 " +
                    "M 14.15 10.76 L 14.15 17.28 A 4.30 4.30 0 1 1 5.56 17.00 " +
                    "M 14.15 13.24 L 8.50 16.50 A 4.30 4.30 0 1 1 4.45 8.92 " +
                    "M 12.00 14.48 L 6.35 11.22 A 4.30 4.30 0 1 1 10.89 3.92",
                width = 1.75f,
            )
        }
    }

    /** ByteDance (Doubao / Seedream): iconic 4 beveled vertical bars. */
    private val ByteDance: ImageVector by lazy {
        vendorVector("VendorByteDance") {
            svgFill(
                "M 2.2 4.4 L 5.6 5.4 V 18.6 L 2.2 19.6 Z " +
                    "M 7.6 10.6 L 11.0 9.6 V 18.2 L 7.6 19.2 Z " +
                    "M 13.0 8.2 L 16.4 9.2 V 20.6 L 13.0 19.6 Z " +
                    "M 18.4 4.4 L 21.8 3.4 V 17.6 L 18.4 18.6 Z",
            )
        }
    }

    /** Google: iconic "G" lettermark (intentionally avoids Gemini's four-pointed star). */
    private val Google: ImageVector by lazy {
        vendorVector("VendorGoogle") {
            svgFill(
                "M 12.00 10.25 H 21.34 A 9.50 9.50 0 1 1 19.06 5.64 " +
                    "L 16.38 8.05 A 5.90 5.90 0 1 0 17.63 13.75 H 12.00 Z",
            )
        }
    }

    /** Anthropic: bold geometric "A" paired with a parallel slanted slash. */
    private val Anthropic: ImageVector by lazy {
        vendorVector("VendorAnthropic") {
            svgFill(
                "M 7.5 5.0 H 10.3 L 15.6 19.0 H 12.7 L 11.5 15.7 H 6.3 L 5.1 19.0 H 2.2 Z " +
                    "M 8.9 8.4 L 7.1 13.3 H 10.7 Z " +
                    "M 13.9 5.0 H 16.7 L 21.8 19.0 H 19.0 Z",
                fillType = PathFillType.EvenOdd,
            )
        }
    }

    /** DeepSeek: monochrome whale silhouette with raised forked tail and eye cutout. */
    private val DeepSeek: ImageVector by lazy {
        vendorVector("VendorDeepSeek") {
            svgFill(
                "M 16.2 12.0 C 15.6 8.3 12.8 6.4 9.2 6.4 C 5.3 6.4 2.6 9.0 2.6 12.5 " +
                    "C 2.6 16.2 5.6 18.2 10.2 18.2 C 13.9 18.2 16.4 16.4 17.8 13.9 " +
                    "C 19.4 14.2 20.9 13.5 21.5 11.9 C 20.1 12.1 19.1 11.7 18.5 10.9 " +
                    "C 19.6 10.1 20.4 8.7 20.1 7.0 C 18.4 7.7 17.2 9.4 16.8 11.1 " +
                    "C 16.6 11.5 16.4 11.8 16.2 12.0 Z " +
                    "M 6.8 11.2 A 1.15 1.15 0 1 0 6.8 13.5 A 1.15 1.15 0 1 0 6.8 11.2 Z",
                fillType = PathFillType.EvenOdd,
            )
        }
    }

    /** Alibaba (Qwen / Wan): 6-pointed crystalline hex emblem with hollow hexagon center. */
    private val Alibaba: ImageVector by lazy {
        vendorVector("VendorAlibaba") {
            svgFill(
                "M 12.00 2.20 L 14.90 6.98 L 20.49 7.10 L 17.80 12.00 L 20.49 16.90 L 14.90 17.02 " +
                    "L 12.00 21.80 L 9.10 17.02 L 3.51 16.90 L 6.20 12.00 L 3.51 7.10 L 9.10 6.98 Z " +
                    "M 12.00 8.80 L 14.77 10.40 V 13.60 L 12.00 15.20 L 9.23 13.60 V 10.40 Z",
                fillType = PathFillType.EvenOdd,
            )
        }
    }

    /** Zhipu (GLM / Z.ai): bold architectural "Z" mark. */
    private val Zhipu: ImageVector by lazy {
        vendorVector("VendorZhipu") {
            svgFill(
                "M 4.2 4.4 H 19.8 V 7.3 L 9.2 16.7 H 19.8 V 19.6 H 4.2 V 16.7 L 14.8 7.3 H 4.2 Z",
            )
        }
    }

    /** Moonshot (Kimi): crescent moon with small circular orbital dot (no star). */
    private val Moonshot: ImageVector by lazy {
        vendorVector("VendorMoonshot") {
            svgFill(
                "M 10.99 3.80 A 8.60 8.60 0 1 0 19.59 14.31 A 6.80 6.80 0 0 1 10.99 3.80 Z " +
                    "M 17.20 5.50 A 2.10 2.10 0 1 0 17.20 9.70 A 2.10 2.10 0 1 0 17.20 5.50 Z",
            )
        }
    }

    /** xAI (Grok): asymmetric diagonal slash "X" with right vertical pillar. */
    private val XAi: ImageVector by lazy {
        vendorVector("VendorXAi") {
            svgFill(
                "M 3.2 8.8 H 6.6 L 11.2 14.8 L 9.5 17.0 Z " +
                    "M 17.0 4.0 H 20.6 L 9.0 20.0 H 5.4 Z " +
                    "M 17.4 12.6 L 20.4 8.6 V 20.0 H 17.4 Z",
            )
        }
    }

    /** Black Forest Labs (FLUX): geometric peak with angled left slash cutout. */
    private val BlackForestLabs: ImageVector by lazy {
        vendorVector("VendorBlackForestLabs") {
            svgFill(
                "M 11.0 4.2 H 13.2 L 21.2 19.6 H 17.9 L 12.1 8.3 L 8.0 16.2 H 11.2 L 12.8 19.6 H 2.8 Z",
            )
        }
    }

    /** MiniMax: 5 horizontal pill bars arranged in a circular silhouette. */
    private val MiniMax: ImageVector by lazy {
        vendorVector("VendorMiniMax") {
            svgStroke(
                "M 8.2 5.2 H 15.8 " +
                    "M 5.0 8.6 H 19.0 " +
                    "M 3.8 12.0 H 20.2 " +
                    "M 5.0 15.4 H 19.0 " +
                    "M 8.2 18.8 H 15.8",
                width = 2.15f,
            )
        }
    }

    /** Tencent (Hunyuan): twin interlocking circular swirl arcs. */
    private val Tencent: ImageVector by lazy {
        vendorVector("VendorTencent") {
            svgStroke(
                "M 12.00 3.20 A 8.80 8.80 0 0 1 20.47 14.39 C 19.35 17.90 15.40 16.80 13.20 13.80 " +
                    "C 11.60 11.60 9.60 10.60 7.40 11.40 " +
                    "M 12.00 20.80 A 8.80 8.80 0 0 1 3.53 9.61 C 4.65 6.10 8.60 7.20 10.80 10.20 " +
                    "C 12.40 12.40 14.40 13.40 16.60 12.60",
                width = 2.0f,
            )
        }
    }

    /** Xiaomi (MiMo): squircle frame enclosing geometric "mi" monogram. */
    private val Xiaomi: ImageVector by lazy {
        vendorVector("VendorXiaomi") {
            svgStroke(
                "M 7.2 3.2 H 16.8 Q 20.8 3.2 20.8 7.2 V 16.8 Q 20.8 20.8 16.8 20.8 " +
                    "H 7.2 Q 3.2 20.8 3.2 16.8 V 7.2 Q 3.2 3.2 7.2 3.2 Z " +
                    "M 6.8 15.8 V 8.8 H 11.5 Q 13.4 8.8 13.4 10.7 V 15.8 " +
                    "M 10.1 11.5 V 15.8 " +
                    "M 16.8 8.8 V 15.8",
                width = 1.85f,
            )
        }
    }

    /** Meta (Llama): sculpted continuous infinity loop. */
    private val Meta: ImageVector by lazy {
        vendorVector("VendorMeta") {
            svgStroke(
                "M 6.6 7.4 C 4.2 7.4 2.7 9.7 2.7 12.4 C 2.7 15.1 4.2 16.8 6.4 16.8 " +
                    "C 8.9 16.8 10.5 14.1 12.0 11.7 C 13.5 9.3 15.1 7.2 17.5 7.2 " +
                    "C 19.8 7.2 21.3 9.3 21.3 12.2 C 21.3 15.0 19.8 16.8 17.6 16.8 " +
                    "C 15.2 16.8 13.6 14.4 12.0 12.0 C 10.4 9.6 8.9 7.4 6.6 7.4 Z",
                width = 2.15f,
            )
        }
    }

    /** Midjourney: stylized twin-sail boat gliding above a wave. */
    private val Midjourney: ImageVector by lazy {
        vendorVector("VendorMidjourney") {
            svgStroke(
                "M 11.6 4.2 Q 16.6 9.0 16.4 14.4 H 11.4 Q 12.4 9.6 11.6 4.2 Z " +
                    "M 8.2 7.4 Q 10.8 10.6 10.6 14.4 H 5.2 Q 7.4 11.4 8.2 7.4 Z " +
                    "M 3.2 16.8 H 20.8 Q 18.8 19.4 12.0 19.4 Q 5.2 19.4 3.2 16.8 Z",
                width = 1.75f,
            )
        }
    }

    /** Ideogram: bold geometric "i" pillar with circular tittle. */
    private val Ideogram: ImageVector by lazy {
        vendorVector("VendorIdeogram") {
            svgFill(
                "M 12.0 3.0 A 2.35 2.35 0 1 0 12.0 7.7 A 2.35 2.35 0 1 0 12.0 3.0 Z " +
                    "M 8.4 9.8 H 14.2 V 17.4 H 16.4 V 20.4 H 7.6 V 17.4 H 9.8 V 12.6 H 8.4 Z",
            )
        }
    }

    /** Recraft: bold geometric "R" with round counter cutout. */
    private val Recraft: ImageVector by lazy {
        vendorVector("VendorRecraft") {
            svgFill(
                "M 5.4 3.8 H 13.2 C 16.9 3.8 19.0 5.8 19.0 9.0 C 19.0 11.5 17.6 13.3 15.2 13.9 " +
                    "L 19.4 20.2 H 15.4 L 11.7 14.4 H 8.8 V 20.2 H 5.4 Z " +
                    "M 8.8 6.8 V 11.5 H 12.9 C 14.6 11.5 15.6 10.6 15.6 9.15 " +
                    "C 15.6 7.7 14.6 6.8 12.9 6.8 Z",
                fillType = PathFillType.EvenOdd,
            )
        }
    }

    /** Stability AI: bold geometric "S" ribbon. */
    private val Stability: ImageVector by lazy {
        vendorVector("VendorStability") {
            svgStroke(
                "M 17.6 6.6 C 16.3 4.8 14.2 4.0 11.7 4.0 C 8.3 4.0 6.2 5.7 6.2 8.0 " +
                    "C 6.2 10.4 8.2 11.4 12.0 12.0 C 15.8 12.6 17.8 13.7 17.8 16.1 " +
                    "C 17.8 18.5 15.6 20.0 12.1 20.0 C 9.4 20.0 7.2 19.0 6.0 17.1",
                width = 2.75f,
            )
        }
    }

    /** Neutral isometric 3D cube for unknown / unrecognized models. */
    private val Unknown: ImageVector by lazy {
        vendorVector("VendorUnknownCube") {
            svgStroke(
                "M 12.00 2.80 L 19.97 7.40 V 16.60 L 12.00 21.20 L 4.03 16.60 V 7.40 Z " +
                    "M 4.03 7.40 L 12.00 12.00 L 19.97 7.40 " +
                    "M 12.00 12.00 V 21.20",
                width = 1.9f,
            )
        }
    }

    internal fun iconFor(vendor: ModelVendor): ImageVector = when (vendor) {
        ModelVendor.OPENAI -> OpenAi
        ModelVendor.BYTEDANCE -> ByteDance
        ModelVendor.GOOGLE -> Google
        ModelVendor.ANTHROPIC -> Anthropic
        ModelVendor.DEEPSEEK -> DeepSeek
        ModelVendor.ALIBABA -> Alibaba
        ModelVendor.ZHIPU -> Zhipu
        ModelVendor.MOONSHOT -> Moonshot
        ModelVendor.XAI -> XAi
        ModelVendor.BLACK_FOREST_LABS -> BlackForestLabs
        ModelVendor.MINIMAX -> MiniMax
        ModelVendor.TENCENT -> Tencent
        ModelVendor.XIAOMI -> Xiaomi
        ModelVendor.META -> Meta
        ModelVendor.MIDJOURNEY -> Midjourney
        ModelVendor.IDEOGRAM -> Ideogram
        ModelVendor.RECRAFT -> Recraft
        ModelVendor.STABILITY -> Stability
        ModelVendor.UNKNOWN -> Unknown
    }
}

private val VendorBadgeShape = SketchShape(
    topLeft = 6.dp to 7.dp,
    topRight = 7.dp to 6.dp,
    bottomRight = 6.dp to 7.dp,
    bottomLeft = 7.dp to 6.dp,
)

@Composable
internal fun ModelVendorBadge(
    vendor: ModelVendor,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    size: Dp = 22.dp,
    iconSize: Dp = 14.dp,
    fallbackIcon: ImageVector? = null,
) {
    val colors = LocalChatColors.current
    val background = if (selected) colors.capsuleSelected else colors.fieldBackground
    val borderColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else colors.outline
    val tint = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
    }
    val glyph = if (vendor == ModelVendor.UNKNOWN) {
        fallbackIcon ?: ModelVendorIcons.iconFor(vendor)
    } else {
        ModelVendorIcons.iconFor(vendor)
    }

    Box(
        modifier = modifier
            .size(size)
            .background(background, VendorBadgeShape)
            .border(1.dp, borderColor, VendorBadgeShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = glyph,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
internal fun ModelVendorBadge(
    modelId: String?,
    modifier: Modifier = Modifier,
    fallback: ModelVendor = ModelVendor.UNKNOWN,
    selected: Boolean = false,
    size: Dp = 22.dp,
    iconSize: Dp = 14.dp,
    fallbackIcon: ImageVector? = null,
) {
    val vendor = remember(modelId, fallback) { ModelVendor.fromModelId(modelId, fallback) }
    ModelVendorBadge(
        vendor = vendor,
        modifier = modifier,
        selected = selected,
        size = size,
        iconSize = iconSize,
        fallbackIcon = fallbackIcon,
    )
}
