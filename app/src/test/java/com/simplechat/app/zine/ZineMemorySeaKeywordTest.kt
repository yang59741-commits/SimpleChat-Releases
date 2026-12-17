package com.simplechat.app.zine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineMemorySeaKeywordTest {

    @Test
    fun extractsPureNounKeywordWithoutVerbs() {
        assertEquals("日记", extractBottleKeyword("高中写日记的经历", ""))
        assertEquals("模板", extractBottleKeyword("偏好使用预制模板辅助描述", ""))
        assertEquals("App", extractBottleKeyword("用 AI 做 App 初版并通过实际使用迭代", ""))
        assertEquals("晚安", extractBottleKeyword("晚安前的问候与陪伴", ""))
        assertEquals("睡眠质量", extractBottleKeyword("保持睡眠质量", ""))
        assertEquals("学习计划", extractBottleKeyword("学习计划", ""))
        assertEquals("打卡", extractBottleKeyword("保持每日按时打卡", ""))
        assertEquals("蜡笔", extractBottleKeyword("偏爱手绘蜡笔与暖纸手账风格", ""))
    }

    @Test(timeout = 2_000L)
    fun stripsAiPrefixesRegardlessOfCase() {
        assertEquals("手账", extractBottleKeyword("用ai做手账", ""))
        assertEquals("日记", extractBottleKeyword("用 Ai 写日记", ""))
    }

    @Test
    fun fallsBackGracefullyForBlankOrEnglishTopics() {
        assertEquals("偏好", extractBottleKeyword("", "", "preference"))
        assertEquals("记忆", extractBottleKeyword("   ", "", ""))
        val eng = extractBottleKeyword("Continuous functions on closed interval", "")
        assertTrue("Expected compact English tag, got: $eng", eng.length in 2..8)
    }
}
