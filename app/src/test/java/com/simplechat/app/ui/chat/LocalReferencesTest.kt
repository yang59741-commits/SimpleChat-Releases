package com.simplechat.app.ui.chat

import com.simplechat.app.chat.isReceiptCarrierBlock
import com.simplechat.app.chat.legacyConversationCitations
import com.simplechat.app.chat.localCitationTitleMatches
import com.simplechat.app.chat.localReferences
import com.simplechat.app.chat.memoryMutations
import com.simplechat.app.chat.referencedLocalSources
import com.simplechat.app.chat.referencesFromEvidence
import com.simplechat.app.chat.withoutLocalCitationMarkers
import com.simplechat.app.chat.withoutLocalReceipts
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.ReplyBlock
import com.simplechat.app.net.ReplyBlocks
import org.junit.Assert.*
import org.junit.Test

class LocalReferencesTest {
    @Test fun `display assigns stable first-use indices without counting protected or unverified aliases`() {
        val m1 = LocalReference("memory", "m-a", "A", "a", alias = "M1")
        val m2 = LocalReference("memory", "m-b", "B", "b", alias = "M2")
        val c1 = LocalReference("conversation", "c-a", "C", "c", alias = "C1")
        val available = listOf(m1, m2, c1)
        val literals = "`[M1]` [M2](https://example.org) \\[C1] [M99]"
        val text = "$literals [C1][记忆：M2、M1]【会话：fake】[M2]"
        val display = localCitationDisplay(text, available)
        val first = "[\u202FC1\u202F](simplechat-local://conversation/0)"
        val second = "[\u202FM1\u202F](simplechat-local://memory/1)"
        val third = "[\u202FM2\u202F](simplechat-local://memory/2)"
        assertEquals(listOf(c1, m2, m1), display.sources)
        assertEquals("$literals $first$second$third$second", display.markdown)
        assertEquals(referencedLocalSources(text, available), display.sources)
        val stream = localCitationDisplay(text + "结尾【记忆：M", available, streaming = true)
        assertEquals("$literals 结尾", stream.markdown)
        assertTrue(stream.sources.isEmpty())
    }

    @Test fun `display hides local memory and chat citations when hideLocalCitations is true while preserving web citations`() {
        val m1 = LocalReference("memory", "m-a", "称呼", "叫我阿明", alias = "M1")
        val c1 = LocalReference("conversation", "c-a", "雨夜对话", "一起喝热可可", "chat-1", alias = "C1")
        val available = listOf(m1, c1)
        val webLink = "[\u202F1\u202F](https://example.org/weather)"
        val rawWeb = "[1] [2](https://example.org/news)"
        val text = "我记得你喜欢热可可【记忆：M1】，上次雨夜聊过【会话：C1】[M1][C1]，今天天气见 $webLink 和 $rawWeb，示例 `[M1]` [M99]"

        val visible = localCitationDisplay(text, available, streaming = false, hideLocalCitations = false)
        assertEquals(listOf(m1, c1), visible.sources)
        assertTrue(visible.markdown.contains("simplechat-local://memory/0"))
        assertTrue(visible.markdown.contains("simplechat-local://conversation/1"))

        val hidden = localCitationDisplay(text, available, streaming = false, hideLocalCitations = true)
        assertTrue(hidden.sources.isEmpty())
        assertEquals(
            "我记得你喜欢热可可，上次雨夜聊过，今天天气见 $webLink 和 $rawWeb，示例 `[M1]` [M99]",
            hidden.markdown,
        )
        assertFalse(hidden.markdown.contains("simplechat-local://"))

        // Streaming with hideLocalCitations=true also strips unclosed local citation tail while keeping web citations
        val hiddenStreaming = localCitationDisplay(
            "今天晴天 $rawWeb【记忆：M1",
            available,
            streaming = true,
            hideLocalCitations = true,
        )
        assertTrue(hiddenStreaming.sources.isEmpty())
        assertEquals("今天晴天 $rawWeb", hiddenStreaming.markdown)
    }

    @Test fun `display keeps ambiguous bare markers while stripping invalid explicit markers`() {
        val a = LocalReference("memory", "m-a", "A", "a", alias = "M1")
        val b = LocalReference("memory", "m-b", "B", "b", alias = "M1")
        val text = "[M1] 【记忆：M1】[记忆 事情] `【会话：C1】`"
        val display = localCitationDisplay(text, listOf(a, b))
        assertEquals("[M1] [记忆 事情] `【会话：C1】`", display.markdown)
        assertTrue(display.sources.isEmpty())
    }

