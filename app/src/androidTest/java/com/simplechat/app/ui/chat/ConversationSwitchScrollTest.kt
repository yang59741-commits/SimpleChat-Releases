package com.simplechat.app.ui.chat

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationSwitchScrollTest {
    @Test
    fun firstLongConversationDrawSkipsInterveningRowsAndPinsTallTail() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val oldCount = 6
        val newCount = 320
        val count = mutableIntStateOf(oldCount)
        val list = LazyListState(firstVisibleItemIndex = Int.MAX_VALUE)
        val measured = mutableSetOf<Int>()
        val oldDraw = CompletableDeferred<Int>()
        val newDraw = CompletableDeferred<Result<Unit>>()
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    Box {
                        LazyColumn(
                            state = list,
                            contentPadding = PaddingValues(top = 8.dp, bottom = 17.dp),
                            modifier = Modifier.size(240.dp, 160.dp).drawWithContent {
                                drawContent()
                                val info = list.layoutInfo
                                val tail = info.visibleItemsInfo.lastOrNull() ?: return@drawWithContent
                                if (info.totalItemsCount == oldCount) oldDraw.complete(tail.index)
                                if (info.totalItemsCount == newCount && !newDraw.isCompleted) {
                                    newDraw.complete(runCatching {
                                        assertEquals(newCount - 1, tail.index)
                                        assertTrue(tail.size > size.height)
                                        assertFalse(list.canScrollForward)
                                        assertEquals(info.viewportEndOffset - info.afterContentPadding, tail.offset + tail.size)
                                        assertTrue("Measured ${measured.size} rows", measured.size < newCount / 10)
                                    })
                                }
                            },
                        ) {
                            val rows = count.intValue
                            items(rows, key = { "$rows-$it" }) { index ->
                                val tall = rows == newCount && index == rows - 1
                                Spacer(Modifier.height(if (tall) 480.dp else 52.dp).layout { measurable, constraints ->
                                    if (rows == newCount) measured.add(index)
                                    val child = measurable.measure(constraints)
                                    layout(child.width, child.height) { child.place(0, 0) }
                                })
                            }
                        }
                    }
                }
            }
            // A new list state has already consumed its initial position against the old messages.
            assertEquals(oldCount - 1, withTimeout(10_000) { oldDraw.await() })
            instrument.runOnMainSync {
                count.intValue = newCount
                list.requestBottomForMeasure(newCount - 1)
            }
            withTimeout(10_000) { newDraw.await() }.getOrThrow()
        } finally {
            instrument.runOnMainSync { activity.finish() }
        }
    }
}
