package com.simplechat.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExplicitWebSearchTest {
    @Test fun extractsTheTopicFromEitherEndWithoutChangingItsSpelling() {
        mapOf(
            "请联网搜索一下北京天气" to "北京天气",
            "帮我上网查下  苏州博物馆开放时间。" to "苏州博物馆开放时间",
            "请用联网搜索查一下 Kotlin 2.3 更新" to "Kotlin 2.3 更新",
            "成都本周气温，请联网搜索" to "成都本周气温",
            "帮我在网上搜一下：上海马拉松" to "上海马拉松",
            "联网搜索查尔斯河的长度" to "查尔斯河的长度",
            "Search the web for Java 21 release notes." to "Java 21 release notes",
            "Could you please search online for today's exchange rate?" to "today's exchange rate",
        ).forEach { (text, topic) -> assertEquals(text, topic, explicitWebSearchQuery(text)) }
    }

    @Test fun skipsDiscussionNegationLocalSearchAndUnspecifiedTopics() {
        listOf(
            "成都本周气温是多少？", "请查一下北京天气", "不要联网搜索任何东西", "怎么开启联网搜索？",
            "联网搜索的设置在哪？", "联网搜索为什么失败？", "帮我上网搜搜", "联网搜索一下这个问题",
            "请搜索记忆中的计划", "请联网搜索聊天记录", "“帮我联网搜一下票价”",
            "Translate: search the web for hotels", "Please don't search the web for hotels",
        ).forEach { assertNull(it, explicitWebSearchQuery(it)) }
    }

    @Test fun excludesContactDetailsCredentialsAndMixedContent() {
        listOf(
            "请联网搜索 136 0000 0000", "联网查一下 a@example.org", "联网搜索 https://example.org/test",
            "Search the web for sk-example-test-key", "请联网查询账号12345", "联网查询我的住址",
            "请联网搜索水星，附上这段文字", "联网搜索天气\n第二行", "联网搜索" + "天气".repeat(90),
        ).forEach { assertNull(it, explicitWebSearchQuery(it)) }
    }
}
