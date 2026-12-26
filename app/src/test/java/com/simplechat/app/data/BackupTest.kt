package com.simplechat.app.data

import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.MessageDigestEntity
import com.simplechat.app.db.MessageEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 备份格式的往返测试。
 *
 * 这些断言的意义在于**锁死字段名**：导出的 JSON 是给用户长期保存的资产，
 * 一旦改名，老备份就再也导不回来。改动字段名时这些测试必须先失败。
 */
class BackupTest {

    private fun sampleMessage(id: String, active: Boolean, variant: Int) = MessageEntity(
        id = id,
        conversationId = "c1",
        parentId = "m0",
        variantIndex = variant,
        active = active,
        role = "assistant",
        content = "正文",
        reasoning = "思考",
        status = "DONE",
        errorMessage = null,
        excluded = false,
        thinkingMs = 1200,
        ttftMs = 300,
        tps = 42.5f,
        createdAt = 1_700_000_000_000,
    )

    private fun sampleFile() = BackupFile(
        exportedAt = 1_700_000_000_000,
        conversations = listOf(
            BackupConversation(
                id = "c1",
                title = "一个会话",
                mode = "CREATIVE",
                provider = "DEEPSEEK",
                model = "deepseek-flash",
                systemPrompt = "保持第三人称",
                pinned = true,
                pinnedAt = 1_700_000_000_001,
                imageChat = false,
                createdAt = 1_699_000_000_000,
                updatedAt = 1_700_000_000_000,
                messages = listOf(
                    sampleMessage("m1", active = false, variant = 0).toBackup(),
                    sampleMessage("m2", active = true, variant = 1).toBackup(),
                ),
            ),
        ),
        presets = listOf(
            BackupPreset(
                id = "p1",
                name = "慢节奏",
                content = "放慢",
                sortOrder = 0,
                createdAt = 1_699_000_000_000,
                updatedAt = 1_699_000_000_000,
            ),
        ),
    )

    @Test
    fun `round trips through json without losing anything`() {
        val original = sampleFile()

        val text = backupJson.encodeToString(original)
        val decoded = backupJson.decodeFromString<BackupFile>(text)

        assertEquals(original, decoded)
    }

    @Test
    fun `keeps every variant not just the active one`() {
        val decoded = backupJson.decodeFromString<BackupFile>(
            backupJson.encodeToString(sampleFile()),
        )

        val messages = decoded.conversations.single().messages
        assertEquals("同一 slot 的两个版本都必须导出", 2, messages.size)
        assertEquals(listOf(0, 1), messages.map { it.variantIndex })
        // 未激活的那个版本（m1）也必须留着，否则用户回不到旧版本
        assertEquals(listOf("m1", "m2"), messages.map { it.id })
        assertEquals(listOf("m2"), messages.filter { it.active }.map { it.id })
    }

    @Test
    fun `uses a stable format marker`() {
        // 导入时会校验这个字段；改名等于让所有老备份失效
        assertTrue(backupJson.encodeToString(sampleFile()).contains("\"simplechat-backup\""))
    }

    @Test
    fun `legacy image chat uses its original first turn even after switching variants`() {
        val old = backupJson.decodeFromString<BackupConversation>(
            """{"id":"c","title":"画","mode":"CREATIVE","createdAt":1,"updatedAt":2,
                "messages":[
                    {"id":"edited","role":"user","content":"早上好","variantIndex":1,"createdAt":3},
                    {"id":"u","role":"user","content":"画一只猫","active":false,"createdAt":1},
                    {"id":"a","parentId":"u","role":"assistant","content":"画一只猫","createdAt":2,
                     "attachments":[{"kind":"IMAGE","name":"generated-1","data":"AAAA"}]}
                ]}""",
        )
        assertEquals(true, old.restoredImageChat())
        assertEquals(false, old.copy(imageChat = false).restoredImageChat())
        assertEquals(true, old.copy(imageChat = true, messages = emptyList()).restoredImageChat())
    }

