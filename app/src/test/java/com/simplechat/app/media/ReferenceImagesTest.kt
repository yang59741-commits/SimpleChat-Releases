package com.simplechat.app.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceImagesTest {
    @Test fun `limits follow the api maximum and the soft line sits below it`() {
        assertEquals(MediaApi.MAX_REFERENCES, ReferenceImages.MAX)
        assertEquals(10, ReferenceImages.MAX)
        assertTrue(ReferenceImages.SOFT in 1 until ReferenceImages.MAX)
    }

    // ── append ─────────────────────────────────────────────────────────────────

    @Test fun `append keeps existing order and puts new items after them`() {
        val result = ReferenceImages.append(listOf(1, 2), listOf(3, 4))
        assertEquals(listOf(1, 2, 3, 4), result.list)
        assertEquals(2, result.added)
        assertEquals(0, result.dropped)
    }

    @Test fun `append drops what does not fit instead of evicting existing items`() {
        val result = ReferenceImages.append(listOf(1, 2), listOf(3, 4, 5), max = 4)
        assertEquals(listOf(1, 2, 3, 4), result.list)
        assertEquals(2, result.added)
        assertEquals(1, result.dropped)
    }

    @Test fun `append to a full list adds nothing`() {
        val full = List(ReferenceImages.MAX) { it }
        val result = ReferenceImages.append(full, listOf(100, 101))
        assertEquals(full, result.list)
        assertEquals(0, result.added)
        assertEquals(2, result.dropped)
    }

    @Test fun `append never shrinks a list that is already over the limit`() {
        val over = List(12) { it }
        val result = ReferenceImages.append(over, listOf(99))
        assertEquals(over, result.list)
        assertEquals(0, result.added)
        assertEquals(1, result.dropped)
    }

    @Test fun `append of nothing is a no-op`() {
        val result = ReferenceImages.append(listOf("a"), emptyList())
        assertEquals(listOf("a"), result.list)
        assertEquals(0, result.added)
        assertEquals(0, result.dropped)
    }

    @Test fun `append fills exactly to the default maximum`() {
        val result = ReferenceImages.append(List(8) { it }, List(5) { 100 + it })
        assertEquals(ReferenceImages.MAX, result.list.size)
        assertEquals(2, result.added)
        assertEquals(3, result.dropped)
        assertEquals(listOf(100, 101), result.list.takeLast(2))
    }

    // ── move ───────────────────────────────────────────────────────────────────

    @Test fun `move swaps with the neighbour in the requested direction`() {
        val list = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), ReferenceImages.move(list, 0, 1))
        assertEquals(listOf("a", "c", "b"), ReferenceImages.move(list, 2, -1))
        assertEquals(listOf("a", "c", "b"), ReferenceImages.move(list, 1, 1))
    }

    @Test fun `move reports no change at the ends or for bad input`() {
        val list = listOf("a", "b", "c")
        assertNull(ReferenceImages.move(list, 0, -1))
        assertNull(ReferenceImages.move(list, 2, 1))
        assertNull(ReferenceImages.move(list, 1, 0))
        assertNull(ReferenceImages.move(list, 5, -1))
        assertNull(ReferenceImages.move(list, -1, 1))
        assertNull(ReferenceImages.move(emptyList<String>(), 0, 1))
    }

    @Test fun `move leaves the source list untouched`() {
        val list = mutableListOf("a", "b")
        ReferenceImages.move(list, 0, 1)
        assertEquals(listOf("a", "b"), list)
    }

    // ── mentions ───────────────────────────────────────────────────────────────

    @Test fun `mentions recognises numbered references in both languages`() {
        assertTrue(ReferenceImages.mentions("把图1里的人物放进图2的场景"))
        assertTrue(ReferenceImages.mentions("图 3 的颜色"))
        assertTrue(ReferenceImages.mentions("put image 1 into image2"))
        assertTrue(ReferenceImages.mentions("Image3 on the left"))
        assertTrue(ReferenceImages.mentions("IMAGE 4"))
    }

    @Test fun `mentions ignores prompts that do not number an image`() {
        assertFalse(ReferenceImages.mentions(""))
        assertFalse(ReferenceImages.mentions("把背景换成夜晚"))
        assertFalse(ReferenceImages.mentions("一张图片"))
        assertFalse(ReferenceImages.mentions("an image of a cat"))
        assertFalse(ReferenceImages.mentions("imagery 3 times"))
        assertFalse(ReferenceImages.mentions("myimage1"))
    }

    // ── insertTag ──────────────────────────────────────────────────────────────

    @Test fun `insertTag into an empty prompt puts the cursor after the tag`() {
        val result = ReferenceImages.insertTag("", 0, 0, "图1")
        assertEquals("图1", result.text)
        assertEquals(2, result.cursor)
    }

    @Test fun `insertTag at the cursor between chinese characters adds no spaces`() {
        val result = ReferenceImages.insertTag("把放进图2的场景", 1, 1, "图1")
        assertEquals("把图1放进图2的场景", result.text)
        assertEquals(3, result.cursor)
    }

    @Test fun `insertTag replaces the selection`() {
        val result = ReferenceImages.insertTag("请把X换成蓝色", 2, 3, "图1")
        assertEquals("请把图1换成蓝色", result.text)
        assertEquals(4, result.cursor)
    }

    @Test fun `insertTag accepts a reversed selection`() {
        val result = ReferenceImages.insertTag("abcdef", 4, 2, "图1")
        // 右边是字母、tag 以数字结尾，补一个空格，光标落在空格之后。
        assertEquals("ab图1 ef", result.text)
        assertEquals(5, result.cursor)
    }

    @Test fun `insertTag separates latin neighbours so words do not run together`() {
        val after = ReferenceImages.insertTag("see", 3, 3, "Image 1")
        assertEquals("see Image 1", after.text)
        assertEquals(11, after.cursor)

        val between = ReferenceImages.insertTag("ab", 1, 1, "X1")
        assertEquals("a X1 b", between.text)
        assertEquals(5, between.cursor)

        val afterDigit = ReferenceImages.insertTag("图1", 2, 2, "Image 2")
        assertEquals("图1 Image 2", afterDigit.text)
        assertEquals(10, afterDigit.cursor)
    }

    @Test fun `insertTag clamps an out of range selection`() {
        val result = ReferenceImages.insertTag("ab", -5, 99, "图1")
        assertEquals("图1", result.text)
        assertEquals(2, result.cursor)
    }

    @Test fun `insertTag twice in a row builds a readable prompt`() {
        val first = ReferenceImages.insertTag("把", 1, 1, "图1")
        val typed = first.text + "放进"
        val second = ReferenceImages.insertTag(typed, typed.length, typed.length, "图2")
        assertEquals("把图1放进图2", second.text)
        assertEquals(second.text.length, second.cursor)
    }
}
