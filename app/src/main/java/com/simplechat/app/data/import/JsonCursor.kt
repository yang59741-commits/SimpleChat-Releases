package com.simplechat.app.data.import


/**
 * 极简 JSON 切片器：**只切原文，不建树**。
 *
 * 与 kotlinx 的分工很清楚：
 * - 这里负责"跳过 / 切出一段原文"（对象字段、数组元素），代价是零对象分配；
 * - 真正解析仍交给 kotlinx —— 只交给它**一条消息**或**几个标量**那么大的一块。
 *
 * 为什么需要它见 [DeepSeekHistory.parseSession]：整棵树建出来的内存是原文的 2~3 倍，
 * 长会话因此没法导入。这个类只认 JSON 文法的骨架（字符串、括号、逗号），
 * 足够切分，不会误解内容。
 */
internal class JsonCursor(private val text: String) {

    private var index = 0

    fun at(position: Int): JsonCursor {
        index = position
        return this
    }

    /** 遍历一个对象的字段，回调拿到字段名与值的原文切片（`[first, last]` 闭区间）。 */
    fun forEachField(block: (name: String, value: IntRange) -> Unit) {
        expect('{')
        skipWhitespace()
        if (text.getOrNull(index) == '}') {
            index++
            return
        }
        while (true) {
            val name = rawString()
            expect(':')
            val value = sliceValue()
            block(name, value)
            skipWhitespace()
            when (text.getOrNull(index)) {
                ',' -> index++
                '}' -> {
                    index++
                    return
                }

                else -> fail("对象字段之间缺少逗号")
            }
        }
    }

    /** 遍历一个数组的元素，回调拿到每个元素的原文切片（闭区间）。 */
    fun forEachElement(block: (IntRange) -> Unit) {
        expect('[')
        skipWhitespace()
        if (text.getOrNull(index) == ']') {
            index++
            return
        }
        while (true) {
            block(sliceValue())
            skipWhitespace()
            when (text.getOrNull(index)) {
                ',' -> index++
                ']' -> {
                    index++
                    return
                }

                else -> fail("数组元素之间缺少逗号")
            }
        }
    }

    private fun expect(expected: Char) {
        skipWhitespace()
        if (text.getOrNull(index) != expected) fail("期望 '$expected'")
        index++
    }

    /** 读一个 JSON 字符串，返回**未转义**之前的原文（不含引号）。字段名都是 ASCII，够用。 */
    private fun rawString(): String {
        skipWhitespace()
        if (text.getOrNull(index) != '"') fail("期望字符串")
        val start = ++index
        var escaped = false
        while (index < text.length) {
            val char = text[index]
            when {
                escaped -> escaped = false
                char == '\\' -> escaped = true
                char == '"' -> {
                    val raw = text.substring(start, index)
                    index++
                    return raw
                }
            }
            index++
        }
        fail("字符串没有闭合")
    }

    private fun sliceValue(): IntRange {
        skipWhitespace()
        val start = index
        when (text.getOrNull(index)) {
            null -> fail("意外结束")
            '"' -> rawString()
            '{', '[' -> skipContainer()
            else -> skipLiteral()
        }
        return start..(index - 1)
    }

    /** 跳过一个完整的对象/数组（含嵌套，字符串里的括号不算）。 */
    private fun skipContainer() {
        var depth = 0
        var inString = false
        var escaped = false
        while (index < text.length) {
            val char = text[index]
            when {
                inString -> when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }

                char == '"' -> inString = true
                char == '{' || char == '[' -> depth++
                char == '}' || char == ']' -> {
                    depth--
                    if (depth == 0) {
                        index++
                        return
                    }
                }
            }
            index++
        }
        fail("括号没有闭合")
    }

    /** 数字 / true / false / null：一直吃到分隔符为止。 */
    private fun skipLiteral() {
        while (index < text.length) {
            when (text[index]) {
                ',', '}', ']', ' ', '\n', '\r', '\t' -> return
                else -> index++
            }
        }
    }

    private fun skipWhitespace() {
        while (index < text.length) {
            when (text[index]) {
                ' ', '\n', '\r', '\t' -> index++
                else -> return
            }
        }
    }

    private fun fail(message: String): Nothing = throw IllegalArgumentException("JSON 切片失败：$message（位置 $index）")
}