    @Test
    fun `later generation or a chat model reply does not classify an old chat as image first`() {
        val conversation = sampleFile().conversations.single().copy(imageChat = null)
        val first = BackupMessage(id = "u1", role = "user", content = "早上好", createdAt = 1)
        val chat = BackupMessage(id = "a1", parentId = "u1", role = "assistant", content = "你好", createdAt = 2)
        val second = first.copy(id = "u2", parentId = "a1", content = "画猫", createdAt = 3)
        val image = chat.copy(
            id = "a2", parentId = "u2", content = second.content, createdAt = 4,
            attachments = listOf(Attachment(kind = Attachment.Kind.IMAGE, name = "generated-1", data = "AAAA")),
        )
        assertNull(conversation.copy(messages = listOf(first, chat, second, image)).restoredImageChat())

        val toolReply = image.copy(parentId = first.id, content = first.content, model = "chat-model")
        assertNull(conversation.copy(messages = listOf(first, toolReply)).restoredImageChat())
    }

    @Test
    fun `message entity survives the entity-backup-entity hop`() {
        val entity = sampleMessage("m9", active = true, variant = 4)

        val restored = entity.toBackup().toEntity("c1")

        assertEquals(entity, restored)
    }

    /**
     * 附件必须原样进备份、原样回来。
     *
     * 这条最要紧：图片只有备份里那一份拷贝 —— 丢了就真没了
     * （Markdown 文稿导出刻意不带图片数据）。
     */
    @Test
    fun `attachments survive the entity-backup-entity hop`() {
        val entity = sampleMessage("m10", active = true, variant = 0).copy(
            content = "",
            attachments = Attachments.encode(
                listOf(
                    Attachment(
                        kind = Attachment.Kind.IMAGE,
                        name = "shot.png",
                        mime = "image/jpeg",
                        data = "AAAA",
                        width = 100,
                        height = 50,
                    ),
                    Attachment(
                        kind = Attachment.Kind.TEXT,
                        name = "设定.md",
                        data = "# 世界观",
                    ),
                ),
            ),
        )

        val restored = entity.toBackup().toEntity("c1")

        assertEquals(entity, restored)
        assertEquals(2, Attachments.decode(restored.attachments).size)
    }

    @Test
    fun `old backups without the attachments field still load`() {
        // 刻意不写 attachments —— 模拟上一版的备份文件
        val text = backupJson.encodeToString(sampleFile())

        val decoded = backupJson.decodeFromString<BackupFile>(text)

        assertEquals(emptyList<Attachment>(), decoded.conversations.single().messages.first().attachments)
    }

    @Test
    fun `attachments are kept as a nested list in the exported json`() {
        val file = sampleFile()
        val withAttachment = file.copy(
            conversations = file.conversations.map { conversation ->
                conversation.copy(
                    messages = conversation.messages.map { message ->
                        message.copy(
                            attachments = listOf(
                                Attachment(
                                    kind = Attachment.Kind.TEXT,
                                    name = "设定.md",
                                    data = "# 世界观",
                                ),
                            ),
                        )
                    },
                )
            },
        )

        val text = backupJson.encodeToString(withAttachment)

        // 嵌套列表而不是"把 JSON 塞进字符串"—— 备份是给人看的，能读能 diff
        assertTrue(text.contains("\"attachments\""))
        assertTrue(text.contains("\"设定.md\""))

        val decoded = backupJson.decodeFromString<BackupFile>(text)
        assertEquals("设定.md", decoded.conversations.single().messages.first().attachments.single().name)
    }

