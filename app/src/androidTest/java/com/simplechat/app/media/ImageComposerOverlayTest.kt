package com.simplechat.app.media

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.PointF
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.AppContainer
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
@Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
class ImageComposerOverlayTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    private fun await(description: String, details: () -> String = { "" }, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10_000
        do {
            var done = false
            instrument.runOnMainSync { done = check() }
            if (done) return
            SystemClock.sleep(25)
        } while (SystemClock.uptimeMillis() < end)
        throw AssertionError("$description ${details()}".trimEnd())
    }

    private fun SemanticsNode.walk(): List<SemanticsNode> = listOf(this) + children.flatMap { it.walk() }

    @Test fun lastReplyClearsFloatingControlsAndMultilinePromptCanBeSent() {
        val app = instrument.targetContext.applicationContext
        val run = "image-overlay-${UUID.randomUUID()}"
        val dir = File(app.cacheDir, run).apply { check(mkdirs()) }
        val prefs = CopyOnWriteArraySet<String>()
        val isolated = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = dir
            override fun getSharedPreferences(name: String, mode: Int) =
                app.getSharedPreferences("$run-$name".also(prefs::add), mode)
        }
        val services = AppContainer(Instrumentation.newApplication(Application::class.java, isolated))
        val draft = ImageComposerDraft()
        val submitted = AtomicReference<MediaPanelGeneratePayload>()
        val activity = instrument.startActivitySync(
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            val records = (1..14).map { n ->
                ImageGeneration(id = "synthetic-$n", prompt = "Synthetic history $n", createdAt = n.toLong(),
                    sourceConversationId = run, status = if (n == 14) ImageGenerationStatus.INTERRUPTED else ImageGenerationStatus.STOPPED)
            }
            runBlocking {
                assertEquals(records.size, services.imageHistoryStore.restoreRecords(records))
                services.imageGenerationController.awaitReady()
            }
            var view: View? = null
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        val host = LocalView.current
                        SideEffect { view = host }
                        MediaPanel(
                            draft = draft, conversationId = run, conversationTitle = "Fixture", conversationTitles = emptyMap(),
                            onImageGenerated = {}, onClose = {}, onGenerateRequest = { payload, accepted ->
                                submitted.set(payload)
                                accepted()
                            },
                            canGenerateRequest = true, submitting = false, onHistoryImagesDeleted = {},
                            onNewConversation = {}, onOpenConversation = {}, container = services,
                        )
                    }
                }
            }
            fun nodes() = (view as? RootForTest)?.semanticsOwner?.unmergedRootSemanticsNode?.walk().orEmpty()
            fun SemanticsNode.textIs(value: String) = config.getOrNull(SemanticsProperties.Text)?.any { it.text == value } == true
            val lastReply = activity.getString(R.string.imagegen_history_interrupted)
            val watermark = activity.getString(R.string.imagegen_opt_watermark_on)
            fun button(label: Int): SemanticsNode? {
                val description = activity.getString(label)
                return nodes().firstOrNull { n ->
                    n.config.getOrNull(SemanticsActions.OnClick) != null && n.walk().any {
                        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true
                    }
                }
            }
            val density = activity.resources.displayMetrics.density
            fun usualSize(node: SemanticsNode) =
                abs(node.boundsInWindow.width - 44 * density) <= 1 && abs(node.boundsInWindow.height - 44 * density) <= 1
            fun tap(label: Int) {
                val point = PointF()
                await("No enabled, visible button for ${activity.getString(label)}") {
                    val node = button(label) ?: return@await false
                    val rect = node.boundsInWindow
                    if (rect.isEmpty || SemanticsProperties.Disabled in node.config) return@await false
                    val offset = IntArray(2)
                    activity.window.decorView.getLocationOnScreen(offset)
                    point.set(rect.center.x + offset[0], rect.center.y + offset[1])
                    true
                }
                val down = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
                    try { instrument.sendPointerSync(event) } finally { event.recycle() }
                }
            }
            await("History must sit immediately before New chat and all three header buttons must match the chat sizing") {
                val back = button(R.string.action_back) ?: return@await false
                val history = button(R.string.imagegen_history_open) ?: return@await false
                val newChat = button(R.string.topbar_new_chat) ?: return@await false
                val gap = newChat.boundsInWindow.left - history.boundsInWindow.right
                listOf(back, history, newChat).all(::usualSize) && back.boundsInWindow.right <= history.boundsInWindow.left &&
                    abs(history.boundsInWindow.center.y - newChat.boundsInWindow.center.y) <= 1 && gap in 0f..(12 * density + 1)
            }
            await("An empty prompt should leave the 44dp send button disabled") {
                button(R.string.input_send)?.let { usualSize(it) && SemanticsProperties.Disabled in it.config } == true
            }
            // CrayonSheet owns a Dialog window. Inspect its virtual descendants explicitly:
            // provider-side text searches need not traverse Compose's accessibility nodes.
            val ui = instrument.uiAutomation
            val originalFlags = checkNotNull(ui.serviceInfo).flags
            fun setFlags(flags: Int) {
                ui.serviceInfo = checkNotNull(ui.serviceInfo).apply { this.flags = flags }
            }
            try {
                setFlags(originalFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS)
                tap(R.string.imagegen_history_open)
                await("Tapping history did not open a separate window") { !activity.hasWindowFocus() }
                val title = activity.getString(R.string.imagegen_history_title)
                val sessions = activity.getString(R.string.gallery_tab_sessions)
                fun contains(node: AccessibilityNodeInfo?, label: String): Boolean {
                    node ?: return false
                    if (node.text?.contains(label) == true || node.contentDescription?.contains(label) == true) return true
                    return (0 until node.childCount).any { contains(node.getChild(it), label) }
                }
                val deadline = SystemClock.uptimeMillis() + 10_000
                while (ui.windows.none { window ->
                    val root = window.root
                    root?.packageName == activity.packageName && contains(root, title) && contains(root, sessions)
                }) {
                    if (SystemClock.uptimeMillis() >= deadline) throw AssertionError("Opened window did not expose the image gallery title and sessions tab")
                    SystemClock.sleep(40)
                }
                instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                await("Closing history did not return focus to the composer") { activity.hasWindowFocus() }
            } finally {
                setFlags(originalFlags)
            }
            await("History did not expose scrolling to the final reply") {
                nodes().firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.ScrollToIndex)?.action }
                    ?.invoke(records.size * 2 - 1) == true
            }
            fun awaitPinnedTail(stage: String, previousHeight: Float = 0f): Float {
                var previousLayout = emptyList<Rect?>()
                var stableSince = 0L
                var fieldHeight = 0f
                var observation = ""
                await("$stage: the last reply must clear the controls at the scroll limit", { observation }) {
                    val tree = nodes()
                    val list = tree.firstOrNull { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null }
                    val field = tree.firstOrNull { it.config.getOrNull(SemanticsActions.SetText) != null }
                    val options = tree.firstOrNull { it.textIs(watermark) }
                    val tail = tree.firstOrNull { it.textIs(lastReply) }
                    val range = list?.config?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                    val value = range?.value?.invoke()
                    val max = range?.maxValue?.invoke()
                    val rect = tail?.boundsInWindow
                    val layout = listOf(rect, list?.boundsInWindow, field?.boundsInWindow, options?.boundsInWindow)
                    val now = SystemClock.uptimeMillis()
                    if (previousLayout != layout) {
                        stableSince = now
                        previousLayout = layout
                    }
                    observation = "range=$value/$max tail=$rect size=${tail?.size} chip=${options?.boundsInWindow} " +
                        "field=${field?.boundsInWindow} list=${list?.boundsInWindow} previousHeight=$previousHeight stable=${now - stableSince}ms"
                    if (list == null || field == null || options == null || now - stableSince < 240L) return@await false
                    fieldHeight = field.boundsInWindow.height
                    fieldHeight > previousHeight && value != null && max != null && value >= max &&
                        tail != null && rect != null && !rect.isEmpty && rect.height >= tail.size.height - 1 &&
                        rect.bottom <= options.boundsInWindow.top && list.boundsInWindow.bottom >= field.boundsInWindow.bottom
                }
                return fieldHeight
            }
            val initialHeight = awaitPinnedTail("Empty editor")
            val prompt = "Blue pencil\nTwo small clouds\nWarm light"
            await("The prompt editor did not accept text") {
                nodes().firstOrNull { it.config.getOrNull(SemanticsActions.SetText) != null }
                    ?.config?.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(prompt)) == true
            }
            await("The multiline draft did not reach the editor") {
                nodes().any { it.config.getOrNull(SemanticsProperties.EditableText)?.text == prompt }
            }
            awaitPinnedTail("Multiline editor", previousHeight = initialHeight)
            tap(R.string.input_send)
            await("The floating send control did not dispatch the edited prompt") { submitted.get()?.prompt == prompt }
        } finally {
            instrument.runOnMainSync { activity.finish() }
            instrument.waitForIdleSync()
            prefs.forEach { app.deleteSharedPreferences(it) }
            dir.deleteRecursively()
        }
    }
}
