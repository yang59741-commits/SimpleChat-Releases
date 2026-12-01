package com.simplechat.app.ui.markdown

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingParagraphSizeTest {
    @Test
    fun firstDrawOfWrappedStreamingTextHasItsFinalNaturalHeight() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val short = "A note."
        val long = "$short " + "The next words wrap across several lines on the paper. ".repeat(3)
        var packet by mutableStateOf(short)
        val natural = FirstDraw()
        val before = FirstDraw()
        val after = FirstDraw()
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        CompositionLocalProvider(LocalStreamPresentation provides true) {
                            // Both siblings receive the same constraints. The reference starts
                            // at the final text, so its measurement has no previous size to animate.
                            Box(Modifier.width(192.dp)) {
                                MarkdownText(long, natural.modifier)
                                val presented = packet
                                MarkdownText(
                                    content = presented,
                                    modifier = if (presented == short) before.modifier else after.modifier,
                                    streaming = true,
                                    cursor = false,
                                )
                            }
                        }
                    }
                }
            }
            val initialHeight = before.height()
            val naturalHeight = natural.height()
            assertTrue("fixture should wrap onto several lines", naturalHeight > initialHeight * 2)
            instrument.runOnMainSync { packet = long }
            assertEquals("the new paragraph was drawn inside an interpolated height",
                naturalHeight, after.height())
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }

    private class FirstDraw {
        private val drawn = CountDownLatch(1)
        private val pixels = AtomicInteger(-1)
        val modifier = Modifier.drawWithContent {
            drawContent()
            if (pixels.compareAndSet(-1, size.height.toInt())) drawn.countDown()
        }

        fun height(): Int {
            assertTrue("paragraph was never drawn", drawn.await(15, TimeUnit.SECONDS))
            return pixels.get()
        }
    }
}
