@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.App
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.ui.common.LocalMotionEnabled
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingBookmarkNavigationTest {
    private val device = InstrumentationRegistry.getInstrumentation()

    @Test fun restoreFromAssistantTail() = exercise(replies = 1)

    @Test fun animatedPawHandsOffToBackToBottom() = exercise(replies = 1, motion = true)

    @Test fun latestRequestDuringGripCancelsPendingRestore() =
        exercise(replies = 1, motion = true, interrupt = true)

    @Test fun restoreWhenLastRowIsAUserMessage() = exercise(replies = 0)

    @Test fun bookmarkClearsBothVariantControls() = exercise(replies = 2)

    @Test fun stickerSuggestionsKeepTheBookmarkAccessibleUntilTheMeterReturns() =
        exercise(replies = 1, suggestions = true)

    private fun exercise(
        replies: Int, motion: Boolean = false, interrupt: Boolean = false, suggestions: Boolean = false,
    ) = runBlocking {
        val app = device.targetContext.applicationContext as App
        val name = "reading-${UUID.randomUUID()}"
        val db = AppDatabase.build(app, "$name.db")
        try {
            val repo = ChatRepository(db, app)
            val id = repo.createConversation(ConversationMode.CREATIVE, "DEEPSEEK", "fixture", title = "Reading")
            val rows = List(32) { repo.appendUserMessage(id, "Reading fixture row [$it]") }
            repeat(replies) { repo.addActiveVariant(id, rows.last().id, MessageRole.ASSISTANT, "Fixture reply $it") }
            val target = rows[10]
            val positions = listOf(ReadingPosition(id, target.id, 0))
            app.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
                .putString("recent", Json.encodeToString(positions)).apply()

            val vm = withContext(Dispatchers.Main) {
                with(app.container) {
                    ChatViewModel(chatApi, settingsStore, repo, "fixture", mediaConfigStore, memoryEngine,
                        imageGenerationController, medicationStore)
                }
            }
            try {
                val ready = CompletableDeferred<Unit>()
                device.runOnMainSync { vm.openConversation(id, onOpened = { ready.complete(Unit) }) }
                withTimeout(15_000) { ready.await() }
                checkNavigation(vm, name, target.content, rows.last().content, replies > 1, motion, interrupt, suggestions)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        } finally {
            db.close()
            app.deleteDatabase("$name.db")
            app.deleteSharedPreferences(name)
        }
    }

    private fun checkNavigation(
        vm: ChatViewModel, prefs: String, target: String, tail: String, variants: Boolean, motion: Boolean,
        interrupt: Boolean, suggestions: Boolean,
    ) {
        val activity = device.startActivitySync(
            Intent(device.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        val context = object : ContextWrapper(activity) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences(if (name == "chat_reading") prefs else name, mode)
        }
        val resume = activity.getString(R.string.chat_resume_reading)
        val bottom = activity.getString(R.string.chat_scroll_bottom)
        val preview = motion && InstrumentationRegistry.getArguments().getString("pawPreview") == "true"
        val requestLatest = mutableStateOf(false)
        val latestHandled = CountDownLatch(1)
        lateinit var root: RootForTest
        try {
            device.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        CompositionLocalProvider(LocalContext provides context, LocalMotionEnabled provides motion) {
                            if (interrupt || suggestions) root = LocalView.current as RootForTest
                            ChatScreen(
                                vm, conversations = emptyList(), onOpenDrawer = {}, onNewConversation = {},
                                scrollToLatestRequested = requestLatest.value,
                                onScrolledToLatest = {
                                    requestLatest.value = false
                                    latestHandled.countDown()
                                },
                            )
                        }
                    }
                }
            }
            await("latest messages with bookmark") {
                find(tail) != null && find(target) == null && find(resume) != null && find(bottom) == null
            }
            if (motion) {
                val stats = activity.getString(R.string.stats_context_usage)
                await("paw above context meter") {
                    val paw = find(resume) ?: return@await false
                    val meter = find(stats) ?: return@await false
                    paw.screenRect().centerY() < meter.screenRect().top
                }
            }
            if (suggestions) {
                val stats = activity.getString(R.string.stats_context_usage)
                val strip = activity.getString(R.string.sticker_suggest_a11y)
                val draft = "抱抱加油好开心"
                await("editor with context meter") { editor() != null && find(stats) != null }
                val input = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, draft)
                }
                assertTrue(checkNotNull(editor()).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, input))
                await("accessible mini bookmark and suggestion strip with hidden meter") {
                    find(strip) != null && find(resume) != null && editor() != null && find(stats) == null
                }
                device.runOnMainSync {
                    // 无障碍节点包含扩展热区，绘制位置按 Compose 的实际布局边界核对。
                    fun SemanticsNode.walk(): List<SemanticsNode> = listOf(this) + children.flatMap { it.walk() }
                    val nodes = root.semanticsOwner.unmergedRootSemanticsNode.walk()
                    fun boundsOf(label: String) = nodes.first {
                        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                    }.boundsInWindow
                    val bar = boundsOf(strip)
                    val paw = boundsOf(resume)
                    val field = nodes.first { it.config.getOrNull(SemanticsActions.SetText) != null }.boundsInWindow
                    assertTrue(!bar.isEmpty && !paw.isEmpty && !field.isEmpty)
                    assertTrue("strip=$bar paw=$paw field=$field", bar.bottom <= paw.top && paw.bottom <= field.top)
                }
                await("bookmark persists after suggestions close") {
                    find(strip) == null && find(resume) != null && find(stats) == null
                }
                await("restored meter and unchanged draft") {
                    find(stats) != null && find(resume) != null && editor()?.text?.toString() == draft
                }
            }
            if (variants) {
                val bookmark = bounds(resume)
                for (action in listOf(R.string.msg_variant_prev, R.string.msg_variant_next)) {
                    val control = bounds(activity.getString(action))
                    assertFalse("Bookmark $bookmark covers variant control $control", Rect.intersects(bookmark, control))
                }
            }
            if (interrupt) {
                // 同一主线程回调内触发两个动作，避免慢设备在注入下一次点击之前已握完爪。
                device.runOnMainSync {
                    assertTrue(root.semanticsOwner.rootSemanticsNode.clickNamed(resume))
                    requestLatest.value = true
                }
                assertTrue("Latest request was not consumed", latestHandled.await(10, TimeUnit.SECONDS))
                // 此时本来就在尾部。必须等过握爪的延迟跳转窗口，才能检查最后落点。
                val scale = Settings.Global.getFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
                SystemClock.sleep((ReadingBookmarkGrabMs * 2 * scale.coerceAtLeast(1f)).toLong())
                await("latest after interrupted grip") {
                    find(tail) != null && find(target) == null && find(resume) == null && find(bottom) == null
                }
                return
            }
            if (preview) SystemClock.sleep(1_000)
            tap(resume)
            await("saved message after bookmark hands off to back-to-bottom") {
                find(target) != null && find(tail) == null && find(resume) == null && find(bottom) != null
            }
            if (preview) SystemClock.sleep(1_000)
            tap(bottom)
            await("back at latest") { find(tail) != null && find(target) == null && find(resume) == null && find(bottom) == null }
        } finally {
            device.runOnMainSync { activity.finish() }
            device.waitForIdleSync()
        }
    }

    private fun SemanticsNode.clickNamed(label: String): Boolean {
        if (config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true) {
            return config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
        }
        return children.any { it.clickNamed(label) }
    }

    private fun editor() = findVisible { it.isEditable }

    private fun find(label: String) = findVisible { it.text?.toString() == label || it.contentDescription?.toString() == label }

    private fun findVisible(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && matches(node)) return node
            return (0 until node.childCount).firstNotNullOfOrNull { node.getChild(it)?.let(::visit) }
        }
        return device.uiAutomation.rootInActiveWindow?.let(::visit)
    }

    private fun AccessibilityNodeInfo.screenRect() = Rect().also { getBoundsInScreen(it) }

    private fun bounds(label: String) = checkNotNull(find(label)) { label }.screenRect()

    // 真实点击能发现覆盖层截获手势的问题，无障碍 ACTION_CLICK 会跳过命中测试。
    private fun tap(label: String) {
        val bounds = bounds(label)
        val down = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            try { device.sendPointerSync(event) } finally { event.recycle() }
        }
    }

    private fun await(description: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15_000
        do {
            device.waitForIdleSync()
            if (Build.VERSION.SDK_INT >= 34) device.uiAutomation.clearCache()
            if (condition()) return
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < end)
        throw AssertionError("Timed out waiting for $description")
    }
}
