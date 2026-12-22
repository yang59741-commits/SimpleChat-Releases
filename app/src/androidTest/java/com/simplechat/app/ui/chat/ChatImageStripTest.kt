package com.simplechat.app.ui.chat

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.MainActivity
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.media.VisionDescriptions
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatImageStripTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()

    private val photo = Attachment(
        Attachment.Kind.IMAGE, "a.png", "image/png",
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNQcGgAAAFkAOHHE8n2AAAAAElFTkSuQmCC",
        width = 1, height = 1,
    )

    @Test fun sentAlbumsAndCollapsedDuplicateDraftUseTheirOwnIndices() {
        val notes = Attachment(Attachment.Kind.TEXT, "notes.txt", data = "fixture")
        val caption = VisionDescriptions.attachment(0, "cached")
        val other = photo.copy(name = "b.png")
        val sent = listOf(photo, notes, other, caption, photo.copy(), photo, photo.copy(name = "last.png"))
        val repeated = photo.copy(name = "pending.png")
        val fourth = photo.copy(name = "fourth.png")
        val draft = listOf(repeated, notes.copy(name = "draft.txt"), other, caption, repeated.copy(), fourth)
        val events = CopyOnWriteArrayList<String>()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        Column(Modifier.statusBarsPadding().width(280.dp)) {
                            MessageAttachments(
                                sent, onOpenImage = { events.add("file:${it.name}") }, inUserBubble = true,
                                onOpenImageAt = { events.add("sent:$it") },
                            )
                            PendingAttachmentsRow(
                                draft, onRemove = { events.add("remove:$it") }, onOpen = { events.add("draft:$it") },
                            )
                        }
                    }
                }
            }
            click(activity.getString(R.string.chat_image_position, 4, photo.name))
            assertNull(find(caption.name))
            assertNull(find(activity.getString(R.string.chat_images_more, 2)))
            click(activity.getString(R.string.chat_image_position, 5, "last.png"))
            click(notes.name)
            click(activity.getString(R.string.chat_image_position, 3, photo.name))
            click(activity.getString(R.string.chat_images_more, 1))
            click(activity.getString(R.string.chat_image_position, 4, fourth.name))
            click(activity.getString(R.string.chat_images_collapse))
            click(activity.getString(R.string.chat_image_position, 3, repeated.name))
            click(activity.getString(R.string.chat_image_remove, 3))
            assertEquals(listOf("sent:3", "sent:4", "file:notes.txt", "sent:2", "draft:5", "draft:4", "remove:4"), events)
        } finally {
            instrument.runOnMainSync { activity.finish() }
            instrument.waitForIdleSync()
        }
    }

    @Test fun imageOnlyMessagesKeepMenuAndPreviewGesturesSeparate() {
        val single = UiMessage("one", MessageRole.USER, "", attachments = listOf(photo))
        val strip = UiMessage("many", MessageRole.USER, "", attachments = List(5) { photo.copy(name = "image-$it.png") })
        val events = CopyOnWriteArrayList<String>()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        Column(Modifier.statusBarsPadding().width(280.dp)) {
                            for (message in listOf(single, strip)) {
                                UserBubble(
                                    message,
                                    onClick = { events.add("edit") },
                                    onLongClick = { events.add("menu:" + message.id) },
                                    onOpenImageAt = { events.add(message.id + ":" + it) },
                                )
                            }
                        }
                    }
                }
            }
            val singleAlbum = activity.getString(R.string.chat_image_position, 1, photo.name)
            val fourthAlbum = activity.getString(R.string.chat_image_position, 4, "image-3.png")
            click(singleAlbum)
            holdAndRelease(singleAlbum)
            click(fourthAlbum)
            holdAndRelease(fourthAlbum)
            assertEquals(listOf("one:0", "menu:one", "many:3", "menu:many"), events)
            val first = bounds(activity.getString(R.string.chat_image_position, 1, "image-0.png"))
            val second = bounds(activity.getString(R.string.chat_image_position, 2, "image-1.png"))
            val density = activity.resources.displayMetrics.density
            assertEquals(54f * density, bounds(singleAlbum).width().toFloat(), 1f)
            assertEquals(54f * density, first.width().toFloat(), 1f)
            assertEquals(54f * density, second.width().toFloat(), 1f)
            assertEquals(4f * density, (second.left - first.right).toFloat(), 1f)
        } finally {
            instrument.runOnMainSync { activity.finish() }
            instrument.waitForIdleSync()
        }
    }

    // 真实按下和抬起，确认长按书脊只打开菜单，不会再触发预览。
    private fun holdAndRelease(label: String) {
        val rect = Rect().also { requireNotNull(find(label)).getBoundsInScreen(it) }
        val start = SystemClock.uptimeMillis()
        fun send(action: Int) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, rect.exactCenterX(), rect.exactCenterY(), 0)
            try {
                instrument.sendPointerSync(event)
            } finally {
                event.recycle()
            }
        }
        send(MotionEvent.ACTION_DOWN)
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout().toLong() + 200)
        send(MotionEvent.ACTION_UP)
        instrument.waitForIdleSync()
    }

    @Test fun narrowBubbleOpensMixedFilesByFullNameAndImagesByPhotoIndex() {
        val title = "海岸旅行手记.旧灯塔和海边小镇的三天.第十二期.修订版"
        val notes = Attachment(Attachment.Kind.TEXT, "$title.md", data = "notes")
        val pdf = Attachment(Attachment.Kind.ORIGINAL, "$title.pdf", "application/pdf", "JVBERi0xLjc=")
        val audio = Attachment(Attachment.Kind.ORIGINAL, "潮汐和晚风.m4a", "audio/mp4", "AQID")
        val brokenVideo = Attachment(Attachment.Kind.ORIGINAL, "最后一班渡轮.mp4", "video/mp4", "AAECAw==")
        val second = photo.copy(name = "b.png")
        val sent = listOf(notes, photo, audio, pdf, second, brokenVideo)
        val files = CopyOnWriteArrayList<Attachment>()
        val images = CopyOnWriteArrayList<Int>()
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        Column(Modifier.statusBarsPadding().width(224.dp)) {
                            MessageAttachments(
                                sent, onOpenImage = { files.add(it) }, inUserBubble = true,
                                onOpenImageAt = { images.add(it) },
                            )
                        }
                    }
                }
            }
            val firstAlbum = activity.getString(R.string.chat_image_position, 1, photo.name)
            val secondAlbum = activity.getString(R.string.chat_image_position, 2, second.name)
            click(secondAlbum)
            // 上层为手记、相册、唱片，下层为 PDF、相册、录像带。
            val upper = listOf(notes.name, firstAlbum, audio.name).map { bounds(it) }
            val lower = listOf(pdf.name, secondAlbum, brokenVideo.name).map { bounds(it) }
            for (row in listOf(upper, lower)) {
                assertTrue(row.zipWithNext().all { (left, right) -> left.centerX() < right.centerX() })
                assertTrue(row.all { it.centerY() in row.first().top..row.first().bottom })
            }
            assertTrue(lower.minOf { it.top } >= upper.maxOf { it.bottom })
            val clickOrder = listOf(pdf, brokenVideo, notes, audio)
            for (file in clickOrder) {
                click(file.name)
                assertEquals(file.name, find(file.name)?.contentDescription?.toString())
            }
            click(firstAlbum)
            assertEquals(clickOrder, files)
            assertEquals(listOf(1, 0), images)
        } finally {
            instrument.runOnMainSync { activity.finish() }
            instrument.waitForIdleSync()
        }
    }

    @Test fun singleFileFillsTheSameNarrowShelfWidth() {
        val book = Attachment(Attachment.Kind.TEXT, "手记.md", data = "notes")
        withNarrowShelf(listOf(book)) { events ->
            click(book.name)
            assertEquals(listOf(book.name), events)
        }
    }

    @Test fun narrowShelfUsesTwoRowsBeforeScrolling() {
        val books = List(5) { Attachment(Attachment.Kind.TEXT, "旅行手记${it + 1}.md", data = "notes") }
        withNarrowShelf(books) { events ->
            click(books.last().name)
            val first = bounds(books.first())
            val last = bounds(books.last())
            assertTrue(last.top >= first.bottom)
            for (book in books) {
                val item = requireNotNull(find(book.name))
                assertTrue(generateSequence(item) { it.parent }.none {
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT in it.actionList
                })
                val center = Rect().also { item.getBoundsInScreen(it) }.centerY()
                assertTrue(center in first.top..first.bottom || center in last.top..last.bottom)
            }
            assertEquals(listOf(books.last().name), events)
        }
    }

    @Test fun overflowingRowsScrollTogetherAndKeepFileClicksSeparateFromMessageLongPress() {
        val books = List(12) { Attachment(Attachment.Kind.TEXT, "旅行手记${it + 1}.md", data = "notes") }
        val record = Attachment(Attachment.Kind.ORIGINAL, "潮汐.m4a", "audio/mp4", "AQID")
        val tape = Attachment(Attachment.Kind.ORIGINAL, "渡轮.mp4", "video/mp4", "AAECAw==")
        val shelf = books.take(2) + record + books.drop(2) + tape
        withNarrowShelf(shelf) { events ->
            click(books.first().name)
            val first = bounds(books.first())
            val second = bounds(books[1])
            assertTrue(second.centerX() > first.centerX() && second.centerY() in first.top..first.bottom)
            assertNull(find(tape.name))
            scrollToFile(shelf, tape)
            click(tape.name)
            assertNull(find(books.first().name))
            assertTrue(bounds(tape).top >= first.bottom)
            // Compose 可能将文件名放在按钮的子节点，操作应派发给实际可点击的按钮。
            val last = generateSequence(find(tape.name)) { it.parent }.first { it.isClickable }
            assertTrue(last.isLongClickable)
            assertTrue(last.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
            instrument.waitForIdleSync()
            assertEquals(listOf(books.first().name, tape.name, "menu"), events)
            holdAndRelease(tape.name)
            assertEquals(listOf(books.first().name, tape.name, "menu", "menu"), events)
        }
    }

    private fun bounds(file: Attachment) = bounds(file.name)

    private fun bounds(label: String): Rect {
        val target = generateSequence(find(label)) { it.parent }.first { it.isClickable }
        return Rect().also { target.getBoundsInScreen(it) }
    }

    private fun withNarrowShelf(shelf: List<Attachment>, verify: (List<String>) -> Unit) {
        val events = CopyOnWriteArrayList<String>()
        var availableWidth = 0
        var shelfWidth = 0
        val activity = instrument.startActivitySync(
            Intent(instrument.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            instrument.runOnMainSync {
                activity.setContent {
                    SimpleChatTheme {
                        Column(Modifier.statusBarsPadding().width(200.dp).onSizeChanged { availableWidth = it.width }) {
                            MessageAttachments(
                                shelf, onOpenImage = { events.add(it.name) }, inUserBubble = true,
                                modifier = Modifier.onSizeChanged { shelfWidth = it.width },
                                onLongClick = { events.add("menu") },
                            )
                        }
                    }
                }
            }
            verify(events)
            assertTrue(availableWidth > 0)
            assertEquals(availableWidth, shelfWidth)
        } finally {
            instrument.runOnMainSync { activity.finish() }
            instrument.waitForIdleSync()
        }
    }

    private fun scrollToFile(shelf: List<Attachment>, target: Attachment) {
        val goal = shelf.indexOf(target)
        val deadline = SystemClock.uptimeMillis() + 8_000
        var lastAnchor = -1
        while (SystemClock.uptimeMillis() < deadline) {
            if (find(target.name) != null) return
            val index = shelf.indexOfFirst { find(it.name) != null }
            if (index >= 0 && index != lastAnchor && index != goal) {
                val row = generateSequence(find(shelf[index].name)) { it.parent }.firstOrNull { it.isScrollable }
                if (row != null) {
                    val action = if (goal > index) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT
                        else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT
                    // 横滑到底时，操作列表可能先于目标附件的可见状态更新。等下一帧读取目标，
                    // 只派发滚动容器仍提供的方向，避免在末端重复翻页。
                    if (action in row.actionList) {
                        assertTrue("Cannot scroll to ${target.name}", row.performAction(action.id))
                        instrument.uiAutomation.waitForIdle(400, 3_000)
                        lastAnchor = index
                    }
                }
            }
            SystemClock.sleep(40)
        }
        throw AssertionError("Missing shelf item ${target.name}")
    }

    private fun find(label: String): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            node ?: return null
            if (node.isVisibleToUser && (node.text?.lines()?.contains(label) == true || node.contentDescription?.toString() == label)) {
                return node
            }
            return (0 until node.childCount).firstNotNullOfOrNull { visit(node.getChild(it)) }
        }
        return visit(instrument.uiAutomation.rootInActiveWindow)
    }

    private fun click(label: String) {
        val end = SystemClock.elapsedRealtime() + 8_000
        while (SystemClock.elapsedRealtime() < end) {
            val button = generateSequence(find(label)) { it.parent }.firstOrNull { it.isClickable }
            if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
                instrument.waitForIdleSync()
                return
            }
            SystemClock.sleep(30)
        }
        throw AssertionError("Missing clickable $label")
    }
}
