package com.simplechat.app.ui.chat

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadingPositionScrollTest {
    @Test fun restoreVisibleMessageAndOffsetThenReturnToLatest() = runBlocking {
        val device = InstrumentationRegistry.getInstrumentation()
        val activity = device.startActivitySync(
            Intent(device.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val result = CompletableDeferred<Result<Unit>>()
        try {
            device.runOnMainSync {
                activity.setContent {
                    val list = rememberLazyListState(initialFirstVisibleItemIndex = Int.MAX_VALUE)
                    LazyColumn(
                        state = list,
                        modifier = Modifier.size(260.dp, 240.dp),
                        contentPadding = PaddingValues(top = 40.dp, bottom = 70.dp),
                    ) {
                        items(320, key = { "msg-$it" }) {
                            Spacer(Modifier.height(140.dp))
                        }
                    }
                    LaunchedEffect(list) {
                        result.complete(runCatching {
                            list.scrollToItem(84, 37)
                            val saved = requireNotNull(list.readingPosition("chat", detached = true))
                            assertEquals(ReadingPosition("chat", "msg-84", 37), saved)
                            assertNull(list.readingPosition("chat", detached = false))
                            list.scrollToItem(319, Int.MAX_VALUE / 2)
                            assertNull(list.readingPosition("chat", detached = true))
                            list.resumeReading(84, saved)
                            assertEquals(saved, list.readingPosition("chat", detached = true))
                            list.resumeReading(84, saved.copy(offsetPx = 50000))
                            assertEquals(saved.copy(offsetPx = 0), list.readingPosition("chat", detached = true))
                        })
                    }
                }
            }
            withTimeout(10_000) { result.await() }.getOrThrow()
        } finally {
            device.runOnMainSync { activity.finish() }
        }
    }
}
