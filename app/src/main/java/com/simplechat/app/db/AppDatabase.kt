package com.simplechat.app.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.simplechat.app.data.Attachments

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        PresetEntity::class,
        ConversationPresetEntity::class,
        CompactionEntity::class,
        DraftEntity::class,
        DraftAttachmentEntity::class,
        AttachmentRefEntity::class,
        SearchFtsEntity::class,
        SearchRefEntity::class,
        SearchDirtyEntity::class,
        ConversationSummaryEntity::class,
        MessageDigestEntity::class,
    ],
    // 导出的 v1、v2 都已使用 parentId 消息树，表与索引相同。
    // v3：messages 增加 attachments（图片 / 纯文本附件）
    // v4：messages 增加 model（记下这条是哪个模型写的）
    // v5：新增 drafts（未发送的输入草稿）
    // v6：drafts 增加 title（「新对话」的待用标题）
    // v7：messages 增加 timeline / stopReason（Anthropic 兼容通道的内容块时间线）
    // v8：新增 attachment_refs（落盘图片的引用，删会话时据此清理文件）
    // v9：跨会话检索 —— 全文索引 search_fts / search_refs / search_dirty 与会话摘要
    // v10：侧边栏按首条消息的来源分类
    // v11：落盘图片按文件和会话共同登记，补回旧分叉的引用。
    // v12：后台完成的回复保持未读，直到重新打开该会话。
    // v13：压缩摘要按分支生效。
    // v14：未发送的附件与草稿一起恢复。
    // v15：持久化消息级口语/语义压缩摘要（message_digests）。
    // v16 为旧 Alpha 的虚构会话标记，v17 增加奇遇进度和结束时间。
    // v18 只索引有来源的角色互动，旧聊天不猜测归属。
    // v19 分段摘要只补充新压缩的来源。旧摘要仍可直接读取、编辑和清空。
    version = 19,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun conversationDao(): ConversationDao
    internal abstract fun adventureDao(): AdventureDao

    abstract fun messageDao(): MessageDao

    abstract fun presetDao(): PresetDao

    abstract fun conversationPresetDao(): ConversationPresetDao

    abstract fun compactionDao(): CompactionDao

    abstract fun draftDao(): DraftDao

    abstract fun attachmentRefDao(): AttachmentRefDao

    abstract fun searchDao(): SearchDao

    abstract fun summaryDao(): SummaryDao

    abstract fun messageDigestDao(): MessageDigestDao

    companion object {

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) = Unit
        }

        /**
         * v2 → v3：只加一列，纯增量。
         *
         * ⚠️ **每次改 schema 都必须配一条显式 Migration。**
         *
         * 这里原本是 `fallbackToDestructiveMigration(dropAllTables = true)` ——
         * 开发期图省事，但它意味着"用户升级一次 App，全部对话凭空消失"。
         * 用户真机上已经有成篇的稿子，这个代价不能接受。
         * 宁可让它崩（看得见、能修），也不能让它静默清库。
         */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN attachments TEXT")
            }
        }

        /**
         * v3 → v4：加一列 `model`，纯增量。
         *
         * 只给**新生成的消息**写得进去 —— 老消息这一列是 NULL，
         * 界面上就不显示模型名（而不是显示一个猜的），这是刻意的：
         * 老会话里可能混着好几个模型，硬填一个反而是假信息。
         */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN model TEXT")
            }
        }

        /**
         * v4 → v5：新增 `drafts` 表，纯增量。
         *
         * 会话里没发出去的输入草稿。⚠️ SQL 必须和 Room 生成的 schema **逐字对齐**
         * （列序、NOT NULL、主键写法都算），否则升级时的 schema 校验会当场崩。
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `drafts` (" +
                        "`conversationId` TEXT NOT NULL, " +
                        "`text` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`conversationId`))"
                )
            }
        }

        /**
         * v5 → v6：`drafts` 加一列 `title`，纯增量。
         *
         * 「新对话」的待用标题 —— 用户在发出第一条消息之前就起好了名，而那时会话行
         * 还不存在。与草稿同一个处境，一起记在 `drafts` 里。
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE drafts ADD COLUMN title TEXT")
            }
        }

        /**
         * v6 → v7：`messages` 加两列，纯增量。
         *
         * - `timeline`：Anthropic 兼容通道的内容块时间线（JSON），null 表示这条回复
         *   没有结构（OpenAI 兼容通道、或升级前的老消息）。
         * - `stopReason`：结束原因，续写能力与安全拒绝的收尾都依赖它。
         *
         * 老消息两列都是 NULL —— 界面照旧走「思考栏 + 正文」的老渲染，
         * 不需要回填，也无从回填（信息当初就没收到）。
         */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN timeline TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN stopReason TEXT")
            }
        }

        /**
         * v7 → v8：新增落盘图片的引用表。
         *
         * 只加表、不动老数据。**旧的图片仍在 `messages.attachments` 里内联**
         * （历史数据不迁移，读写两条路并存），所以升级不会丢图，也不会变大。
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `attachment_refs` (" +
                        "`path` TEXT NOT NULL, " +
                        "`conversationId` TEXT NOT NULL, " +
                        "PRIMARY KEY(`path`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_attachment_refs_conversationId` " +
                        "ON `attachment_refs` (`conversationId`)",
                )
            }
        }

        /**
         * 把「哪些东西要重建索引」记进 `search_dirty` 的触发器。
         *
         * 只记键、不切词：写路径（流式落盘每秒都在写）因此只多一条极小的插入。
         * 级联删除也会触发 —— 删会话时每条消息各记一条，索引器据此删掉对应的索引行。
         * 全部 `IF NOT EXISTS`：迁移与每次打开库都跑一遍，幂等。
         */
        private val SEARCH_TRIGGERS = listOf(
            "CREATE TRIGGER IF NOT EXISTS search_messages_ai AFTER INSERT ON messages BEGIN " +
                "INSERT OR IGNORE INTO search_dirty(dirtyKey) VALUES ('m:' || new.id); END",
            "CREATE TRIGGER IF NOT EXISTS search_messages_au AFTER UPDATE OF content, status, excluded, role ON messages BEGIN " +
                "INSERT OR IGNORE INTO search_dirty(dirtyKey) VALUES ('m:' || new.id); END",
            "CREATE TRIGGER IF NOT EXISTS search_messages_ad AFTER DELETE ON messages BEGIN " +
                "INSERT OR IGNORE INTO search_dirty(dirtyKey) VALUES ('m:' || old.id); END",
            "CREATE TRIGGER IF NOT EXISTS search_conversations_ai AFTER INSERT ON conversations BEGIN " +
                "INSERT OR IGNORE INTO search_dirty(dirtyKey) VALUES ('t:' || new.id); END",
            "CREATE TRIGGER IF NOT EXISTS search_conversations_au AFTER UPDATE OF title ON conversations BEGIN " +
                "INSERT OR IGNORE INTO search_dirty(dirtyKey) VALUES ('t:' || new.id); END",
            "CREATE TRIGGER IF NOT EXISTS search_conversations_ad AFTER DELETE ON conversations BEGIN " +
                "DELETE FROM conversation_summaries WHERE conversationId = old.id; " +
                "INSERT OR IGNORE INTO search_dirty(dirtyKey) VALUES ('c:' || old.id); END",
            "CREATE TRIGGER IF NOT EXISTS search_summaries_ai AFTER INSERT ON conversation_summaries BEGIN " +
                "INSERT OR IGNORE INTO search_dirty(dirtyKey) VALUES ('s:' || new.conversationId); END",
            "CREATE TRIGGER IF NOT EXISTS search_summaries_au AFTER UPDATE ON conversation_summaries BEGIN " +
                "INSERT OR IGNORE INTO search_dirty(dirtyKey) VALUES ('s:' || new.conversationId); END",
            "CREATE TRIGGER IF NOT EXISTS search_summaries_ad AFTER DELETE ON conversation_summaries BEGIN " +
                "INSERT OR IGNORE INTO search_dirty(dirtyKey) VALUES ('s:' || old.conversationId); END",
        )

        private val SEARCH_TRIGGER_NAMES = listOf(
            "search_messages_ai",
            "search_messages_au",
            "search_messages_ad",
            "search_conversations_ai",
            "search_conversations_au",
            "search_conversations_ad",
            "search_summaries_ai",
            "search_summaries_au",
            "search_summaries_ad",
        )

        /**
         * 维护 `message_digests` 一致性的三条幂等触发器（v15）：
         * 消息删除、正文修改或会话删除时自动清理对应的陈旧摘要。
         */
        private val DIGEST_TRIGGERS = listOf(
            "CREATE TRIGGER IF NOT EXISTS digest_messages_ad AFTER DELETE ON messages BEGIN " +
                "DELETE FROM message_digests WHERE messageId = old.id; END",
            "CREATE TRIGGER IF NOT EXISTS digest_messages_au AFTER UPDATE OF content ON messages WHEN old.content != new.content BEGIN " +
                "DELETE FROM message_digests WHERE messageId = new.id; END",
            "CREATE TRIGGER IF NOT EXISTS digest_conversations_ad AFTER DELETE ON conversations BEGIN " +
                "DELETE FROM message_digests WHERE conversationId = old.id; END",
        )

        private val DIGEST_TRIGGER_NAMES = listOf(
            "digest_messages_ad",
            "digest_messages_au",
            "digest_conversations_ad",
        )

        private val ALL_TRIGGERS = SEARCH_TRIGGERS + DIGEST_TRIGGERS

        private val ALL_TRIGGER_NAMES_SQL = (SEARCH_TRIGGER_NAMES + DIGEST_TRIGGER_NAMES)
            .joinToString(",") { "'$it'" }

        private fun createSearchTriggers(db: SupportSQLiteDatabase) = SEARCH_TRIGGERS.forEach(db::execSQL)

        private fun createDigestTriggers(db: SupportSQLiteDatabase) = DIGEST_TRIGGERS.forEach(db::execSQL)

        private fun createAllTriggers(db: SupportSQLiteDatabase) = ALL_TRIGGERS.forEach(db::execSQL)

        private fun hasAllTriggers(db: SupportSQLiteDatabase): Boolean =
            runCatching {
                db.query(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name IN ($ALL_TRIGGER_NAMES_SQL)",
                ).use { cursor ->
                    cursor.moveToFirst() && cursor.getInt(0) == ALL_TRIGGERS.size
                }
            }.getOrDefault(false)

        /**
         * v8 → v9：跨会话检索的全文索引与会话摘要，纯增量。
         *
         * 建表 SQL 逐字取自 Room 生成的 `schemas/9.json`。老数据整库记为「待索引」，
         * 由后台索引器分批切词写入；在它追平之前，检索自动退回逐条比对的老路径。
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                SCHEMA_9_SQL.forEach(db::execSQL)
                createSearchTriggers(db)
                db.execSQL(
                    "INSERT OR IGNORE INTO search_dirty(dirtyKey) SELECT 'm:' || id FROM messages " +
                        "WHERE role IN ('user', 'assistant') AND status IN ('DONE', 'STOPPED') AND excluded = 0",
                )
                db.execSQL("INSERT OR IGNORE INTO search_dirty(dirtyKey) SELECT 't:' || id FROM conversations")
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN imageChat INTEGER")
                // 即使独立的生图历史已删除，首轮回复里仍可能保留本地生成的图片。
                // 旧版生图面板把原提示词写入无聊天模型的回复，附件按 Attachments.encode 紧凑编码。
                db.execSQL("""
                    UPDATE conversations SET imageChat = 1 WHERE id IN (
                        SELECT u.conversationId FROM messages u
                        JOIN messages a ON a.conversationId = u.conversationId AND a.parentId = u.id
                        WHERE u.parentId = '' AND u.variantIndex = 0 AND u.role = 'user'
                          AND a.variantIndex = 0 AND a.role = 'assistant' AND coalesce(a.model, '') = ''
                          AND a.content = u.content AND instr(a.attachments, '"kind":"IMAGE","name":"generated-') > 0
                    )
                """)
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE attachment_refs RENAME TO attachment_refs_v10")
                db.execSQL("CREATE TABLE attachment_refs (path TEXT NOT NULL, conversationId TEXT NOT NULL, PRIMARY KEY(path, conversationId))")
                db.execSQL("""
                    INSERT INTO attachment_refs SELECT r.path, r.conversationId FROM attachment_refs_v10 r
                    JOIN conversations c ON c.id = r.conversationId
                """)
                db.execSQL("DROP TABLE attachment_refs_v10")
                db.execSQL("CREATE INDEX index_attachment_refs_conversationId ON attachment_refs(conversationId)")
                backfillAttachmentReferences(db)
            }
        }

        private fun backfillAttachmentReferences(db: SupportSQLiteDatabase) {
            // v8–v10 stored compact JSON. Skip inline-only images without loading their Base64.
            // A stored image can share a row with a large text attachment, so bound every CursorWindow cell.
            val chunk = 64 * 1024
            val rows = """
                SELECT rowid, conversationId, length(attachments), substr(attachments, 1, $chunk)
                FROM messages WHERE instr(attachments, '"path":"') > 0
            """
            db.compileStatement("INSERT OR IGNORE INTO attachment_refs(path, conversationId) VALUES (?, ?)").use { insert ->
                db.query(rows).use { cursor ->
                    while (cursor.moveToNext()) {
                        val length = cursor.getLong(2)
                        val json = if (length <= chunk) cursor.getString(3) else buildString {
                            append(cursor.getString(3))
                            var offset = chunk + 1L
                            while (offset <= length) {
                                db.query(
                                    "SELECT substr(attachments, ?, ?) FROM messages WHERE rowid = ?",
                                    arrayOf(offset, chunk.toLong(), cursor.getLong(0)),
                                ).use { part ->
                                    check(part.moveToFirst())
                                    append(part.getString(0))
                                }
                                offset += chunk
                            }
                        }
                        insert.bindString(2, cursor.getString(1))
                        for (attachment in Attachments.decode(json)) {
                            val path = attachment.path?.takeIf { it.isNotBlank() } ?: continue
                            insert.bindString(1, path)
                            insert.executeInsert()
                        }
                    }
                }
            }
        }

        private val SCHEMA_9_SQL = listOf(
            "CREATE VIRTUAL TABLE IF NOT EXISTS `search_fts` USING FTS4(" +
                "`conversationId` TEXT NOT NULL, `refId` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                "`createdAt` INTEGER NOT NULL, `tokens` TEXT NOT NULL, " +
                "notindexed=`conversationId`, notindexed=`refId`, notindexed=`kind`, notindexed=`createdAt`)",
            "CREATE TABLE IF NOT EXISTS `search_refs` (" +
                "`refKey` TEXT NOT NULL, `docid` INTEGER NOT NULL, `conversationId` TEXT NOT NULL, " +
                "PRIMARY KEY(`refKey`))",
            "CREATE INDEX IF NOT EXISTS `index_search_refs_conversationId` ON `search_refs` (`conversationId`)",
            "CREATE TABLE IF NOT EXISTS `search_dirty` (`dirtyKey` TEXT NOT NULL, PRIMARY KEY(`dirtyKey`))",
            "CREATE TABLE IF NOT EXISTS `conversation_summaries` (" +
                "`conversationId` TEXT NOT NULL, `summary` TEXT NOT NULL, `keywords` TEXT NOT NULL, " +
                "`messageCount` INTEGER NOT NULL, `throughMessageId` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`conversationId`))",
        )

        /** v14 → v15：新增消息级口语/语义压缩摘要表 `message_digests` 及三条清理触发器。 */
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `message_digests` (" +
                        "`messageId` TEXT NOT NULL, " +
                        "`conversationId` TEXT NOT NULL, " +
                        "`contentHash` TEXT NOT NULL, " +
                        "`spokenSummary` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`messageId`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_message_digests_conversationId` " +
                        "ON `message_digests` (`conversationId`)",
                )
                createDigestTriggers(db)
            }
        }

        /** 新装（onCreate）建全部触发器；打开（onOpen）先只读检查 sqlite_master，全齐时跳过 12 条 DDL。 */
        private val SEARCH_CALLBACK = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) = createAllTriggers(db)
            override fun onOpen(db: SupportSQLiteDatabase) {
                if (!hasAllTriggers(db)) createAllTriggers(db)
            }
        }

        fun build(context: Context, name: String = "simplechat.db"): AppDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                name,
            )
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    object : Migration(11, 12) {
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE conversations ADD COLUMN unseenReply INTEGER NOT NULL DEFAULT 0")
                        }
                    },
                    object : Migration(12, 13) {
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE compactions ADD COLUMN scopeMessageId TEXT")
                        }
                    },
                    object : Migration(13, 14) {
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL(
                                """CREATE TABLE IF NOT EXISTS draft_attachments (
                                    conversationId TEXT NOT NULL PRIMARY KEY,
                                    payload BLOB NOT NULL,
                                    FOREIGN KEY(conversationId) REFERENCES drafts(conversationId) ON DELETE CASCADE
                                )""",
                            )
                        }
                    },
                    MIGRATION_14_15,
                    object : Migration(15, 16) {
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE conversations ADD COLUMN tavernChat INTEGER NOT NULL DEFAULT 0")
                        }
                    },
                    object : Migration(16, 17) {
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE conversations ADD COLUMN adventureState TEXT")
                            db.execSQL("ALTER TABLE conversations ADD COLUMN adventureEndedAt INTEGER")
                        }
                    },
                    object : Migration(17, 18) {
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE messages ADD COLUMN companionScope TEXT")
                            db.execSQL("CREATE INDEX index_messages_companionScope_createdAt ON messages(companionScope, createdAt)")
                        }
                    },
                    object : Migration(18, 19) {
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE compactions ADD COLUMN segments TEXT NOT NULL DEFAULT '[]'")
                        }
                    },
                )
                .addCallback(SEARCH_CALLBACK)
                .build()
    }
}
