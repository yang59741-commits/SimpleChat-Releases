package com.simplechat.app.media

/**
 * 生成图片页「参考图条」的纯逻辑：张数上限、追加截断、调序、描述里的「图N」。
 *
 * 不碰 Compose / Android —— 页面只管把结果画出来，这里的规则可以直接单测。
 * 顺序就是语义：列表第 1 张在描述里叫「图1」，所以调序、移除都要提醒用户核对描述。
 */
internal object ReferenceImages {
    /** 硬上限：接口一次最多接这么多张，超了请求本身就会被拒。 */
    const val MAX = MediaApi.MAX_REFERENCES

    /** 软提示线：官方建议 6 张以内，再多每张图对结果的影响会变弱。 */
    const val SOFT = 6

    /** 追加的结果：[list] 是追加后的整列，[dropped] 是因为满了没放进去的张数。 */
    data class Appended<T>(val list: List<T>, val added: Int, val dropped: Int)

    /** 把 [incoming] 按顺序接在 [current] 后面，放不下的丢掉（不挤掉已有的）。 */
    fun <T> append(current: List<T>, incoming: List<T>, max: Int = MAX): Appended<T> {
        val room = (max - current.size).coerceAtLeast(0)
        val taken = incoming.take(room)
        return Appended(current + taken, taken.size, incoming.size - taken.size)
    }

    /** 把第 [index] 张移动 [by] 位（-1 前移，+1 后移）；越界返回 null，表示没有变化。 */
    fun <T> move(list: List<T>, index: Int, by: Int): List<T>? {
        val target = index + by
        if (index !in list.indices || target !in list.indices || by == 0) return null
        return list.toMutableList().also { it[index] = list[target]; it[target] = list[index] }
    }

    private val mention = Regex("""图\s*\d|\bimage\s*\d""", RegexOption.IGNORE_CASE)

    /** 描述里是否已经用了「图N」/「image N」：调序、移除之后，这些引用可能指到别的图上。 */
    fun mentions(prompt: String): Boolean = mention.containsMatchIn(prompt)

    data class Inserted(val text: String, val cursor: Int)

    /**
     * 在选区 [selectionStart, selectionEnd)（可反向）处插入 [tag]，光标落在它后面。
     *
     * 中文紧挨着写，不加空格；只有两边都是拉丁字母 / 数字时才补一个，免得写成「image 1the」「图12」。
     * 补了尾部空格时光标落在空格后面，接着打字不用再敲一次。
     */
    fun insertTag(text: String, selectionStart: Int, selectionEnd: Int, tag: String): Inserted {
        val start = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val end = maxOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val before = text.substring(0, start)
        val after = text.substring(end)
        val lead = if (before.lastOrNull().isWordChar() && tag.firstOrNull().isWordChar()) " " else ""
        val trail = if (after.firstOrNull().isWordChar() && tag.lastOrNull().isWordChar()) " " else ""
        val inserted = lead + tag + trail
        return Inserted(before + inserted + after, before.length + inserted.length)
    }

    private fun Char?.isWordChar() = this != null && (this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9')
}