    @Test fun rebuildingReceiptsPreservesVisibleTextAndRemovesLegacyInlineMetadata() {
        val source = LocalReference("memory", "m1", "旧主题", "仅供内部选择")
        val mutation = com.simplechat.app.net.MemoryMutation("saved", "m1", "旧主题", "已保存")
        val inline = ReplyBlock.Text("答案", localReferences = listOf(source), memoryMutations = listOf(mutation))
        val carrier = ReplyBlock.Text("", localReferences = listOf(source), memoryMutations = listOf(mutation))
        assertEquals(listOf(ReplyBlock.Text("答案")), withoutLocalReceipts(listOf(inline, carrier)))
    }

    @Test fun `cards require actual matching retrieval receipts`() {
        val memory = LocalReference("memory", "m1", "", "偏好中文")
        val chat = LocalReference("conversation", "c1", "旧对话", "原始证据", "chat1")
        val text = "回答【记忆：m1】【会话：旧对话；消息：c1】【记忆：invented】【会话：伪造标题；消息：c1】"
        assertEquals(listOf(memory, chat), referencedLocalSources(text, listOf(memory, chat)))
        assertEquals("回答", withoutLocalCitationMarkers(text))
    }

    @Test fun `collapsed cards show the first citation of each kind in citation order`() {
        val memories = (1..4).map { LocalReference("memory", "m$it", "偏好", "记忆$it") }
        val chats = (1..2).map { LocalReference("conversation", "msg-$it", "旧对话", "消息$it", "chat-$it") }
        val pair = listOf(memories.first(), chats.first())

        assertEquals(memories.take(1), collapsedLocalReferences(memories))
        assertEquals(chats.take(1), collapsedLocalReferences(chats))
        assertEquals(pair, collapsedLocalReferences(pair))
        assertEquals(pair, collapsedLocalReferences(memories + chats))
        assertEquals(pair.reversed(), collapsedLocalReferences(chats + memories))
    }

    @Test fun `candidate snippets and errors cannot become source cards`() {
        assertTrue(referencesFromEvidence("""{"candidates":[{"conversation_id":"chat1","title":"标题"}]}""").isEmpty())
        assertTrue(referencesFromEvidence("""{"error":"not found"}""").isEmpty())
        val sources = referencesFromEvidence("""{"conversation_id":"chat1","title":"标题","messages":[{"message_id":"m1","text":"证据"}]}""")
        assertEquals(listOf(LocalReference("conversation", "m1", "标题", "证据", "chat1")), sources)
    }

    @Test fun `reference receipts survive reply storage without changing text`() {
        val mutation = com.simplechat.app.net.MemoryMutation("saved", "m1", "语言", "偏好中文")
        val later = mutation.copy(operationId = "new-operation")
        val blocks = listOf(ReplyBlock.Text("正文"), ReplyBlock.Text("", localReferences = listOf(
            LocalReference("memory", "m1", "语言", "记忆内容", "conv-1", sourceMessageId = "msg-9", alias = "M1"),
        ), memoryMutations = listOf(mutation, later, later.copy())))
        val decoded = ReplyBlocks.decode(ReplyBlocks.encode(blocks))
        assertEquals(blocks, decoded)
        assertEquals("m1", localReferences(decoded).single().id)
        assertEquals("msg-9", localReferences(decoded).single().sourceMessageId)
        assertEquals(listOf(mutation, later), memoryMutations(decoded))
        assertTrue(isReceiptCarrierBlock(decoded.last()))
        assertEquals("正文", buildTimelineView(decoded, false).answer)
    }

    @Test fun `short aliases and minor title formatting variations resolve to authentic receipts`() {
        val aliases = LocalRefAliases()
        val memAlias = aliases.memoryAlias("mem-uuid-1")
        val msgAlias = aliases.messageAlias("msg-uuid-2")
        assertEquals("M1", memAlias)
        assertEquals("C1", msgAlias)
        assertEquals("M1", aliases.memoryAlias("mem-uuid-1"))

        val memory = LocalReference("memory", "mem-uuid-1", "回答语言", "偏好中文", alias = memAlias)
        val chat = LocalReference("conversation", "msg-uuid-2", "关于“东京自由行”预算规划", "酒店每晚一万日元", "chat-1", alias = msgAlias)
        val compact = referencedLocalSources("好的【记忆：M1】，上次说过【会话：C1】", listOf(memory, chat))
        assertEquals(listOf(memory, chat), compact)

        val fuzzyTitle = referencedLocalSources("上次【会话：东京自由行；消息：msg-uuid-2】", listOf(chat))
        assertEquals(listOf(chat), fuzzyTitle)

        val fabricated = referencedLocalSources("假引用【会话：完全无关的假标题；消息：msg-uuid-2】", listOf(chat))
        assertTrue(fabricated.isEmpty())
    }

