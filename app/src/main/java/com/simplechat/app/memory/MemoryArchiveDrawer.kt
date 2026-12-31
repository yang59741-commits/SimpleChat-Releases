package com.simplechat.app.memory

import android.content.res.Resources
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.simplechat.app.R
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.guideAnchor

private const val DrawerTravelFraction = 0.28f
internal const val ArchiveGroundAspectRatio = 960f / 540f
private const val DrawerWidthRatioInGround = 600f / 960f
private const val DrawerLeftRatioInGround = 180f / 960f
private const val DrawerTopRatioInGround = 108f / 540f

// 全部是 nodpi 位图。整组就绪后一起展示，避免抽屉各层先后出现。
internal class DrawerArtwork(resources: Resources) {
    val leaves = resources.memoryLayer(R.drawable.memory_drawer_ground_leaves)
    val recess = resources.memoryLayer(R.drawable.memory_warehouse_drawer_recess)
    val boxLip = resources.memoryLayer(R.drawable.memory_warehouse_drawer_box_lip)
    val trayBack = resources.memoryLayer(R.drawable.memory_warehouse_drawer_tray_back)
    val folders = resources.memoryLayer(R.drawable.memory_warehouse_drawer_folders)
    val trayFront = resources.memoryLayer(R.drawable.memory_warehouse_drawer_tray_front)
    val autumnTop = resources.memoryLayer(R.drawable.memory_drawer_autumn_top)
}

/** Clipped right-hand opening polygon so the inner drawer glides cleanly out of the box left-to-right. */
private val DrawerEmergeClipShape = GenericShape { size, _ ->
    moveTo(size.width * 0.395f, size.height * 0.470f)
    lineTo(size.width * 0.672f, size.height * 0.236f)
    lineTo(size.width * 0.695f, size.height * 0.255f)
    lineTo(size.width * 0.705f, 0f)
    lineTo(size.width, 0f)
    lineTo(size.width, size.height)
    lineTo(size.width * 0.395f, size.height)
    close()
}

/**
 * Long-term public warehouse scene below the fold:
 * fallen withered autumn leaves scattered around a sideways honey-oak single drawer
 * topped with a dry autumn twig, curled yellow leaves, and fallen petals.
 */
