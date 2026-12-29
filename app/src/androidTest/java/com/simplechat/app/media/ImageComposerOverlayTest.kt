package com.simplechat.app.media

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.PointF
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.AppContainer
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    @Test fun studioSwipesAndThumbnailSelectionKeepHoldComparisonSeparateFromTap() {
        val variants = listOf(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNQcGgAAAFkAOHHE8n2AAAAAElFTkSuQmCC",
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4H2oMAAPeAYg+TNG3AAAAAElFTkSuQmCC",
        ).mapIndexed { i, data ->
            ImageGeneration(
                id = "v$i", sourceMessageId = "u", prompt = "fixture", status = ImageGenerationStatus.SUCCEEDED,
                image = Attachment(Attachment.Kind.IMAGE, "$i.png", "image/png", data, width = 1, height = 1),
            )
        }
        val group = groupStudioTurns(variants).single()
        val selected = mutableIntStateOf(1)
        val choose: (Int) -> Unit = { selected.intValue = it }
        var opens = 0
        var view: View? = null
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        val host = LocalView.current
                        SideEffect { view = host }
                        val index = selected.intValue
                        Column(Modifier.padding(top = 48.dp, start = 24.dp).width(240.dp)) {
                            StudioPolaroidCard(
                                image = checkNotNull(variants[index].image), options = ImageOptions(), seconds = 0,
                                vaultLabels = emptyList(), favorite = false, hasOriginal = false, reveal = false,
                                onOpen = { opens++ },
                                variantGroup = group, variantIndex = index, onVariantChange = choose,
                            )
                            StudioArtworkActionRow(
                                showActions = true, favorite = false, referenced = false, attachedToChat = false,
                                canEditDraft = true, canSubmit = true, submitting = false,
                                onCircleEdit = {}, onRedraw = {}, onReuse = {}, onSave = {}, onSaveAs = {},
                                onToggleFavorite = {}, onToggleReference = {}, onAttachToChat = {},
                                onClipToZine = {}, onMintSticker = {}, onSaveToVault = {},
                                onCopyPrompt = {}, onDelete = {},
                                variantGroup = group, variantIndex = index, onVariantChange = choose,
                            )
                        }
                    }
                }
            }
            fun nodes() = (view as? RootForTest)?.semanticsOwner?.unmergedRootSemanticsNode?.walk().orEmpty()
            fun bounds(label: String): Rect {
                var rect = Rect.Zero
                await("Missing $label") {
                    rect = nodes().firstOrNull {
                        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
                    }?.boundsInWindow ?: Rect.Zero
                    !rect.isEmpty
                }
                return rect
            }
            fun touch(rect: Rect, swipe: Int = 0, hold: () -> Unit = {}) {
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, fraction: Float) = instrument.runOnMainSync {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                        rect.center.x + rect.width * fraction, rect.center.y, 0)
                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    try { activity.dispatchTouchEvent(event) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, -0.3f * swipe)
                try {
                    if (swipe != 0) {
                        send(MotionEvent.ACTION_MOVE, 0f)
                        send(MotionEvent.ACTION_MOVE, 0.3f * swipe)
                    }
                    hold()
                } finally { send(MotionEvent.ACTION_UP, 0.3f * swipe) }
            }
            fun artwork() = bounds(activity.getString(R.string.imagegen_image_a11y))
            fun version(n: Int) = bounds(activity.getString(R.string.studio_variant_position, n, 2))
            val peek = activity.getString(R.string.studio_variant_peeking, 1)
            fun comparing() = nodes().any { it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == peek } == true }
            touch(artwork(), swipe = 1)
            version(1)
            touch(artwork(), swipe = -1)
            version(2)
            touch(artwork()) { await("Hold should show v1") { comparing() } }
            await("Release should restore v2") { !comparing() && selected.intValue == 1 }
            touch(version(2))
            touch(bounds(activity.getString(R.string.studio_variant_description, 1, activity.getString(R.string.studio_variant_ready))))
            version(1)
            instrument.runOnMainSync { assertEquals(0, opens) }
            touch(artwork())
            await("Only a tap should open the viewer") { opens == 1 }
        } finally {
            instrument.runOnMainSync { activity.finish() }
            instrument.waitForIdleSync()
        }
    }

    @Test fun lastReplyClearsFloatingControlsAndMultilinePromptCanBeSent() {
        val app = instrument.targetContext.applicationContext
        val run = "image-overlay-${UUID.randomUUID()}"
        val dir = File(app.cacheDir, run).apply { check(mkdirs()) }
        val prefs = CopyOnWriteArraySet<String>()
        val holdConfig = AtomicReference<CountDownLatch>()
        val paused = CountDownLatch(1)
        val isolated = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = dir
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val isolatedPrefs = app.getSharedPreferences("$run-$name".also(prefs::add), mode)
                if (name != "simplechat_media") return isolatedPrefs
                return object : SharedPreferences by isolatedPrefs {
                    override fun getString(key: String?, defValue: String?): String? {
                        val gate = holdConfig.get()?.takeIf { key == "config" }
                            ?: return isolatedPrefs.getString(key, defValue)
                        check(Looper.myLooper() != Looper.getMainLooper())
                        paused.countDown()
                        check(gate.await(30, TimeUnit.SECONDS))
                        return null
                    }
                }
            }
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
            val ratioChip = activity.getString(R.string.imagegen_ratio_auto)
            fun button(label: Int): SemanticsNode? {
                val description = activity.getString(label)
                return nodes().firstOrNull { n ->
                    n.config.getOrNull(SemanticsActions.OnClick) != null && n.walk().any {
                        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true
                    }
                }
            }
            val density = activity.resources.displayMetrics.density
            fun matchesButtonSize(node: SemanticsNode, layoutDp: Int): Boolean {
                val bounds = node.boundsInWindow
                val touch = node.touchBoundsInRoot
                return abs(bounds.width - layoutDp * density) <= 1 && abs(bounds.height - layoutDp * density) <= 1 &&
                    touch.width >= 48 * density - 1 && touch.height >= 48 * density - 1
            }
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
                listOf(back, history, newChat).all { matchesButtonSize(it, layoutDp = 48) } &&
                    back.boundsInWindow.right <= history.boundsInWindow.left &&
                    abs(history.boundsInWindow.center.y - newChat.boundsInWindow.center.y) <= 1 && gap in 0f..(12 * density + 1)
            }
            await("The disabled 44dp send button should keep its 48dp touch target") {
                button(R.string.input_send)?.let {
                    matchesButtonSize(it, layoutDp = 44) && SemanticsProperties.Disabled in it.config
                } == true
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
                    val options = tree.firstOrNull { it.textIs(ratioChip) }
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
                        rect.bottom <= minOf(field.boundsInWindow.top, options.boundsInWindow.top) &&
                        list.boundsInWindow.bottom >= maxOf(field.boundsInWindow.bottom, options.boundsInWindow.bottom)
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

            // Pause this one request before it can acquire any configuration or reach the provider.
            val controller = services.imageGenerationController
            val release = CountDownLatch(1)
            holdConfig.set(release)
            val id = controller.submit("Synthetic pending image", sourceConversationId = run)
            try {
                assertTrue("Request never paused", paused.await(5, TimeUnit.SECONDS))
                val stopLabel = activity.getString(R.string.live_action_stop)
                await("An empty draft should keep Stop in the composer only") {
                    button(R.string.input_stop) != null && nodes().none { it.textIs(stopLabel) }
                }
                val next = "Keep this draft"
                await("Cannot draft while drawing") {
                    nodes().firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.SetText)?.action }
                        ?.invoke(AnnotatedString(next)) == true
                }
                await("A new draft should disable Send and expose a separate Stop") {
                    val send = button(R.string.input_send) ?: return@await false
                    if (SemanticsProperties.Disabled !in send.config) return@await false
                    nodes().firstOrNull { node ->
                        SemanticsActions.OnClick in node.config && node.walk().any { it.textIs(stopLabel) }
                    }?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
                }
                release.countDown()
                await("Stopping the request should keep the next draft") {
                    controller.state.value.records.any { it.id == id && it.status == ImageGenerationStatus.STOPPED } &&
                        draft.prompt.value.text == next && nodes().none { it.textIs(stopLabel) }
                }
            } finally {
                controller.stop(id)
                release.countDown()
                runBlocking { withTimeout(10_000) { controller.await(id) } }
                holdConfig.set(null)
            }
        } finally {
            instrument.runOnMainSync { activity.finish() }
            instrument.waitForIdleSync()
            prefs.forEach { app.deleteSharedPreferences(it) }
            dir.deleteRecursively()
        }
    }
}