    @Test fun `streaming hides unclosed local citation tail without eating ordinary chinese brackets`() {
        assertEquals("好的", withoutLocalCitationMarkers("好的【记忆：M1", streaming = true))
        assertEquals("好的", withoutLocalCitationMarkers("好的【会话：旧对话；消息：abc", streaming = true))
        assertEquals("好的【注意】事项", withoutLocalCitationMarkers("好的【注意】事项", streaming = true))
        assertEquals("好的【第一点", withoutLocalCitationMarkers("好的【第一点", streaming = true))
    }

    @Test fun `history stripping preserves literal markers in code and incomplete fences`() {
        val code = "双引号 ``a`【记忆：例子】``\n\n~~~~\n```\n【会话：示例】\n```\n~~~~\n\n    【记忆：缩进】"
        assertEquals(code, withoutLocalCitationMarkers("【会话：C1】" + code))
        assertEquals(code, resolveLocalCitationLinks(code, emptyList()))
        val unfinished = "```kt\nval text = \"【记忆：M1"
        assertEquals(unfinished, withoutLocalCitationMarkers(unfinished, streaming = true))
    }

    @Test fun `resolveLocalCitationLinks turns verified markers into clickable badges and protects code`() {
        val memory = LocalReference("memory", "mem-uuid-1", "语言", "偏好中文", alias = "M1")
        val chat = LocalReference("conversation", "msg-uuid-2", "旧对话", "上次内容", "chat-1", alias = "C1")
        val text = "根据偏好【记忆：M1】，上次提到【会话：C1】【记忆：fake】，示例 `【记忆：M1】`\n```\n【会话：C1】\n```"
        val cited = referencedLocalSources(text, listOf(memory, chat))
        assertEquals(listOf(memory, chat), cited)
        assertEquals(
            "根据偏好[\u202FM1\u202F](simplechat-local://memory/0)，上次提到[\u202FC1\u202F](simplechat-local://conversation/1)，示例 `【记忆：M1】`\n```\n【会话：C1】\n```",
            resolveLocalCitationLinks(text, cited, streaming = false),
        )
        assertEquals(0, parseLocalCitationIndex("simplechat-local://memory/0"))
        assertEquals(1, parseLocalCitationIndex("simplechat-local://conversation/1"))
        assertNull(parseLocalCitationIndex("https://example.com/1"))
        assertEquals("回答", resolveLocalCitationLinks("回答【记忆：M1", cited, streaming = true))
        assertTrue(referencedLocalSources("示例 `【记忆：M1】`", listOf(memory)).isEmpty())
    }