@Composable
internal fun ArchiveDrawerStage(
    artwork: DrawerArtwork?,
    groundWidth: Dp,
    count: Int,
    selected: Boolean,
    dimmed: Boolean,
    showActivityDot: Boolean,
    dark: Boolean,
    motion: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val openProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (motion) spring(dampingRatio = 0.72f, stiffness = 280f) else snap(),
        label = "drawerSlide",
    )
    val folderPop by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (motion) spring(dampingRatio = 0.56f, stiffness = 260f) else snap(),
        label = "drawerFoldersPop",
    )
    val contentAlpha by animateFloatAsState(
        targetValue = if (dimmed) 0.82f else 1f,
        animationSpec = if (motion) tween(160) else snap(),
        label = "drawerAlpha",
    )
    val artworkFilter = memoryNightArtworkFilter(dark)
    val shadowColor = if (dark) Color.Black else Color(0xFF2D2119)
    val shadowAlpha = if (dark) 0.42f else 0.18f

    // 首屏时抽屉在屏外。保留布局和可访问性节点，滚动定位不等位图解码。
    val blank = remember { ColorPainter(Color.Transparent) }
    val groundLeavesPainter = artwork?.leaves ?: blank
    val recessPainter = artwork?.recess ?: blank
    val boxLipPainter = artwork?.boxLip ?: blank
    val trayBackPainter = artwork?.trayBack ?: blank
    val foldersPainter = artwork?.folders ?: blank
    val trayFrontPainter = artwork?.trayFront ?: blank
    val autumnTopPainter = artwork?.autumnTop ?: blank

    val groundHeight = groundWidth / ArchiveGroundAspectRatio
    val drawerWidth = groundWidth * DrawerWidthRatioInGround
    val drawerHeight = drawerWidth / MemoryZone.CABINET_ASPECT_RATIO

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            modifier = Modifier
                .width(groundWidth)
                .aspectRatio(ArchiveGroundAspectRatio)
                .graphicsLayer {
                    alpha = contentAlpha
                    compositingStrategy = if (contentAlpha < 0.99f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                }
                .clickable(interactionSource = null, indication = null, onClick = onSelect),
        ) {
            // Scattered withered autumn leaves & fallen petals resting on the ground around the drawer
            Image(
                painter = groundLeavesPainter,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                colorFilter = artworkFilter,
                modifier = Modifier.fillMaxSize().zIndex(0f),
            )
            // Sideways single-drawer wooden box nested inside the fallen-leaf clearing
            Box(
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absolutePadding(
                        left = groundWidth * DrawerLeftRatioInGround,
                        top = groundHeight * DrawerTopRatioInGround,
                    )
                    .size(drawerWidth, drawerHeight)
                    .guideAnchor(GuideTarget.ArchiveDrawer)
                    .zIndex(1f)
                    .graphicsLayer {
                        // Keep closed box balanced inside the leaf ring, gliding naturally when opened
                        translationX = (1f - openProgress) * size.width * DrawerTravelFraction * 0.36f
                    },
            ) {
                // 0. Soft tabletop drop shadow under the outer oak box
                Image(
                    painter = boxLipPainter,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    colorFilter = ColorFilter.tint(shadowColor),
                    modifier = Modifier.fillMaxSize().zIndex(0f).graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        translationX = 2.dp.toPx()
                        translationY = 5.dp.toPx()
                        alpha = shadowAlpha
                    },
                )
                // 1. Dark interior opening recess
                Image(
                    painter = recessPainter,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    colorFilter = artworkFilter,
                    modifier = Modifier.fillMaxSize().zIndex(1f),
                )
                // 2. Stationary outer honey-oak box base
                Image(
                    painter = boxLipPainter,
                    contentDescription = stringResource(MemoryZone.WAREHOUSE.sheetTitleRes),
                    contentScale = ContentScale.FillBounds,
                    colorFilter = artworkFilter,
                    modifier = Modifier.fillMaxSize().zIndex(2f),
                )
                // 3. Clipped right-hand emerging viewport for the sliding tray & popping folders
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(3f)
                        .clip(DrawerEmergeClipShape),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationX = -(1f - openProgress) * size.width * DrawerTravelFraction
                                translationY = -(1f - openProgress) * size.height * 0.168f
                            },
                    ) {
                        Image(
                            painter = trayFrontPainter,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            colorFilter = ColorFilter.tint(shadowColor),
                            modifier = Modifier.fillMaxSize().graphicsLayer {
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                                translationX = 2.dp.toPx()
                                translationY = 4.5.dp.toPx()
                                alpha = shadowAlpha * 0.8f
                            },
                        )
                        Image(
                            painter = trayBackPainter,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            colorFilter = artworkFilter,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Image(
                            painter = foldersPainter,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            colorFilter = artworkFilter,
                            modifier = Modifier.fillMaxSize().graphicsLayer {
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                                translationY = size.height * (0.11f * (1f - folderPop) - 0.025f * folderPop)
                                alpha = (folderPop * 1.4f).coerceIn(0f, 1f)
                            },
                        )
                        Image(
                            painter = trayFrontPainter,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            colorFilter = artworkFilter,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                // 4. Outer box front lip re-layered cleanly on top for a razor-sharp seam
                Image(
                    painter = boxLipPainter,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    colorFilter = artworkFilter,
                    modifier = Modifier.fillMaxSize().zIndex(4f),
                )
                // 5. Dry autumn twig with withered yellow leaves & fallen petals resting flush on top lid
                Image(
                    painter = autumnTopPainter,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    colorFilter = artworkFilter,
                    modifier = Modifier.fillMaxSize().zIndex(5f),
                )
            }
        }
        BrainZonePill(
            zone = MemoryZone.WAREHOUSE,
            count = count,
            selected = selected,
            showDot = showActivityDot,
            dotColor = MaterialTheme.colorScheme.primary,
            onClick = onSelect,
            modifier = Modifier.graphicsLayer {
                translationY = -(2.dp.toPx() * openProgress)
                alpha = if (dimmed) 0.88f else 1f
            },
        )
    }
}