    @Test
    fun `compactions survive entity-backup-entity hop and json round trip`() {
        val compaction = CompactionEntity(
            id = "cmp-1",
            conversationId = "c1",
            throughMessageId = "m2",
            summary = "已确认架构方案与关键人名。",
            createdAt = 1_700_000_000_100,
            updatedAt = 1_700_000_000_200,
        )
        assertEquals(compaction, compaction.toBackup().toEntity("c1"))

        val conversationEntity = ConversationEntity(
            id = "c1",
            title = "一个会话",
            mode = "CREATIVE",
            provider = "DEEPSEEK",
            model = "deepseek-flash",
            createdAt = 1_699_000_000_000,
            updatedAt = 1_700_000_000_000,
        )
        val backedUp = conversationEntity.toBackup(
            messages = listOf(sampleMessage("m1", active = true, variant = 0)),
            presetIds = listOf("p1"),
            compactions = listOf(compaction),
        )
        val file = BackupFile(exportedAt = 1_700_000_000_000, conversations = listOf(backedUp))
        val decoded = backupJson.decodeFromString<BackupFile>(backupJson.encodeToString(file))
        assertEquals(listOf(compaction.toBackup()), decoded.conversations.single().compactions)
    }

    @Test
    fun `legacy backup json without compactions field decodes to empty list`() {
        val legacyJson = """{"id":"c-old","title":"旧会话","mode":"CREATIVE","createdAt":1,"updatedAt":2}"""
        val decoded = backupJson.decodeFromString<BackupConversation>(legacyJson)
        assertEquals(emptyList<BackupCompaction>(), decoded.compactions)
    }

    @Test
    fun `withFreshIds remaps compaction ids and throughMessageId to match remapped messages`() {
        val conv = sampleFile().conversations.single().copy(
            compactions = listOf(
                BackupCompaction(
                    id = "cmp-1",
                    throughMessageId = "m2",
                    summary = "前情摘要",
                    createdAt = 10L,
                    updatedAt = 20L,
                ),
            ),
        )
        val remapped = conv.withFreshIds("c-copy")
        val remappedMsgIds = remapped.messages.map { it.id }.toSet()
        val remappedCompaction = remapped.compactions.single()
        assertEquals("c-copy#cmp-1", remappedCompaction.id)
        assertEquals("c-copy#m2", remappedCompaction.throughMessageId)
        assertTrue(remappedCompaction.throughMessageId in remappedMsgIds)
    }

    @Test
    fun `forkCompactions remaps compactions inside forked path and skips out-of-path compactions`() {
        val originCompactions = listOf(
            CompactionEntity("cmp-in", "origin", "m2", "前两轮摘要", 10L, 20L),
            CompactionEntity("cmp-after", "origin", "m5", "分叉点之后摘要", 30L, 40L),
            CompactionEntity("cmp-other-branch", "origin", "m-alt", "另一分支摘要", 50L, 60L),
        )
        val oldToNew = mapOf("m1" to "n1", "m2" to "n2", "m3" to "n3")
        var seq = 0
        val forked = forkCompactions(
            compactions = originCompactions,
            newConversationId = "forked-conv",
            oldToNewMessageId = oldToNew,
        ) { "new-cmp-${++seq}" }

        assertEquals(1, forked.size)
        val kept = forked.single()
        assertEquals("new-cmp-1", kept.id)
        assertEquals("forked-conv", kept.conversationId)
        assertEquals("n2", kept.throughMessageId)
        assertEquals("前两轮摘要", kept.summary)
        assertEquals(10L, kept.createdAt)
        assertEquals(20L, kept.updatedAt)
    }

    @Test
    fun `renamed backup retains read-only memory receipts and remaps sources inside the copy`() {
        val conversation = sampleFile().conversations.single()
        val memory = com.simplechat.app.net.LocalReference("memory", "memory-id", "topic", "preview", "c1", "m1")
        val elsewhere = memory.copy(conversationId = "other", sourceMessageId = "another")
        val chat = memory.copy(kind = "conversation", id = "m1", sourceMessageId = "")
        val action = com.simplechat.app.net.MemoryMutation("saved", "memory-id", operationId = "live-operation")
        val block = com.simplechat.app.net.ReplyBlock.Text("answer", localReferences = listOf(memory, chat, elsewhere),
            memoryMutations = listOf(action))
        val source = conversation.copy(messages = conversation.messages.map { it.copy(timeline = listOf(block)) })
        val copied = source.withFreshIds("copy").messages.first().timeline.single() as com.simplechat.app.net.ReplyBlock.Text
        assertEquals(listOf(memory.copy(conversationId = "copy", sourceMessageId = "copy#m1"),
            chat.copy(conversationId = "copy", id = "copy#m1"), elsewhere), copied.localReferences)
        assertEquals(listOf(action.copy(operationId = "")), copied.memoryMutations)
        assertTrue(action.canUndo)
        assertTrue(!copied.memoryMutations.single().canUndo)
    }