    @Test fun `compound half-width annotated and bare verified aliases resolve cleanly without false positives`() {
        val m1 = LocalReference("memory", "mem-1", "称呼", "叫我小陈", alias = "M1")
        val m2 = LocalReference("memory", "mem-2", "风格", "回答简洁", alias = "M2")
        val c1 = LocalReference("conversation", "msg-1", "东京自由行", "酒店预算", "chat-1", alias = "C1")
        val c2 = LocalReference("conversation", "msg-2", "京都行程", "清水寺路线", "chat-2", alias = "C2")
        val available = listOf(m1, m2, c1, c2)

        val compound = "内容【记忆：M1、M2】，另见[记忆：M1（称呼）]，全角【记忆：Ｍ２】，编号【记忆：编号：M1】，空格【记忆 M2】"
        val compoundCited = referencedLocalSources(compound, available)
        assertEquals(listOf(m1, m2), compoundCited)
        assertEquals(
            "内容[\u202FM1\u202F](simplechat-local://memory/0)[\u202FM2\u202F](simplechat-local://memory/1)，" +
                "另见[\u202FM1\u202F](simplechat-local://memory/0)，" +
                "全角[\u202FM2\u202F](simplechat-local://memory/1)，" +
                "编号[\u202FM1\u202F](simplechat-local://memory/0)，" +
                "空格[\u202FM2\u202F](simplechat-local://memory/1)",
            resolveLocalCitationLinks(compound, compoundCited),
        )

        val bareAndChat = "按习惯[M1]，结合【M1、M2】和[会话：C1、C2]，以及【会话：东京自由行；C1】和[C2]"
        val bareCited = referencedLocalSources(bareAndChat, available)
        assertEquals(listOf(m1, m2, c1, c2), bareCited)
        assertEquals(
            "按习惯[\u202FM1\u202F](simplechat-local://memory/0)，" +
                "结合[\u202FM1\u202F](simplechat-local://memory/0)[\u202FM2\u202F](simplechat-local://memory/1)" +
                "和[\u202FC1\u202F](simplechat-local://conversation/2)[\u202FC2\u202F](simplechat-local://conversation/3)，" +
                "以及[\u202FC1\u202F](simplechat-local://conversation/2)和[\u202FC2\u202F](simplechat-local://conversation/3)",
            resolveLocalCitationLinks(bareAndChat, bareCited),
        )
        assertEquals("按习惯，结合和，以及和", withoutLocalCitationMarkers(bareAndChat, available = available))

        // Unrelated prose, unknown bare tokens, escaped brackets, links, and mismatched chat titles remain untouched/rejected.
        val prose = "Apple [M1] 芯片【记忆中的夏天】[记忆 片段] \\[M1] [M1](https://apple.com) [M9] 【会话：完全无关的假标题；C1】"
        assertTrue(referencedLocalSources("Apple [M1] 芯片【记忆中的夏天】[记忆 片段]", emptyList()).isEmpty())
        assertTrue(referencedLocalSources("【会话：完全无关的假标题；C1】", available).isEmpty())
        assertEquals(
            "Apple [M1] 芯片【记忆中的夏天】[记忆 片段] \\[M1] [M1](https://apple.com) [M9] ",
            withoutLocalCitationMarkers(prose),
        )
        assertEquals("好的", withoutLocalCitationMarkers("好的[记忆：M1", streaming = true))
        assertEquals("好的[普通文字", withoutLocalCitationMarkers("好的[普通文字", streaming = true))
    }

    @Test fun `seeded alias allocator preserves existing aliases across continuation without collision`() {
        val aliases = LocalRefAliases()
        aliases.seed(
            listOf(
                LocalReference("memory", "mem-old", "旧记忆", "内容", alias = "M1"),
                LocalReference("conversation", "msg-old", "旧会话", "内容", "chat-1", alias = "C1"),
            ),
        )
        assertEquals("M1", aliases.memoryAlias("mem-old"))
        assertEquals("M2", aliases.memoryAlias("mem-new"))
        assertEquals("C1", aliases.messageAlias("msg-old"))
        assertEquals("C2", aliases.messageAlias("msg-new"))
    }

    @Test fun `a legacy receipt can gain its alias when the same source is retrieved on continuation`() {
        val legacy = LocalReference("memory", "long-id", "偏好", "茶")
        val retrieved = legacy.copy(alias = "M1")
        val blocks = listOf(ReplyBlock.Text("", localReferences = listOf(legacy, retrieved)))
        val sources = localReferences(blocks)
        assertEquals(listOf(retrieved), sources)
        assertEquals(sources, referencedLocalSources("仍然喜欢[M1]", sources))
    }

    @Test fun `compound memory markers keep every verified source and exact legacy ids`() {
        val first = LocalReference("memory", "id-first", "", "first", alias = "M1")
        val second = LocalReference("memory", "id-second", "", "second", alias = "M2")
        val available = listOf(first, second)
        for (text in listOf("【记忆：M1；M2】", "【记忆 M1 M2】", "[记忆：id-first；id-second]")) {
            assertEquals(text, available, referencedLocalSources(text, available))
            val links = resolveLocalCitationLinks(text, available)
            assertTrue(text, "simplechat-local://memory/0" in links && "simplechat-local://memory/1" in links)
        }
        assertEquals(listOf(first), referencedLocalSources("【记忆：id-first】", available))
        assertTrue(referencedLocalSources("[记忆\nM1]", available).isEmpty())
    }

