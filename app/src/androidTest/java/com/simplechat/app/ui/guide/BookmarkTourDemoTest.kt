package com.simplechat.app.ui.guide

import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.ui.chat.TextBookmarkAction
import com.simplechat.app.ui.common.LocalMotionEnabled
import com.simplechat.app.ui.theme.SimpleChatTheme
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkTourDemoTest {
    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun tappingEachTabSelectsItsExplanationAndLongPressingSampleClearsSelection() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val explanations = mapOf(
            TextBookmarkAction.CLIP to activity.getString(R.string.tour_hold_clip),
            TextBookmarkAction.REMEMBER to activity.getString(R.string.tour_hold_remember),
            TextBookmarkAction.DRAW to activity.getString(R.string.tour_hold_draw),
        )
        val labels = explanations.keys.associateWith { it.action(activity) {}.label }
        val sample = activity.getString(R.string.tour_hold_sample)
        val chapter = TourChapter.CORE
        val player = TourPlayback(chapter, replay = true, saved = 0)
        player.goTo(chapter.steps.indexOfFirst { it.body == R.string.tour_text_hold })
        val opacity = Animatable(1f)
        var root: RootForTest? = null

        // Read the merged tree on the UI thread so the label and action belong to the same node.
        fun nodes(): List<SemanticsNode> = buildList {
            fun visit(node: SemanticsNode) {
                add(node)
                node.children.forEach(::visit)
            }
            root?.semanticsOwner?.rootSemanticsNode?.let(::visit)
        }
        fun SemanticsNode.hasText(text: String) =
            config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.contains(text) }
        fun SemanticsNode.isTab(item: TextBookmarkAction) =
            labels.getValue(item) in config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

        fun awaitSelection(expected: TextBookmarkAction?) {
            val deadline = SystemClock.uptimeMillis() + 5000
            var matches = false
            while (SystemClock.uptimeMillis() < deadline) {
                instrument.runOnMainSync {
                    val current = nodes()
                    matches = explanations.all { (item, explanation) ->
                        val tab = current.singleOrNull { it.isTab(item) }
                        val row = current.singleOrNull { it.hasText(explanation) }
                        val selected = item == expected
                        tab?.config?.getOrNull(SemanticsProperties.Selected) == selected &&
                            row?.config?.getOrNull(SemanticsProperties.Selected) == selected
                    }
                }
                if (matches) return
                SystemClock.sleep(16)
            }
            throw AssertionError("Timed out waiting for selected tab and explanation: $expected")
        }

        try {
            instrument.runOnMainSync {
                activity.setContent {
                    root = LocalView.current as RootForTest
                    SimpleChatTheme {
                        CompositionLocalProvider(LocalMotionEnabled provides false) {
                            TourOverlay(
                                player = player, target = null, opacity = opacity,
                                positioned = true, contents = false, onContents = {},
                            )
                        }
                    }
                }
            }
            awaitSelection(null)
            for (item in explanations.keys) {
                var clicked = false
                instrument.runOnMainSync {
                    val tab = nodes().single { it.isTab(item) }
                    clicked = tab.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
                }
                assertTrue("Click $item", clicked)
                awaitSelection(item)
            }
            var held = false
            instrument.runOnMainSync {
                val bubble = nodes().single { it.hasText(sample) }
                held = bubble.config.getOrNull(SemanticsActions.OnLongClick)?.action?.invoke() == true
            }
            assertTrue("Long press the sample bubble", held)
            awaitSelection(null)
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }
}