    // ── P2-6: 压缩摘要主键隔离、锚点校验、单会话覆写往返与分叉继承 ──

    @Test
    fun `prepareImportedCompactions isolates duplicate compaction ids across conversations under MERGE and RENAME`() = runBlocking {
        // Simulate DB compactions table keyed by primary key `id`
        val dbCompactions = LinkedHashMap<String, CompactionEntity>()
        var seq = 0

        // First conversation c1 imports compaction with id = "shared-cmp-id"
        val c1Incoming = listOf(
            BackupCompaction(
                id = "shared-cmp-id",
                throughMessageId = "c1-m2",
                summary = "会话 1 的摘要",
                createdAt = 10L,
                updatedAt = 20L,
            ),
        )
        val c1Prepared = prepareImportedCompactions(
            conversationId = "c1",
            compactions = c1Incoming,
            validMessageIds = setOf("c1-m1", "c1-m2"),
            findOwnerConversationId = { dbCompactions[it]?.conversationId },
            newId = { "fresh-${++seq}" },
        )
        c1Prepared.forEach { dbCompactions[it.id] = it }
        assertEquals(1, c1Prepared.size)
        assertEquals("shared-cmp-id", c1Prepared.single().id)

        // Second conversation c2 (MERGE mode) carries the SAME compaction id "shared-cmp-id" plus an in-batch duplicate
        val c2Incoming = listOf(
            BackupCompaction(
                id = "shared-cmp-id",
                throughMessageId = "c2-m2",
                summary = "会话 2 的摘要 A",
                createdAt = 30L,
                updatedAt = 40L,
            ),
            BackupCompaction(
                id = "shared-cmp-id",
                throughMessageId = "c2-m3",
                summary = "会话 2 的摘要 B",
                createdAt = 31L,
                updatedAt = 41L,
            ),
        )
        val c2Prepared = prepareImportedCompactions(
            conversationId = "c2",
            compactions = c2Incoming,
            validMessageIds = setOf("c2-m1", "c2-m2", "c2-m3"),
            findOwnerConversationId = { dbCompactions[it]?.conversationId },
            newId = { "fresh-${++seq}" },
        )
        c2Prepared.forEach { dbCompactions[it.id] = it }

        // c1's original compaction MUST NOT be overwritten!
        assertEquals("c1", dbCompactions["shared-cmp-id"]?.conversationId)
        assertEquals("会话 1 的摘要", dbCompactions["shared-cmp-id"]?.summary)

        // Both of c2's compactions received distinct fresh ids and are preserved alongside c1
        assertEquals(2, c2Prepared.size)
        assertTrue(c2Prepared.all { it.id != "shared-cmp-id" && it.conversationId == "c2" })
        assertNotEquals(c2Prepared[0].id, c2Prepared[1].id)
        assertEquals(3, dbCompactions.size)

        // RENAME mode: remapped conversation also preserves original and creates isolated compaction
        val renamedConv = sampleFile().conversations.single().copy(
            id = "c1",
            compactions = c1Incoming.map { it.copy(throughMessageId = "m2") },
        ).withFreshIds("c1~rename")
        val renamedPrepared = prepareImportedCompactions(
            conversationId = renamedConv.id,
            compactions = renamedConv.compactions,
            validMessageIds = renamedConv.messages.map { it.id }.toSet(),
            findOwnerConversationId = { dbCompactions[it]?.conversationId },
            newId = { "fresh-${++seq}" },
        )
        renamedPrepared.forEach { dbCompactions[it.id] = it }
        assertEquals("c1", dbCompactions["shared-cmp-id"]?.conversationId)
        assertEquals(1, renamedPrepared.size)
        assertEquals("c1~rename", renamedPrepared.single().conversationId)
        assertNotEquals("shared-cmp-id", renamedPrepared.single().id)
    }