    @Test fun `code samples cannot define shortcut links in surrounding prose`() {
        val ref = LocalReference("memory", "saved", "", "body", alias = "M1")
        val sample = "```md\n[M1]: https://example.org\n```"
        val text = "$sample\n\nFacts [M1]"
        assertEquals(listOf(ref), referencedLocalSources(text, listOf(ref)))
        assertEquals("$sample\n\nFacts ", withoutLocalCitationMarkers(text, available = listOf(ref)))
        val authored = "[M1]: https://example.org\n\n[M1] and [my link][M1]"
        assertEquals(authored, withoutLocalCitationMarkers(authored, available = listOf(ref)))
        val math = "\\(x_[M1]+1\\) and `[M1]`"
        assertTrue(referencedLocalSources(math, listOf(ref)).isEmpty())
        assertEquals(math, withoutLocalCitationMarkers(math, available = listOf(ref)))
    }

    @Test fun `legacy recovery only returns explicit conversation message ids outside protected regions`() {
        val marker = "【会话：旧标题；消息：msg-123】"
        val text = "`$marker`\n\n[$marker](https://example.org)\n\n" +
            "\\($marker\\)\n\n\\[会话：不读取；消息：msg-456] [C1] 【会话：C2】 $marker"
        assertEquals(listOf("旧标题" to "msg-123"), legacyConversationCitations(text))
        assertTrue(localCitationTitleMatches("完整旧标题", "旧标题"))
        assertFalse(localCitationTitleMatches("完整旧标题", "另一个标题"))
    }

    @Test fun `colliding historical aliases never choose a source by list position`() {
        val a = LocalReference("conversation", "message-a", "话题一", "one", alias = "C1")
        val b = LocalReference("conversation", "message-b", "话题二", "two", alias = "C1")
        val available = listOf(a, b)
        val text = "Old 【会话：话题一；消息：message-a】 ambiguous [C1]"
        assertEquals(listOf(a), referencedLocalSources(text, available))
        val rendered = resolveLocalCitationLinks(text, listOf(a), available = available)
        assertTrue(rendered.endsWith("ambiguous [C1]"))
        assertEquals(a, localCitationTarget("simplechat-local://conversation/0", listOf(a)))
        for (uri in listOf("simplechat-local://memory/0", "simplechat-local://other/0",
            "simplechat-local://conversation/extra/0", "simplechat-local://conversation/-1",
            "simplechat-local://conversation/1", "simplechat-local://conversation/+0")) {
            assertNull(uri, localCitationTarget(uri, listOf(a)))
        }
    }

    @Test fun `resolveMemoryMutationLiveState distinguishes active undone and superseded receipts`() {
        val saved = com.simplechat.app.net.MemoryMutation("saved", "m1", "饮品", "冰美式", operationId = "op-1")
        val deleted = com.simplechat.app.net.MemoryMutation(
            action = "deleted",
            memoryId = "m2",
            topic = "旧偏好",
            content = "热拿铁",
            operationId = "op-2",
            previousEntry = com.simplechat.app.memory.MemoryEntry(id = "m2", content = "热拿铁"),
        )

        assertEquals(
            MemoryMutationLiveState.SUPERSEDED,
            resolveMemoryMutationLiveState(saved, mapOf("m1" to "later-delete"), emptySet(), emptySet()),
        )
        assertEquals(
            MemoryMutationLiveState.SUPERSEDED,
            resolveMemoryMutationLiveState(deleted, mapOf("m2" to "later-save"), setOf("m2"), emptySet()),
        )
        assertEquals(
            MemoryMutationLiveState.ACTIVE,
            resolveMemoryMutationLiveState(saved, mapOf("m1" to "op-1"), setOf("m1"), emptySet()),
        )
        assertEquals(
            MemoryMutationLiveState.UNDONE,
            resolveMemoryMutationLiveState(saved, mapOf("m1" to "op-1"), setOf("m1"), setOf("op-1")),
        )
        assertEquals(
            MemoryMutationLiveState.UNDONE,
            resolveMemoryMutationLiveState(saved, emptyMap(), emptySet(), emptySet()),
        )
        assertEquals(
            MemoryMutationLiveState.SUPERSEDED,
            resolveMemoryMutationLiveState(saved, mapOf("m1" to "op-newer"), setOf("m1"), emptySet()),
        )
        assertEquals(
            MemoryMutationLiveState.UNDONE,
            resolveMemoryMutationLiveState(deleted, emptyMap(), setOf("m2"), emptySet()),
        )
        assertEquals(
            MemoryMutationLiveState.SUPERSEDED,
            resolveMemoryMutationLiveState(deleted, emptyMap(), emptySet(), emptySet()),
        )
    }
}
