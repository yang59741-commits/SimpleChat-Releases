package com.simplechat.app.data

import androidx.room.withTransaction
import com.simplechat.app.R
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.db.ConversationPresetEntity
import com.simplechat.app.db.PresetEntity
import com.simplechat.app.ui.chat.Preset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class ChatPresetStore(
    private val db: AppDatabase,
) {
    private val presets = db.presetDao()
    private val conversationPresets = db.conversationPresetDao()

    fun observePresets(): Flow<List<Preset>> = presets.observeAll().map { list -> list.map { it.toUi() } }

    /** 该会话挂载的预设 id，按拼接顺序。 */
    suspend fun getEnabledPresetIds(conversationId: String): List<String> =
        conversationPresets.getFor(conversationId)
            .filter { it.enabled }
            .map { it.presetId }

    /** 预设挂载关系：**先清后写**，`sortOrder` 即拼接顺序。 */
    suspend fun writePresetLinks(conversationId: String, presetIds: List<String>) {
        conversationPresets.clear(conversationId)
        if (presetIds.isEmpty()) return
        conversationPresets.upsertAll(
            presetIds.mapIndexed { index, presetId ->
                ConversationPresetEntity(
                    conversationId = conversationId,
                    presetId = presetId,
                    sortOrder = index,
                    enabled = true,
                )
            },
        )
    }

    /**
     * 让库里的**内置预设**与代码保持一致（每次启动跑一次，很便宜）。
     *
     * 规则（不额外存"种子版本号"，靠时间戳区分）：
     *
     * - 内置预设**不存在** → 插入
     * - 存在且**没被改过**（`createdAt == updatedAt`）→ 用代码里的最新文案覆盖
     * - 存在但**被改过** → 原样不动（用户的手笔优先）
     * - 已下线的旧内置预设（[retiredPresetIds]）且没被改过 → 删掉
     *
     * 于是开发期"改文案"是顺手的：改代码 → 下次启动自动生效，**不用清应用数据**；
     * 而用户在界面上改过的预设不会被覆盖。
     *
     * ⚠️ `createdAt` 必须由 [upsertPreset] 保留 —— 它是这里唯一的"改过没"判据。
     */
    suspend fun reconcileBuiltInPresets() {
        val now = System.currentTimeMillis()
        val existing = presets.getAll().associateBy { it.id }

        builtInPresets().forEachIndexed { index, preset ->
            val row = existing[preset.id]
            // 用户改过就跳过（updatedAt 被界面那条路径推后了）
            if (row != null && row.updatedAt > row.createdAt) return@forEachIndexed
            presets.upsert(
                PresetEntity(
                    id = preset.id,
                    name = preset.name,
                    content = preset.content,
                    sortOrder = index,
                    createdAt = row?.createdAt ?: now,
                    updatedAt = now,
                ),
            )
        }

        // 上一代的内置预设：没被改过就清掉，免得列表里留着一批用不上的条目
        retiredPresetIds.forEach { id ->
            val row = existing[id] ?: return@forEach
            if (row.updatedAt == row.createdAt) presets.delete(id)
        }
    }

    suspend fun movePreset(id: String, by: Int) = db.withTransaction {
        val current = presets.getAll().toMutableList()
        val from = current.indexOfFirst { it.id == id }
        if (from < 0) return@withTransaction
        val to = (from + by.coerceIn(-1, 1)).coerceIn(current.indices)
        if (from == to) return@withTransaction
        current.add(to, current.removeAt(from))
        current.forEachIndexed { i, preset -> if (preset.sortOrder != i) presets.setPosition(preset.id, i) }
    }

    suspend fun upsertPreset(preset: Preset, order: Int) {
        val now = System.currentTimeMillis()
        // ⚠️ 保留 createdAt —— 它是 reconcileBuiltInPresets 判断"这条被改过没"的依据
        val createdAt = presets.findById(preset.id)?.createdAt ?: now
        presets.upsert(
            PresetEntity(
                id = preset.id,
                name = preset.name,
                content = preset.content,
                sortOrder = order,
                createdAt = createdAt,
                updatedAt = now,
            ),
        )
    }

    suspend fun deletePreset(id: String) = presets.delete(id)

    private companion object {
        /**
         * 内置预设。刻意只做「一段提示词」，不做结构化角色卡（§9.1.1①）。
         *
         * ⚠️ 这里的文案是**会被 reconcileBuiltInPresets 同步到库里**的：改完下次启动生效，
         * 不用清数据；但用户在界面上改过的预设不会被覆盖（见那个函数的规则）。
         *
         * 是**函数**而不是 val：文案随界面语言取（`preset_*`），换语言后
         * 下次启动就会把没改过的内置预设同步成新语言 —— 这正是想要的行为。
         */
        fun builtInPresets(): List<Preset> = listOf(
            Preset(
                id = "novel",
                name = Res.get(R.string.preset_novel_name),
                content = Res.get(R.string.preset_novel_body),
            ),
            Preset(
                id = "essay",
                name = Res.get(R.string.preset_prose_name),
                content = Res.get(R.string.preset_prose_body),
            ),
            Preset(
                id = "poem",
                name = Res.get(R.string.preset_poem_name),
                content = Res.get(R.string.preset_poem_body),
            ),
        )

        /**
         * 上一代内置预设的 id。
         *
         * 没被用户改过的会顺手删掉（免得预设列表里留着一批用不上的条目）；
         * 改过的留着不动 —— 那是用户的东西。
         */
        val retiredPresetIds = listOf("third-person", "slow-pace", "role-a")
    }
}