    @Test
    fun `prepareImportedCompactions rejects dangling or foreign throughMessageId and blank summaries`() = runBlocking {
        val incoming = listOf(
            BackupCompaction("cmp-valid", "m2", "有效摘要", 10L, 20L),
            BackupCompaction("cmp-foreign", "other-conv-msg", "跨会话伪造锚点", 10L, 20L),
            BackupCompaction("cmp-dangling", "deleted-msg", "已删除悬空锚点", 10L, 20L),
            BackupCompaction("cmp-blank-anchor", "", "空锚点", 10L, 20L),
            BackupCompaction("cmp-blank-summary", "m2", "   ", 10L, 20L),
        )
        val prepared = prepareImportedCompactions(
            conversationId = "c1",
            compactions = incoming,
            validMessageIds = setOf("m1", "m2"),
            findOwnerConversationId = { null },
        )

        assertEquals(1, prepared.size)
        assertEquals("cmp-valid", prepared.single().id)
        assertEquals("m2", prepared.single().throughMessageId)
    }

    @Test
    fun `scoped summaries and branch clears keep their scope through rename restore and fork`() = runBlocking {
        val edit = CompactionEntity("edit", "origin", "m1", "local edit", 1L, 2L, scopeMessageId = "m2")
        val clear = edit.copy(id = "clear", summary = "", throughMessageId = "m2")
        val other = edit.copy(id = "other", scopeMessageId = "other-branch")
        val conversation = sampleFile().conversations.single().copy(
            compactions = listOf(edit, clear, other).map { it.toBackup() },
        )
        val decoded = backupJson.decodeFromString<BackupConversation>(backupJson.encodeToString(conversation))
        val renamed = decoded.withFreshIds("copy")
        val restored = prepareImportedCompactions(
            conversationId = renamed.id,
            compactions = renamed.compactions,
            validMessageIds = setOf("copy#m1", "copy#m2"),
            findOwnerConversationId = { null },
        )
        assertEquals(listOf("copy#edit", "copy#clear"), restored.map { it.id })
        assertEquals(listOf("copy#m2", "copy#m2"), restored.map { it.scopeMessageId })
        assertEquals("", restored.last().summary)

        var forkSequence = 0
        val forked = forkCompactions(listOf(edit, clear, other), "fork", mapOf("m1" to "x", "m2" to "y")) {
            "fork-record-${++forkSequence}"
        }
        assertEquals(listOf("y", "y"), forked.map { it.scopeMessageId })
        assertEquals(listOf("local edit", ""), forked.map { it.summary })
        assertTrue(forkCompactions(listOf(edit), "fork", mapOf("m1" to "x")) { "id" }.isEmpty())
    }

