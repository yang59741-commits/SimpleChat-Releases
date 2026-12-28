package com.simplechat.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** 实心北针、镂空尾针，小尺寸下也能分清方向。 */
internal val AppIcons.AdventureCompass: ImageVector by lazy {
    val ink = SolidColor(Color.Black)
    ImageVector.Builder(
        name = "AdventureCompass",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(
            pathData = addPathNodes(
                "M2 12 A10 10 0 1 1 22 12 A10 10 0 1 1 2 12 Z " +
                    "M12 2 V4.5 M22 12 H20.5 M12 22 V20.5 M2 12 H3.5",
            ),
            stroke = ink,
            strokeLineWidth = 1.7f,
        )
        addPath(
            pathData = addPathNodes("M17 7 L14 14 L7 17 L10 10 Z"),
            stroke = ink,
            strokeLineWidth = 1.45f,
        )
        addPath(
            pathData = addPathNodes("M17 7 L14 14 L10 10 Z"),
            fill = ink,
        )
    }.build().crayonized()
}
