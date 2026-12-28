package com.simplechat.app.ui.common

import androidx.compose.ui.graphics.vector.ImageVector

internal object NavigationIcons {
    // ══════════════════════════════════════════════════════
    //  自定义图标
    // ══════════════════════════════════════════════════════

    /** 抽屉按钮：两条横线，对齐 DeepSeek 客户端。 */
    val Menu: ImageVector by lazy {
        vector("Menu") {
            stroke {
                moveTo(3f, 7f)
                horizontalLineTo(21f)
                moveTo(3f, 15f)
                horizontalLineTo(21f)
            }
        }
    }

    /** 品牌标识：极简对话气泡。 */
    val Bubble: ImageVector by lazy {
        vector("Bubble") {
            solid {
                moveTo(8f, 3f)
                horizontalLineTo(16f)
                arcToRelative(5f, 5f, 0f, false, true, 5f, 5f)
                verticalLineTo(13f)
                arcToRelative(5f, 5f, 0f, false, true, -5f, 5f)
                horizontalLineTo(12f)
                lineTo(7f, 22f)
                verticalLineTo(18f)
                horizontalLineTo(8f)
                arcToRelative(5f, 5f, 0f, false, true, -5f, -5f)
                verticalLineTo(8f)
                arcToRelative(5f, 5f, 0f, false, true, 5f, -5f)
                close()
            }
        }
    }

    /**
     * 停止生成：实心圆角方块。
     *
     * 圆角取 3.5 / 边长 12 ≈ 29% —— 先前是 1.5 / 10 = 15%，
     * 在 15dp 下几乎就是个直角方块，和周围一圈圆角/胶囊对不上。
     * 边长也从 10 加到 12：这个图标本来就该比箭头略大，才压得住实心底。
     */
    val Stop: ImageVector by lazy {
        vector("Stop") {
            solid {
                moveTo(9.5f, 6f)
                horizontalLineTo(14.5f)
                arcToRelative(3.5f, 3.5f, 0f, false, true, 3.5f, 3.5f)
                verticalLineTo(14.5f)
                arcToRelative(3.5f, 3.5f, 0f, false, true, -3.5f, 3.5f)
                horizontalLineTo(9.5f)
                arcToRelative(3.5f, 3.5f, 0f, false, true, -3.5f, -3.5f)
                verticalLineTo(9.5f)
                arcToRelative(3.5f, 3.5f, 0f, false, true, 3.5f, -3.5f)
                close()
            }
        }
    }

    // ══════════════════════════════════════════════════════
    //  底部标签栏（design/muse-chat-demo 的 tabs）
    // ══════════════════════════════════════════════════════

    /** 聊天：方角对话框。 */
    val TabChat: ImageVector by lazy {
        vector("TabChat") { svgStroke("M21 14.5a2 2 0 0 1-2 2H8l-4.5 4V5a2 2 0 0 1 2-2H19a2 2 0 0 1 2 2z") }
    }

    /** 记忆：灯泡。 */
    val TabMemory: ImageVector by lazy {
        vector("TabMemory") {
            svgStroke("M9 18h6M10 21.5h4M12 2.5a6.8 6.8 0 0 0-4 12.3c.6.5 1 1.3 1 2.2h6c0-.9.4-1.7 1-2.2a6.8 6.8 0 0 0-4-12.3z")
        }
    }

    /** 每日事宜打卡：带勾选标记的日历卡片（Lucide: calendar-check）。 */
    val TabMedication: ImageVector by lazy {
        vector("TabMedication") {
            svgStroke("M8 2 V6 M16 2 V6")
            svgStroke("M5 4 H19 A2 2 0 0 1 21 6 V20 A2 2 0 0 1 19 22 H5 A2 2 0 0 1 3 20 V6 A2 2 0 0 1 5 4 Z")
            svgStroke("M3 10 H21")
            svgStroke("M9 16 L11 18 L15 14")
        }
    }

    /** 生图：相框。 */
    val TabImage: ImageVector by lazy {
        vector("TabImage") {
            svgStroke("M6 3h12a3 3 0 0 1 3 3v12a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V6a3 3 0 0 1 3-3z")
            svgStroke("M10.1 8.5a1.6 1.6 0 1 1-3.2 0a1.6 1.6 0 1 1 3.2 0z")
            svgStroke("M21 15l-5-5L5 21")
        }
    }

    /** 更多：四宫格。 */
    val TabMore: ImageVector by lazy {
        vector("TabMore") {
            for ((x, y) in listOf(3.5f to 3.5f, 13.5f to 3.5f, 3.5f to 13.5f, 13.5f to 13.5f)) {
                svgStroke("M${x + 2} ${y}h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2h-3a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2z")
            }
        }
    }

