package com.simplechat.app.adventure

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

// Android 的正则由 ICU 编译。JVM 单测无法复现组合控制行导致的初始化异常。
class AdventureBubbleParserAndroidTest {
    @Test fun openingAndWishAcceptChineseAndAsciiColons() {
        val opening = "荟：快许愿吧！"
        for (node in listOf('：', ':')) for (idea in listOf('：', ':')) {
            val tags = "【伊选${idea}我希望我们再相遇。】\n[NODE${node}wish]"
            val raw = "$opening\n$tags"
            val parsed = AdventureBubbleParser.parse(raw, yiHui = true)
            assertEquals(listOf("wish"), parsed.triggeredNodeIds)
            assertEquals(listOf("我希望我们再相遇。"), AdventureBubbleParser.controls(raw).directions)
            assertEquals(AdventureSegment(AdventureSegmentKind.DIALOGUE, "快许愿吧！"), parsed.segments.single())
            assertFalse(AdventureBubbleParser.hasVisibleContent(tags))
        }
    }
}
