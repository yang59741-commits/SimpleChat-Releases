package com.simplechat.app.zine

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import com.simplechat.app.ui.theme.ThemeMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineMilestoneStampTest {
    @Test
    fun smallestStampShowsFilledStarOnGoldInBothThemesAtLargeFontScale() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val themes = listOf(ThemeMode.LIGHT, ThemeMode.DARK)
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    Column(Modifier.statusBarsPadding().padding(12.dp)) {
                        for (theme in themes) {
                            SimpleChatTheme(themeMode = theme) {
                                CompositionLocalProvider(LocalDensity provides Density(3f, 2f)) {
                                    Row(Modifier.background(LocalChatColors.current.card).padding(8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        for (milestone in listOf(true, false)) {
                                            Box(Modifier.padding(4.dp)) {
                                                ZineCutoutStamp(
                                                    animal = ZineSeasonAnimal.WOLF, tone = ZineStampTone.AUTO,
                                                    size = 20.dp, tiltDeg = 0f, milestone = milestone,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            instrument.waitForIdleSync()
            val drawn = CountDownLatch(1)
            instrument.runOnMainSync {
                val view = activity.window.decorView
                if (Build.VERSION.SDK_INT >= 29 && view.isHardwareAccelerated) {
                    view.viewTreeObserver.registerFrameCommitCallback { drawn.countDown() }
                    view.invalidate()
                } else {
                    view.postOnAnimation { view.postOnAnimation { drawn.countDown() } }
                }
            }
            assertTrue("Stamp fixture did not draw a frame", drawn.await(5, TimeUnit.SECONDS))
            instrument.uiAutomation.waitForIdle(100, 5000)
            val root = checkNotNull(instrument.uiAutomation.rootInActiveWindow)
            val stamps = imageBounds(root, ZineSeasonAnimal.WOLF.id)
            val badges = imageBounds(root, activity.getString(R.string.zine_stamp_milestone))
            assertEquals("Both stamps in each theme must be visible", 4, stamps.size)
            assertEquals("Only milestone stamps should expose the badge", 2, badges.size)
            val capture = checkNotNull(instrument.uiAutomation.takeScreenshot())
            val image = if (capture.config == Bitmap.Config.HARDWARE) capture.copy(Bitmap.Config.ARGB_8888, false) else capture
            try {
                for ((row, theme) in themes.withIndex()) {
                    val gold = if (theme == ThemeMode.DARK) 0xfff0b85b.toInt() else 0xffd9942a.toInt()
                    val badge = badges[row]
                    val milestone = stamps[row * 2]
                    val ordinary = stamps[row * 2 + 1]
                    assertTrue("$theme badge should belong to the milestone stamp",
                        milestone.contains(badge.centerX(), badge.centerY()))
                    assertStar(image, badge, gold, theme)
                    val ordinaryCorner = Rect(badge).apply { offset(ordinary.left - milestone.left, ordinary.top - milestone.top) }
                    val goldArea = goldPixels(image, badge, gold)
                    assertTrue("$theme badge needs a visible gold ground", goldArea > badge.width() * badge.height() / 12)
                    assertTrue("$theme ordinary stamp should have no gold badge", goldPixels(image, ordinaryCorner, gold) < goldArea / 3)
                }
            } finally {
                if (image !== capture) image.recycle()
                capture.recycle()
            }
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    private fun imageBounds(root: AccessibilityNodeInfo, label: String): List<Rect> {
        val found = mutableListOf<Rect>()
        fun visit(node: AccessibilityNodeInfo) {
            if (node.isVisibleToUser && node.contentDescription?.toString() == label) {
                found += Rect().also(node::getBoundsInScreen)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
        }
        visit(root)
        return found.sortedWith(compareBy({ it.top }, { it.left }))
    }

    private fun closeTo(pixel: Int, target: Int) =
        abs(Color.red(pixel) - Color.red(target)) <= 20 &&
            abs(Color.green(pixel) - Color.green(target)) <= 20 &&
            abs(Color.blue(pixel) - Color.blue(target)) <= 20

    private fun goldPixels(image: Bitmap, bounds: Rect, gold: Int) = (bounds.top until bounds.bottom).sumOf { y ->
        (bounds.left until bounds.right).count { x -> closeTo(image.getPixel(x, y), gold) }
    }

    private fun assertStar(image: Bitmap, badge: Rect, gold: Int, theme: ThemeMode) {
        fun pixel(dx: Int, dy: Int) = image.getPixel(badge.centerX() + dx, badge.centerY() + dy)
        fun dark(dx: Int, dy: Int): Boolean {
            val p = pixel(dx, dy)
            return maxOf(Color.red(p), Color.green(p), Color.blue(p)) < 115
        }
        val r = minOf(badge.width(), badge.height()) / 2
        assertTrue("$theme star needs a filled center", (-1..1).sumOf { y -> (-1..1).count { x -> dark(x, y) } } >= 5)
        val tips = (2 until r).any { y ->
            closeTo(pixel(0, y), gold) && (2 until r).any { x -> dark(-x, y) && dark(x, y) }
        }
        assertTrue("$theme star needs separated lower points with gold between them", tips)
    }
}