    // ══════════════════════════════════════════════════════
    //  导航与顶栏
    // ══════════════════════════════════════════════════════

    /** 历史对话（Lucide: panel-left） */
    val PanelLeft: ImageVector by lazy {
        vector("PanelLeft") {
            stroke {
                moveTo(9f, 3f)
                verticalLineToRelative(18f)
                moveTo(5f, 3f)
                horizontalLineTo(19f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(19f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(5f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(5f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                close()
            }
        }
    }

    /** 加号（Lucide: plus），用于输入区的更多功能圆键。 */
    val Add: ImageVector by lazy {
        vector("Add") {
            stroke {
                moveTo(12f, 5f)
                verticalLineTo(19f)
                moveTo(5f, 12f)
                horizontalLineTo(19f)
            }
        }
    }

    /** 圆圈加号（Lucide: circle-plus）。 */
    val PlusCircle: ImageVector by lazy {
        vector("PlusCircle") {
            stroke {
                moveTo(8f, 12f)
                horizontalLineToRelative(8f)
                moveTo(12f, 8f)
                verticalLineToRelative(8f)
                moveTo(2f, 12f)
                arcToRelative(10f, 10f, 0f, true, true, 20f, 0f)
                arcToRelative(10f, 10f, 0f, true, true, -20f, 0f)
                close()
            }
        }
    }

    /** 静音（Lucide: bell-off） */
    val BellOff: ImageVector by lazy {
        vector("BellOff") {
            stroke {
                moveTo(10.268f, 21f)
                arcToRelative(2f, 2f, 0f, false, false, 3.464f, 0f)
                moveTo(17f, 17f)
                horizontalLineTo(4f)
                arcToRelative(1f, 1f, 0f, false, true, -0.74f, -1.673f)
                curveTo(4.59f, 13.956f, 6f, 12.499f, 6f, 8f)
                arcToRelative(6f, 6f, 0f, false, true, 0.258f, -1.742f)
                moveTo(2f, 2f)
                lineToRelative(20f, 20f)
                moveTo(8.668f, 3.01f)
                arcTo(6f, 6f, 0f, false, true, 18f, 8f)
                curveToRelative(0f, 2.687f, 0.77f, 4.653f, 1.707f, 6.05f)
            }
        }
    }

    /** 每日事宜打卡（Lucide: calendar-check，保留符号名以兼容既有调用方）。 */
    val Pill: ImageVector by lazy {
        vector("Pill") {
            stroke {
                moveTo(8f, 2f)
                verticalLineTo(6f)
                moveTo(16f, 2f)
                verticalLineTo(6f)
                roundRect(3f, 4f, 18f, 18f, 2f)
                moveTo(3f, 10f)
                horizontalLineTo(21f)
                moveTo(9f, 16f)
                lineTo(11f, 18f)
                lineTo(15f, 14f)
            }
        }
    }

    // ══════════════════════════════════════════════════════
    //  通用
    // ══════════════════════════════════════════════════════

    /** 关闭（Lucide: x） */
    val Close: ImageVector by lazy {
        vector("Close") {
            stroke {
                moveTo(18f, 6f)
                lineTo(6f, 18f)
                moveTo(6f, 6f)
                lineToRelative(12f, 12f)
            }
        }
    }

    /** 对勾（Lucide: check） */
    val Check: ImageVector by lazy {
        vector("Check") {
            stroke {
                moveTo(20f, 6f)
                lineTo(9f, 17f)
                lineToRelative(-5f, -5f)
            }
        }
    }

    /** 搜索（Lucide: search） */
    val Search: ImageVector by lazy {
        vector("Search") {
            stroke {
                moveTo(21f, 21f)
                lineToRelative(-4.34f, -4.34f)
                moveTo(3f, 11f)
                arcToRelative(8f, 8f, 0f, true, true, 16f, 0f)
                arcToRelative(8f, 8f, 0f, true, true, -16f, 0f)
                close()
            }
        }
    }

    /** 更多（Lucide: ellipsis） */
    val More: ImageVector by lazy {
        vector("More") {
            stroke {
                moveTo(11f, 12f)
                arcToRelative(1f, 1f, 0f, true, true, 2f, 0f)
                arcToRelative(1f, 1f, 0f, true, true, -2f, 0f)
                close()
                moveTo(18f, 12f)
                arcToRelative(1f, 1f, 0f, true, true, 2f, 0f)
                arcToRelative(1f, 1f, 0f, true, true, -2f, 0f)
                close()
                moveTo(4f, 12f)
                arcToRelative(1f, 1f, 0f, true, true, 2f, 0f)
                arcToRelative(1f, 1f, 0f, true, true, -2f, 0f)
                close()
            }
        }
    }

    /** 设置（Lucide: settings） */
    val Settings: ImageVector by lazy {
        vector("Settings") {
            stroke {
                moveTo(9.671f, 4.136f)
                arcToRelative(2.34f, 2.34f, 0f, false, true, 4.659f, 0f)
                arcToRelative(2.34f, 2.34f, 0f, false, false, 3.319f, 1.915f)
                arcToRelative(2.34f, 2.34f, 0f, false, true, 2.33f, 4.033f)
                arcToRelative(2.34f, 2.34f, 0f, false, false, 0f, 3.831f)
                arcToRelative(2.34f, 2.34f, 0f, false, true, -2.33f, 4.033f)
                arcToRelative(2.34f, 2.34f, 0f, false, false, -3.319f, 1.915f)
                arcToRelative(2.34f, 2.34f, 0f, false, true, -4.659f, 0f)
                arcToRelative(2.34f, 2.34f, 0f, false, false, -3.32f, -1.915f)
                arcToRelative(2.34f, 2.34f, 0f, false, true, -2.33f, -4.033f)
                arcToRelative(2.34f, 2.34f, 0f, false, false, 0f, -3.831f)
                arcTo(2.34f, 2.34f, 0f, false, true, 6.35f, 6.051f)
                arcToRelative(2.34f, 2.34f, 0f, false, false, 3.319f, -1.915f)
                moveTo(9f, 12f)
                arcToRelative(3f, 3f, 0f, true, true, 6f, 0f)
                arcToRelative(3f, 3f, 0f, true, true, -6f, 0f)
                close()
            }
        }
    }

    // ══════════════════════════════════════════════════════
    //  展开 / 折叠 / 导航方向
    // ══════════════════════════════════════════════════════

    /** 展开（Lucide: chevron-down） */
    val ChevronDown: ImageVector by lazy {
        vector("ChevronDown") {
            stroke {
                moveTo(6f, 9f)
                lineToRelative(6f, 6f)
                lineToRelative(6f, -6f)
            }
        }
    }

    /** 折叠（Lucide: chevron-up） */
    val ChevronUp: ImageVector by lazy {
        vector("ChevronUp") {
            stroke {
                moveTo(18f, 15f)
                lineToRelative(-6f, -6f)
                lineToRelative(-6f, 6f)
            }
        }
    }

    /** 上一个（Lucide: chevron-left） */
    val ChevronLeft: ImageVector by lazy {
        vector("ChevronLeft") {
            stroke {
                moveTo(15f, 18f)
                lineToRelative(-6f, -6f)
                lineToRelative(6f, -6f)
            }
        }
    }

    /** 下一个（Lucide: chevron-right） */
    val ChevronRight: ImageVector by lazy {
        vector("ChevronRight") {
            stroke {
                moveTo(9f, 18f)
                lineToRelative(6f, -6f)
                lineToRelative(-6f, -6f)
            }
        }
    }

    /** 发送（Lucide: arrow-up） */
    val ArrowUp: ImageVector by lazy {
        vector("ArrowUp") {
            stroke {
                moveTo(5f, 12f)
                lineToRelative(7f, -7f)
                lineToRelative(7f, 7f)
                moveTo(12f, 19f)
                verticalLineTo(5f)
            }
        }
    }

    /** 外部链接（Lucide: external-link）—— 来源卡片右上角「会跳出 App」的提示 */
    val ExternalLink: ImageVector by lazy {
        vector("ExternalLink") {
            stroke {
                moveTo(15f, 3f)
                horizontalLineToRelative(6f)
                verticalLineToRelative(6f)
                moveTo(10f, 14f)
                lineTo(21f, 3f)
                moveTo(18f, 13f)
                verticalLineToRelative(6f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(5f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(8f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                horizontalLineToRelative(6f)
            }
        }
    }

    /** 回到底部（Lucide: arrow-down） */
    val ArrowDown: ImageVector by lazy {
        vector("ArrowDown") {
            stroke {
                moveTo(12f, 5f)
                verticalLineToRelative(14f)
                moveTo(19f, 12f)
                lineToRelative(-7f, 7f)
                lineToRelative(-7f, -7f)
            }
        }
    }

    /** 排序（Lucide: arrow-up-down） */
    val Sort: ImageVector by lazy {
        vector("Sort") {
            stroke {
                moveTo(21f, 16f)
                lineToRelative(-4f, 4f)
                lineToRelative(-4f, -4f)
                moveTo(17f, 20f)
                verticalLineTo(4f)
                moveTo(3f, 8f)
                lineToRelative(4f, -4f)
                lineToRelative(4f, 4f)
                moveTo(7f, 4f)
                verticalLineToRelative(16f)
            }
        }
    }
}
