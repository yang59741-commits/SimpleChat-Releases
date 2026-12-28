package com.simplechat.app.data

import com.simplechat.app.db.MessageEntity

internal object BackupSamples {
    fun sampleMessage(id: String, active: Boolean, variant: Int) = MessageEntity(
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

    fun sampleFile() = BackupFile(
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
}