    @Test
    fun `contextCapOverride and compactionModeOverride round-trip in backup json, restore by mode, and survive fork`() {
        val conversationEntity = ConversationEntity(
            id = "c1",
            title = "长篇小说",
            mode = "ROLEPLAY",
            provider = "ANTHROPIC",
            model = "claude-sonnet-4-6",
            createdAt = 1_699_000_000_000,
            updatedAt = 1_700_000_000_000,
        )
        val backedUp = conversationEntity.toBackup(
            messages = listOf(sampleMessage("m1", active = true, variant = 0)),
            presetIds = emptyList(),
            compactions = emptyList(),
            contextCapOverride = 64_000,
            compactionModeOverride = "LITERARY",
            immersiveRoleplaySince = 1_699_123_456_789L,
        )
        val file = BackupFile(exportedAt = 1_700_000_000_000, conversations = listOf(backedUp))
        val encoded = backupJson.encodeToString(file)
        val decoded = backupJson.decodeFromString<BackupFile>(encoded).conversations.single()

        assertEquals(64_000, decoded.contextCapOverride)
        assertEquals("LITERARY", decoded.compactionModeOverride)
        assertEquals(1_699_123_456_789L, decoded.immersiveRoleplaySince)

        // Legacy backup without override fields decodes cleanly to nulls
        val legacy = backupJson.decodeFromString<BackupConversation>(
            """{"id":"c-old","title":"旧会话","mode":"CREATIVE","createdAt":1,"updatedAt":2}""",
        )
        assertNull(legacy.contextCapOverride)
        assertNull(legacy.compactionModeOverride)
        assertNull(legacy.immersiveRoleplaySince)

        // RENAME preserves overrides through withFreshIds
        val renamed = decoded.withFreshIds("c1-copy")
        assertEquals(64_000, renamed.contextCapOverride)
        assertEquals("LITERARY", renamed.compactionModeOverride)
        assertEquals(decoded.immersiveRoleplaySince, renamed.immersiveRoleplaySince)

        // Restore semantics across MERGE / RENAME / REPLACE_SAME
        val caps = LinkedHashMap<String, Int>()
        val modes = LinkedHashMap<String, String>()
        val immersive = mutableMapOf<String, Long>()
        val setCap: (String, Int?) -> Unit = { id, cap -> if (cap == null) caps.remove(id) else caps[id] = cap }
        val setMode: (String, String?) -> Unit = { id, mode -> if (mode == null) modes.remove(id) else modes[id] = mode }

        applyImportedConversationOverrides(
            conversationId = "c1",
            replacedConversationId = null,
            mode = ImportMode.MERGE,
            contextCapOverride = decoded.contextCapOverride,
            compactionModeOverride = decoded.compactionModeOverride,
            setContextCap = setCap,
            setCompactionMode = setMode,
            immersiveRoleplaySince = decoded.immersiveRoleplaySince,
            enableImmersiveRoleplay = { id, since -> immersive[id] = since },
        )
        assertEquals(mapOf("c1" to 1_699_123_456_789L), immersive)
        assertEquals(64_000, caps["c1"])
        assertEquals("LITERARY", modes["c1"])

        // REPLACE_SAME clears overrides when replaced by a backup with null overrides (and clears old clashing id)
        applyImportedConversationOverrides(
            conversationId = "c1-new",
            replacedConversationId = "c1",
            mode = ImportMode.REPLACE_SAME,
            contextCapOverride = null,
            compactionModeOverride = "GENERAL",
            setContextCap = setCap,
            setCompactionMode = setMode,
            immersiveRoleplaySince = legacy.immersiveRoleplaySince,
            enableImmersiveRoleplay = { id, since -> immersive[id] = since },
        )
        assertTrue("c1-new" !in immersive)
        assertNull(caps["c1"])
        assertNull(modes["c1"])
        assertNull(caps["c1-new"])
        assertEquals("GENERAL", modes["c1-new"])

        // Fork inherits origin conversation overrides without mutating origin
        caps["origin-conv"] = 128_000
        modes["origin-conv"] = "LITERARY"
        immersive["origin-conv"] = 1_699_234_567_890L
        copyConversationOverridesForFork(
            originConversationId = "origin-conv",
            forkedConversationId = "forked-conv",
            getContextCap = caps::get,
            getCompactionMode = modes::get,
            setContextCap = setCap,
            setCompactionMode = setMode,
            immersiveRoleplaySince = immersive::get,
            enableImmersiveRoleplay = { id, since -> immersive[id] = since },
        )
        assertEquals(1_699_234_567_890L, immersive["forked-conv"])
        assertEquals(immersive["origin-conv"], immersive["forked-conv"])
        assertEquals(128_000, caps["forked-conv"])
        assertEquals("LITERARY", modes["forked-conv"])
        assertEquals(128_000, caps["origin-conv"])
        assertEquals("LITERARY", modes["origin-conv"])
    }

