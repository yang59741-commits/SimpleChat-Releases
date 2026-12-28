package com.simplechat.app.settings.assistant

import com.simplechat.app.net.ToolDto
import com.simplechat.app.settings.catalog.AppSettingRoute
import com.simplechat.app.settings.catalog.SettingCategory
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal class SettingsToolDefinitions(privacy: Boolean) {
    val categories = SettingCategory.entries.filterNot { privacy && it == SettingCategory.MEDICATION_REWARD }
    val routes = AppSettingRoute.entries.filterNot { privacy && it == AppSettingRoute.TAB_MEDICATION }
    private val CATEGORY_ENUM = JsonArray(categories.map { JsonPrimitive(it.id) })
    private val ROUTE_ENUM = JsonArray(routes.map { JsonPrimitive(it.wireName) })

    private val LIST_CATEGORIES_TOOL = ToolDto(
        function = buildJsonObject {
            put("name", SettingsToolSession.TOOL_LIST_CATEGORIES)
            put("description", "列出 Fu chat 全部顶层设置分类、项数与默认页面路由，用于快速定位设置域。")
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {}
                put("additionalProperties", false)
            }
        },
    )

    private val SEARCH_HELP_TOOL = ToolDto(
        function = buildJsonObject {
            put("name", SettingsToolSession.TOOL_SEARCH_HELP)
            put("description", "按关键词检索设置项元数据（含作用域、风险级别、合法取值约束、耦合说明与当前脱敏值）。")
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("query") {
                        put("type", "string")
                        put("description", "简短检索关键词（如「温度」「联网」「压缩」「记忆」「字号」「MCP」）")
                    }
                    putJsonObject("category") {
                        put("type", "string")
                        put("enum", CATEGORY_ENUM)
                        put("description", "可选：限定在某个顶层分类内检索")
                    }
                    putJsonObject("limit") {
                        put("type", "integer")
                        put("description", "可选：最多返回条数（1–10，默认 6）")
                    }
                }
                put("required", JsonArray(listOf(JsonPrimitive("query"))))
                put("additionalProperties", false)
            }
        },
    )

    private val GET_STATE_TOOL = ToolDto(
        function = buildJsonObject {
            put("name", SettingsToolSession.TOOL_GET_STATE)
            put("description", "读取指定设置项或分类的实时脱敏状态（含全局值、单会话覆盖与生效原因），可选附带脱敏健康诊断。")
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("keys") {
                        put("type", "array")
                        put("description", "可选：要读取的 setting key 列表（最多 15 项）")
                        putJsonObject("items") { put("type", "string") }
                    }
                    putJsonObject("categories") {
                        put("type", "array")
                        put("description", "可选：按分类批量读取状态（最多 3 个分类）")
                        putJsonObject("items") {
                            put("type", "string")
                            put("enum", CATEGORY_ENUM)
                        }
                    }
                    putJsonObject("include_diagnostics") {
                        put("type", "boolean")
                        put("description", "可选：为 true 时返回脱敏连通性/密钥池/上下文/MCP/记忆诊断与健康体检")
                    }
                }
                put("additionalProperties", false)
            }
        },
    )

    private val PROPOSE_CHANGES_TOOL = ToolDto(
        function = buildJsonObject {
            put("name", SettingsToolSession.TOOL_PROPOSE_CHANGES)
            put("description", "提交待用户二次确认的设置修改提案（绝不直接生效，L3 高危项会被自动拦截）；用户点确认后才会落盘并支持一键撤销。")
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("summary") {
                        put("type", "string")
                        put("description", "本次提案的一句话中文标题（如「开启联网并切换省钱日常模式」）")
                    }
                    putJsonObject("changes") {
                        put("type", "array")
                        put("description", "1 到 8 项要建议修改的设置")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("key") {
                                    put("type", "string")
                                    put("description", "由 settings_search_help / settings_get_state 确认存在的 setting key")
                                }
                                putJsonObject("value") {
                                    put("type", "string")
                                    put("description", "目标新值字符串（布尔传 \"true\"/\"false\"，数值传字符串如 \"0.7\"，枚举传允许值）")
                                }
                                putJsonObject("scope") {
                                    put("type", "string")
                                    put("enum", JsonArray(listOf(JsonPrimitive("global"), JsonPrimitive("conversation"))))
                                    put("description", "可选：修改作用域（global 全局 / conversation 仅当前会话）")
                                }
                                putJsonObject("reason") {
                                    put("type", "string")
                                    put("description", "简短说明为什么建议改这一项")
                                }
                            }
                            put("required", JsonArray(listOf("key", "value", "reason").map(::JsonPrimitive)))
                            put("additionalProperties", false)
                        }
                    }
                }
                put("required", JsonArray(listOf("summary", "changes").map(::JsonPrimitive)))
                put("additionalProperties", false)
            }
        },
    )

    private val NAVIGATE_TOOL = ToolDto(
        function = buildJsonObject {
            put("name", SettingsToolSession.TOOL_NAVIGATE)
            put("description", "在回复下方附加可点击的设置页直达胶囊按钮（适合 L3 密钥/网关、外观色板、音色试听、导入导出等需人工操作的页面）。")
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("route") {
                        put("type", "string")
                        put("enum", ROUTE_ENUM)
                        put("description", "目标页面强校验路由标识")
                    }
                    putJsonObject("highlight_key") {
                        put("type", "string")
                        put("description", "可选：希望高亮关注的 setting key")
                    }
                    putJsonObject("label") {
                        put("type", "string")
                        put("description", "可选：按钮展示文案（如「配置 API 密钥池」）")
                    }
                }
                put("required", JsonArray(listOf(JsonPrimitive("route"))))
                put("additionalProperties", false)
            }
        },
    )

    val definitions: List<ToolDto> = listOf(
        LIST_CATEGORIES_TOOL,
        SEARCH_HELP_TOOL,
        GET_STATE_TOOL,
        PROPOSE_CHANGES_TOOL,
        NAVIGATE_TOOL,
    )
}
