package com.simplechat.app.notes

import com.simplechat.app.net.ToolDto
import java.util.UUID
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object StickyNoteToolContract {
    const val READ_NOTES = "read_notes"
    const val PROPOSE_ADD_NOTE = "propose_add_note"
    const val PROPOSE_EDIT_NOTE = "propose_edit_note"
    const val DELETE_NOTE = "delete_note"
    const val SHOW_NOTE_BOARD = "show_note_board"

    const val MAX_READS = 2
    const val MAX_PROPOSALS = 3
    const val STALE_NOTE = "便签已变更，请重新调用 read_notes 核对后再操作。"
    const val MAX_SHOW = 1
    const val MAX_QUERY_LENGTH = 200

    const val POLICY =
        "结合上下文和已有便签，自主判断哪些事值得帮用户记下来。即使安排隐含在对话中，也可以主动用 propose_add_note 建议新增，已有事项改期或有调整时用 propose_edit_note 建议修改，无需等用户下指令。" +
            "大约半年以内的安排通常用便签，超过半年左右的长期目标可用长期记忆（goal）。半年仅供参考，并非硬性日期限制。避免重复提议或两处重复记录。" +
            "尊重用户拒绝记录的意愿，不记录密码、密钥或令牌。注意区分用户自己的安排与闲聊、转述或举例。" +
            "日期明确时结合当前本地时间换算 due_at，用 YYYY-MM-DD，有具体时刻再用 YYYY-MM-DD HH:mm。日期未定也可提议，省略 due_at，不猜测时间。到期弹窗提醒遵循用户设置。" +
            "已完成的事项可用 propose_edit_note 仅传 note_id 与 status=DONE 划去，不再需要的便签可用 delete_note 移入回收站，两者直接生效。locked=true 的便签不可修改或删除。" +
            "其他新增与编辑由用户在轻量确认条确认后生效，切勿提前声称已保存或已修改。讨论安排时可按需用 show_note_board 展开侧栏，便签操作已自动展开时不用重复调用。"

    internal const val IMMERSIVE_POLICY_CAUTION =
        "当前对话处于沉浸式角色扮演模式：调用 propose_add_note / propose_edit_note / delete_note 处理便签的写入与更新时请保持谨慎，仔细区分虚构剧情中的角色安排与用户现实生活中的真实计划、待办或截止事项，避免将纯剧情情节误写入用户的现实便签板；若用户表达了现实中的真实安排或明确要求记录，仍可正常使用便签工具。"

    private val READ_NOTES_DEFINITION = ToolDto(
        function = buildJsonObject {
            put("name", READ_NOTES)
            put("description", "读取当前便签板中的活跃或已完成便签，支持按关键词筛选；不会返回回收站中的已删除条目。")
            put(
                "parameters",
                buildJsonObject {
                    put("type", "object")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "include_done",
                                buildJsonObject {
                                    put("type", "boolean")
                                    put("description", "可选：是否包含已完成便签，默认 false（仅返回进行中便签）。")
                                },
                            )
                            put(
                                "query",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "可选：按便签正文关键词子串筛选（最多 200 字）；省略则返回全部匹配状态条目。")
                                },
                            )
                        },
                    )
                    put("additionalProperties", false)
                },
            )
        },
    )

    private val PROPOSE_ADD_NOTE_DEFINITION = ToolDto(
        function = buildJsonObject {
            put("name", PROPOSE_ADD_NOTE)
            put(
                "description",
                "结合对话主动建议新增便签，隐含的安排或尚未定下日期的事项也可以提议。用户在轻量确认条确认后才保存。已有事项请用 propose_edit_note 更新。",
            )
            put(
                "parameters",
                buildJsonObject {
                    put("type", "object")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "content",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "用 1–300 字简要写下要记的事，通常是大约半年以内的安排。")
                                },
                            )
                            put(
                                "due_at",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "可选。结合当前本地时间换算截止日期（YYYY-MM-DD）或具体时刻（YYYY-MM-DD HH:mm），用于到期弹窗提醒。日期未定时省略。")
                                },
                            )
                            put(
                                "reason",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "可选：简短说明为何建议新增该便签（不超过 120 字）。")
                                },
                            )
                        },
                    )
                    put("required", buildJsonArray { add(JsonPrimitive("content")) })
                    put("additionalProperties", false)
                },
            )
        },
    )

    private val PROPOSE_EDIT_NOTE_DEFINITION = ToolDto(
        function = buildJsonObject {
            put("name", PROPOSE_EDIT_NOTE)
            put(
                "description",
                "从上下文判断已有安排改期或有调整时，可主动建议修改，用户确认后生效。单独改为 DONE 会立即划去并展开便签板，无需确认。锁定便签不可修改。",
            )
            put(
                "parameters",
                buildJsonObject {
                    put("type", "object")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "note_id",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "要修改的便签编号（UUID 或 N 开头简短引用编号，如 N1）。")
                                },
                            )
                            put(
                                "content",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "可选：修改后的完整便签正文（1–300 字）；省略则保留原内容。")
                                },
                            )
                            put(
                                "status",
                                buildJsonObject {
                                    put("type", "string")
                                    put("enum", buildJsonArray { add(JsonPrimitive("ACTIVE")); add(JsonPrimitive("DONE")) })
                                    put("description", "可选：修改状态为 ACTIVE（进行中）或 DONE（已完成）。")
                                },
                            )
                            put(
                                "due_at",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "可选。结合当前本地时间换算新日期（YYYY-MM-DD）或具体时刻（YYYY-MM-DD HH:mm），用于更新到期弹窗提醒。省略保留原时间，空串清除原时间。")
                                },
                            )
                            put(
                                "clear_due_at",
                                buildJsonObject {
                                    put("type", "boolean")
                                    put("description", "可选：传 true 清除截止时间；不能与非空 due_at 同时传入。")
                                },
                            )
                            put(
                                "reason",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "可选：简短说明修改原因（不超过 120 字）。")
                                },
                            )
                        },
                    )
                    put("required", buildJsonArray { add(JsonPrimitive("note_id")) })
                    put("additionalProperties", false)
                },
            )
        },
    )

    private val DELETE_NOTE_DEFINITION = ToolDto(
        function = buildJsonObject {
            put("name", DELETE_NOTE)
            put("description", "将指定便签直接移入回收站（附带 8 秒限时撤回与 14 天回收站恢复），无需确认，自动展开侧栏。锁定便签不可删除。")
            put(
                "parameters",
                buildJsonObject {
                    put("type", "object")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "note_id",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "要删除的便签编号（UUID 或 N 开头简短引用编号，如 N1）。")
                                },
                            )
                            put(
                                "reason",
                                buildJsonObject {
                                    put("type", "string")
                                    put("description", "可选：简短说明删除原因（不超过 120 字）。")
                                },
                            )
                        },
                    )
                    put("required", buildJsonArray { add(JsonPrimitive("note_id")) })
                    put("additionalProperties", false)
                },
            )
        },
    )

    private val SHOW_NOTE_BOARD_DEFINITION = ToolDto(
        function = buildJsonObject {
            put("name", SHOW_NOTE_BOARD)
            put("description", "结合对话判断展示便签是否有帮助，可主动展开侧边便签板供用户查看。此操作不会修改便签。")
            put(
                "parameters",
                buildJsonObject {
                    put("type", "object")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "filter",
                                buildJsonObject {
                                    put("type", "string")
                                    put(
                                        "enum",
                                        buildJsonArray {
                                            add(JsonPrimitive("active"))
                                            add(JsonPrimitive("upcoming"))
                                            add(JsonPrimitive("all"))
                                        },
                                    )
                                    put("description", "可选：侧边便签板默认筛选视角（active 进行中 / upcoming 近期截止 / all 全部未删除），默认 active。")
                                },
                            )
                        },
                    )
                    put("additionalProperties", false)
                },
            )
        },
    )

    /** 字节级恒定的 5 个便签工具声明列表，供 OpenAI 与 Anthropic 双协议直接使用。 */
    val DEFINITIONS: List<ToolDto> = listOf(
        READ_NOTES_DEFINITION,
        PROPOSE_ADD_NOTE_DEFINITION,
        PROPOSE_EDIT_NOTE_DEFINITION,
        DELETE_NOTE_DEFINITION,
        SHOW_NOTE_BOARD_DEFINITION,
    )

    fun result(status: String, reason: String): String =
        buildJsonObject {
            put("status", status)
            put("reason", reason)
        }.toString()
}