    @Test
    fun immersiveRoleplayFollowsTheImportedIdAndCannotBeReversedByOlderBackups() {
        val legacy = backupJson.decodeFromString<BackupConversation>(
            """{"id":"c","title":"旧会话","mode":"CREATIVE","createdAt":1,"updatedAt":2}""",
        )
        val enabled = mutableMapOf<String, Long>()
        fun restore(chat: BackupConversation, mode: ImportMode) {
            applyImportedConversationOverrides(
                conversationId = chat.id,
                replacedConversationId = chat.id.takeIf { mode == ImportMode.REPLACE_SAME },
                mode = mode,
                contextCapOverride = null,
                compactionModeOverride = null,
                setContextCap = { _, _ -> },
                setCompactionMode = { _, _ -> },
                immersiveRoleplaySince = chat.immersiveRoleplaySince,
                enableImmersiveRoleplay = { id, since -> enabled[id] = since },
            )
        }
        val immersive = legacy.copy(immersiveRoleplaySince = 2L)
        restore(immersive.withFreshIds("copy"), ImportMode.RENAME)
        assertEquals(mapOf("copy" to 2L), enabled)
        restore(immersive, ImportMode.MERGE)
        restore(legacy, ImportMode.REPLACE_SAME)
        restore(legacy, ImportMode.MERGE)
        assertEquals(mapOf("copy" to 2L, "c" to 2L), enabled)
    }

    @Test
    fun `stripPrivateMemoryReceipts strips local references and mutations and drops empty carrier blocks`() {
        val ref = com.simplechat.app.net.LocalReference("memory", "m1", "隐私", "敏感内容", "c-secret", alias = "M1")
        val mutation = com.simplechat.app.net.MemoryMutation(
            action = "saved",
            memoryId = "m1",
            topic = "隐私",
            content = "敏感内容",
            operationId = "op-1",
            evidence = "用户原话",
        )
        val citation = com.simplechat.app.net.Citation("https://example.com", "Example")
        val blocks = listOf(
            com.simplechat.app.net.ReplyBlock.Thinking("先思考"),
            com.simplechat.app.net.ReplyBlock.Text("正常回答", citations = listOf(citation), localReferences = listOf(ref), memoryMutations = listOf(mutation)),
            com.simplechat.app.net.ReplyBlock.Text("", localReferences = listOf(ref), memoryMutations = listOf(mutation)),
        )

        val stripped = stripPrivateMemoryReceipts(blocks)
        assertEquals(2, stripped.size)
        assertTrue(stripped[0] is com.simplechat.app.net.ReplyBlock.Thinking)
        val textBlock = stripped[1] as com.simplechat.app.net.ReplyBlock.Text
        assertEquals("正常回答", textBlock.text)
        assertEquals(listOf(citation), textBlock.citations)
        assertTrue(textBlock.localReferences.isEmpty())
        assertTrue(textBlock.memoryMutations.isEmpty())

        // Encoded string overload returns null when only carrier blocks existed
        val carrierOnlyEncoded = com.simplechat.app.net.ReplyBlocks.encode(
            listOf(com.simplechat.app.net.ReplyBlock.Text("", localReferences = listOf(ref))),
        )
        assertNull(stripPrivateMemoryReceipts(carrierOnlyEncoded))
    }

