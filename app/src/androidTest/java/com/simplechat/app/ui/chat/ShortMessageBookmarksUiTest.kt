package com.simplechat.app.ui.chat

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.LocalMessageBodyLines
import com.simplechat.app.ui.common.MessageBodyLines
import com.simplechat.app.ui.markdown.MarkdownWithMath
import com.simplechat.app.ui.markdown.ProvideFormulaRendering
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortMessageBookmarksUiTest {
    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun markdownReflowUpdatesLineCountAndShortActionsExposeOnlyAccessibleLabels() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val lines = MessageBodyLines()
        val body = mutableStateOf("A")
        val width = mutableStateOf(260.dp)
        val frame = mutableStateOf(CountDownLatch(1))
        val progresses = listOf(Animatable(1f))
        val drag = mutableFloatStateOf(0f)
        val action = MessageAction("Copy fixture", AppIcons.Copy, shortLabel = "Copy") {}
        val request = MessageBookmarkRequest(
            "fixture", false, Rect.Zero, 0f, actions = listOf(action), seed = 1, shortBody = true,
        )
        lateinit var root: RootForTest
        fun render(text: String, widthDp: Int = 260) {
            val drawn = CountDownLatch(1)
            instrument.runOnMainSync {
                body.value = text
                width.value = widthDp.dp
                frame.value = drawn
            }
            assertTrue("Waiting for layout of '$text'", drawn.await(5, TimeUnit.SECONDS))
        }
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    root = LocalView.current as RootForTest
                    SimpleChatTheme {
                        val drawn = frame.value
                        Box(Modifier.drawWithContent {
                            drawContent()
                            drawn.countDown()
                        }) {
                            if (body.value.isNotEmpty()) {
                                CompositionLocalProvider(LocalMessageBodyLines provides lines) {
                                    ProvideFormulaRendering {
                                        MarkdownWithMath(body.value, Modifier.width(width.value))
                                    }
                                }
                            } else {
                                ShortMessageBookmarks(
                                    ShortBookmarkPlacement(0, 0, 180, 180, above = true),
                                    request, request.actions, progresses, drag,
                                    motionEnabled = false, onAction = {},
                                )
                            }
                        }
                    }
                }
            }
            render("A")
            assertEquals(1, lines.total)
            render("A\n\nB")
            assertEquals(2, lines.total)
            assertTrue(lines.isShort)
            render("A\n\nB\n\nC")
            assertEquals(3, lines.total)
            assertFalse(lines.isShort)
            val prose = "One two three four five six seven eight nine ten"
            render(prose, 52)
            assertTrue(lines.total >= 3)
            val wrapped = lines.total
            render(prose)
            assertTrue(lines.total in 1 until wrapped)
            render("")
            assertEquals(0, lines.total)
            val buttons = mutableListOf<String>()
            val text = mutableListOf<String>()
            instrument.runOnMainSync {
                fun visit(node: SemanticsNode) {
                    val config = node.config
                    if (config.getOrNull(SemanticsProperties.Role) == Role.Button) {
                        buttons.addAll(config.getOrNull(SemanticsProperties.ContentDescription).orEmpty())
                    }
                    config.getOrNull(SemanticsProperties.Text)?.forEach { text.add(it.text) }
                    node.children.forEach(::visit)
                }
                visit(root.semanticsOwner.rootSemanticsNode)
            }
            assertEquals(listOf(action.label), buttons)
            assertTrue("Unexpected visible labels $text", text.isEmpty())
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }
}
