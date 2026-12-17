package com.simplechat.app.ui.chat

import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.StreamEvent

/**
 * 把块级流式事件**归并**成一条可落库、可渲染的回复。
 *
 * 官方 demo 的 `applyEvent` 是同一件事的 TS 版；这里额外做两件本项目需要的事：
 * 1. 思考块的起止时刻在本地记（服务端不给），用来算「已思考（用时 N 秒）」；
 * 2. 提供 [settle]，把"结束原因 = 安全拒绝"的情况按协议收尾。
 *
 * ### 为什么不用 data class + 纯函数
 * 事件里的 `index` 是**本次响应**的块序号，与落库后的下标无关；
 * 只有"边收边记"才能把增量对回正确的块。为此保留一个 [indexOf] 映射，
 * 它本身就是可变状态 —— 与其假装成纯函数（每次递归复制一份 Map），不如直说是累加器。
 *
 * 单测覆盖：块增量的归并、引用去重、思考计时、安全拒绝收尾（`ReplyAccumulatorTest`）。
 */
class ReplyAccumulator {

    private val indexOf = mutableMapOf<Int, Int>()
    private val currentBlocks = mutableListOf<ReplyBlock>()

    // 序号复用时，之前收到的增量仍属于原来的块。
    private val pendingText = mutableMapOf<Int, StringBuilder>()
    private var snapshot: List<ReplyBlock>? = null
    // 签名、引用和计时会更新块快照，已经拼好的文字仍可复用。
    private var cachedAnswer: String? = ""
    private var cachedThinking: String? = ""

    val blocks: List<ReplyBlock>
        get() {
            flushText()
            return snapshot ?: buildList(currentBlocks.size) {
                addAll(currentBlocks)
            }.also { snapshot = it }
        }

    /** 服务端生成的会话标题（仅首轮请求了 `title.enabled` 时才有）。 */
    var title: String? = null
        private set

    /** 结束原因。续写能力与安全拒绝的收尾都看它。 */
    var stopReason: String? = null
        private set

    /** 正文（所有 text 块按序拼接）。 */
    val answer: String
        get() {
            flushText()
            return cachedAnswer ?: joinedText { (it as? ReplyBlock.Text)?.text }.also { cachedAnswer = it }
        }

    /** 思维链（所有 thinking 块按序拼接）。 */
    val thinking: String
        get() {
            flushText()
            return cachedThinking ?: joinedText { (it as? ReplyBlock.Thinking)?.thinking }.also { cachedThinking = it }
        }

    private inline fun joinedText(select: (ReplyBlock) -> String?): String {
        var first = ""
        var combined: StringBuilder? = null
        for (block in currentBlocks) {
            val text = select(block) ?: continue
            if (text.isEmpty()) continue
            when {
                combined != null -> combined.append(text)
                first.isEmpty() -> first = text
                else -> combined = StringBuilder(first.length + text.length).append(first).append(text)
            }
        }
        return combined?.toString() ?: first
    }

    /**
     * 续写：以已有回复开局，新事件往**后面**接。
     *
     * 只种内容、不种 `indexOf` —— 续写是**新的一次响应**，它的块序号从 0 重新开始，
     * 与旧的块下标毫无关系。种进去才不会有"第 0 块被新内容覆盖"这种事。
     */
    fun seed(existing: List<ReplyBlock>) {
        currentBlocks.clear()
        currentBlocks.addAll(existing)
        pendingText.clear()
        snapshot = null
        cachedAnswer = null
        cachedThinking = null
        indexOf.clear()
        stopReason = null
    }

