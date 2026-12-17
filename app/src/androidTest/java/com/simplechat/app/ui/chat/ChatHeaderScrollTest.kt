package com.simplechat.app.ui.chat

import android.content.Intent
import android.content.res.Configuration
import androidx.activity.compose.setContent
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.ui.common.AssistantProfile
import com.simplechat.app.ui.common.LocalMotionEnabled
import com.simplechat.app.ui.theme.SimpleChatTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ChatHeaderScrollTest {
    @Test fun headerSettlesNearBottomWithMotion() = checkHeader(true)
    @Test fun headerSettlesNearBottomWithoutMotion() = checkHeader(false)

    private fun checkHeader(motion: Boolean) = runBlocking {
        val device = InstrumentationRegistry.getInstrumentation()
        assumeTrue(device.targetContext.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
        val activity = device.startActivitySync(
            Intent(device.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val result = CompletableDeferred<Result<Unit>>()
        val changes = mutableListOf<Boolean>()
        try {
            device.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        CompositionLocalProvider(LocalMotionEnabled provides motion) {
                            val density = LocalDensity.current
                            val list = rememberLazyListState(initialFirstVisibleItemIndex = Int.MAX_VALUE)
                            var detached by remember { mutableStateOf(false) }
                            var heightPx by remember { mutableIntStateOf(0) }
                            val reading = rememberReadingHistory(list, detached)
                            SideEffect { if (changes.lastOrNull() != reading) changes.add(reading) }
                            Box(Modifier.fillMaxSize()) {
                                val top = with(density) { (heightPx.toDp() - 10.dp).coerceAtLeast(12.dp) }
                                LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = top, bottom = 160.dp)) {
                                    items(40) { Spacer(Modifier.height(80.dp)) }
                                }
                                ChatTopBar(
                                    profile = AssistantProfile("阿烈", null, bundledAvatar = true),
                                    onMenu = {}, onOpenCard = {}, onVoiceChat = {}, onNewChat = {}, onGenerateImage = {},
                                    modifier = Modifier.onSizeChanged { heightPx = it.height },
                                    hasMessages = true, readingHistory = reading,
                                )
                            }
                            LaunchedEffect(Unit) {
                                suspend fun settle() {
                                    repeat(if (motion) 40 else 16) { withFrameNanos { } }
                                }
                                result.complete(runCatching {
                                    settle()
                                    list.scrollToBottom()
                                    detached = true
                                    // 只移动一次，距离小于顶栏收起时释放的高度。
                                    list.scrollBy(-with(density) { 12.dp.toPx() })
                                    assertTrue(list.canScrollForward)
                                    settle()
                                    assertEquals("A small scroll must not fold the header", listOf(false), changes)

                                    list.scrollBy(-with(density) { 260.dp.toPx() })
                                    settle()
                                    assertEquals(listOf(false, true), changes)

                                    list.scrollToBottom()
                                    settle()
                                    assertEquals(listOf(false, true, false), changes)

                                    list.scrollBy(-with(density) { 260.dp.toPx() })
                                    settle()
                                    assertEquals(listOf(false, true, false, true), changes)
                                    detached = false
                                    list.scrollToBottom()
                                    settle()
                                    assertEquals(listOf(false, true, false, true, false), changes)
                                })
                            }
                        }
                    }
                }
            }
            withTimeout(20_000) { result.await() }.getOrThrow()
        } finally {
            device.runOnMainSync { activity.finish() }
        }
    }
}