    @Test
    fun `stripMemoryMutationsForFork clears mutations while retaining local references and drops empty mutation carriers`() {
        val ref = com.simplechat.app.net.LocalReference("memory", "m1", "偏好", "喜欢猫", alias = "M1")
        val mutation = com.simplechat.app.net.MemoryMutation("updated", "m1", "偏好", "喜欢猫", operationId = "op-2")
        val blocks = listOf(
            com.simplechat.app.net.ReplyBlock.Text("正文", localReferences = listOf(ref), memoryMutations = listOf(mutation)),
            com.simplechat.app.net.ReplyBlock.Text("", localReferences = listOf(ref), memoryMutations = listOf(mutation)),
            com.simplechat.app.net.ReplyBlock.Text("", memoryMutations = listOf(mutation)),
        )

        val forked = stripMemoryMutationsForFork(blocks)
        assertEquals(2, forked.size)
        val first = forked[0] as com.simplechat.app.net.ReplyBlock.Text
        assertEquals(listOf(ref), first.localReferences)
        assertTrue(first.memoryMutations.isEmpty())
        val second = forked[1] as com.simplechat.app.net.ReplyBlock.Text
        assertEquals(listOf(ref), second.localReferences)
        assertTrue(second.memoryMutations.isEmpty())

        val encoded = com.simplechat.app.net.ReplyBlocks.encode(blocks)
        val decodedForked = com.simplechat.app.net.ReplyBlocks.decode(stripMemoryMutationsForFork(encoded))
        assertEquals(forked, decodedForked)
    }

    @Test
    fun `messageDigests survive entity-backup-entity hop json round trip withFreshIds and fork`() {
        val digest = MessageDigestEntity(
            messageId = "m2",
            conversationId = "c1",
            contentHash = MessageDigests.contentHash("正文"),
            spokenSummary = "精简后的助手口语摘要。",
            updatedAt = 1_700_000_000_500L,
        )
        assertEquals(digest, digest.toBackup().toEntity("c1"))

        val conversationEntity = ConversationEntity(
            id = "c1",
            title = "一个会话",
            mode = "CREATIVE",
            provider = "DEEPSEEK",
            model = "deepseek-flash",
            createdAt = 1_699_000_000_000,
            updatedAt = 1_700_000_000_000,
        )
        val backedUp = conversationEntity.toBackup(
            messages = listOf(
                sampleMessage("m1", active = false, variant = 0),
                sampleMessage("m2", active = true, variant = 1),
            ),
            presetIds = emptyList(),
            messageDigests = listOf(digest),
        )
        val file = BackupFile(exportedAt = 1_700_000_000_000, conversations = listOf(backedUp))
        val decoded = backupJson.decodeFromString<BackupFile>(backupJson.encodeToString(file))
        val decodedConv = decoded.conversations.single()
        assertEquals(listOf(digest.toBackup()), decodedConv.messageDigests)

        // Legacy BackupConversation JSON without messageDigests decodes cleanly to emptyList()
        val legacy = backupJson.decodeFromString<BackupConversation>(
            """{"id":"c-old","title":"旧会话","mode":"CREATIVE","createdAt":1,"updatedAt":2}""",
        )
        assertEquals(emptyList<BackupMessageDigest>(), legacy.messageDigests)

        // RENAME via withFreshIds remaps messageDigests[].messageId to match remapped messages
        val renamed = decodedConv.withFreshIds("c-copy")
        val remappedMsgIds = renamed.messages.map { it.id }.toSet()
        val remappedDigest = renamed.messageDigests.single()
        assertEquals("c-copy#m2", remappedDigest.messageId)
        assertTrue(remappedDigest.messageId in remappedMsgIds)
        assertEquals(digest.contentHash, remappedDigest.contentHash)
        assertEquals(digest.spokenSummary, remappedDigest.spokenSummary)

        // forkMessageDigests keeps only digests inside forked path and remaps conversationId/messageId
        val outOfPath = digest.copy(messageId = "m-other")
        val forked = forkMessageDigests(
            digests = listOf(digest, outOfPath),
            newConversationId = "c-fork",
            oldToNewMessageId = mapOf("m1" to "n1", "m2" to "n2"),
        )
        assertEquals(1, forked.size)
        assertEquals(digest.copy(messageId = "n2", conversationId = "c-fork"), forked.single())
    }
}