    fun consume(event: StreamEvent, now: Long) {
        when (event) {
            is StreamEvent.BlockStart -> {
                indexOf[event.index] = currentBlocks.size
                currentBlocks.add(event.block.withStart(now))
                when (val block = event.block) {
                    is ReplyBlock.Text -> if (block.text.isNotEmpty()) cachedAnswer = null
                    is ReplyBlock.Thinking -> if (block.thinking.isNotEmpty()) cachedThinking = null
                    else -> Unit
                }
                snapshot = null
            }

            is StreamEvent.TextDelta -> appendDelta<ReplyBlock.Text>(event.index, event.text)

            is StreamEvent.ThinkingDelta -> appendDelta<ReplyBlock.Thinking>(event.index, event.text)

            is StreamEvent.SignatureDelta -> update(event.index) { block ->
                if (block is ReplyBlock.Thinking) {
                    block.copy(signature = block.signature.orEmpty() + event.signature)
                } else {
                    block
                }
            }

            is StreamEvent.CitationDelta -> update(event.index) { block ->
                if (block is ReplyBlock.Text && block.citations.none { it.url == event.citation.url }) {
                    block.copy(citations = block.citations + event.citation)
                } else {
                    block
                }
            }

            is StreamEvent.BlockStop -> {
                event.completedSearchQueries?.let { queries ->
                    update(event.index) { block ->
                        if (block is ReplyBlock.ToolUse) block.copy(queries = queries) else block
                    }
                }
                indexOf.remove(event.index)?.let { finishThinking(it, now) }
            }

            is StreamEvent.Title -> title = event.text

            is StreamEvent.Stopped -> stopReason = event.reason

            // OpenAI 通道的增量事件不走这个累加器；流量到了这里说明通道配错，忽略即可
            is StreamEvent.Content, is StreamEvent.Reasoning, is StreamEvent.Usage, is StreamEvent.RequestCacheUsage,
            StreamEvent.Done, StreamEvent.KeyRotated, is StreamEvent.Error, is StreamEvent.ToolCallDelta,
            is StreamEvent.HistoryStatus -> Unit
        }
    }

    /**
     * 收尾：归并剩余增量，并把所有已开始、未结束的思考块按 [now] 收口（包括续写带入的块）。
     *
     * ### 安全拒绝（`refusal`）**不丢任何已经收到的内容**
     *
     * 早先这里按 Anthropic 文档的字面意思"这一轮生成的东西必须丢弃"，
     * 在 `stop_reason = refusal` 时删掉正文与思考。那是**想错了**：
     *
     * - 我们是**第三方客户端**，不是内容裁量的执行者。服务端说不写了，
     *   它已经停了 —— 客户端再去把屏幕上已经出现的字擦掉，等于替服务端做销毁；
     * - 这在本项目里是**数据丢失**：和"用户点了停止生成，正文却消失"同性质，
     *   而且用户完全无从预料 —— 他看到字一个个写出来，然后整段不见了。
     *
     * 保留内容不影响任何判定：`stopReason` 仍然记着 `refusal`
     * （`ContinuePolicy` 靠它禁掉"继续生成"），只是不再删字。
     */
    fun settle(now: Long) {
        flushText()
        for (at in currentBlocks.indices) finishThinking(at, now)
        indexOf.clear()
    }

    /** 思考总用时（毫秒）。没有思考块时为 null。 */
    fun thinkingMillis(now: Long): Long? {
        val spans = currentBlocks.filterIsInstance<ReplyBlock.Thinking>().mapNotNull { block ->
            val start = block.startedAt ?: return@mapNotNull null
            (block.endedAt ?: now) - start
        }
        return spans.takeIf { it.isNotEmpty() }?.sum()
    }

    private inline fun update(index: Int, transform: (ReplyBlock) -> ReplyBlock) {
        val at = indexOf[index] ?: return
        val block = currentBlocks[at]
        val next = transform(block)
        if (next !== block) {
            currentBlocks[at] = next
            snapshot = null
        }
    }

    private inline fun <reified T : ReplyBlock> appendDelta(index: Int, text: String) {
        val at = indexOf[index] ?: return
        if (text.isNotEmpty() && currentBlocks[at] is T) {
            pendingText.getOrPut(at) { StringBuilder() }.append(text)
        }
    }

    private fun flushText() {
        if (pendingText.isEmpty()) return
        for ((at, delta) in pendingText) {
            when (val block = currentBlocks[at]) {
                is ReplyBlock.Text -> {
                    currentBlocks[at] = block.copy(text = block.text + delta)
                    cachedAnswer = null
                }
                is ReplyBlock.Thinking -> {
                    currentBlocks[at] = block.copy(thinking = block.thinking + delta)
                    cachedThinking = null
                }
                else -> error("Only text and thinking blocks have buffered deltas")
            }
        }
        pendingText.clear()
        snapshot = null
    }

    private fun finishThinking(at: Int, now: Long) {
        val block = currentBlocks[at]
        if (block is ReplyBlock.Thinking && block.startedAt != null && block.endedAt == null) {
            currentBlocks[at] = block.copy(endedAt = now)
            snapshot = null
        }
    }

    /** 思考块从开始计时（服务端不给时刻，只能本地记）。 */
    private fun ReplyBlock.withStart(now: Long): ReplyBlock =
        if (this is ReplyBlock.Thinking && startedAt == null) copy(startedAt = now) else this

    companion object {
        /** 安全拒绝的结束原因字面值。 */
        const val Refusal = "refusal"

        /** 输出被上限截断 —— 可以续写。 */
        const val MaxTokens = "max_tokens"
    }
}
