package com.simplechat.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 图标集。
 *
 * 绝大多数图标取自 **Lucide**（https://lucide.dev，ISC License）的官方 SVG 几何，
 * 在构建期转写为 Compose `ImageVector` 源码 —— 因此**没有任何运行时依赖**，
 * 也不受 `material-icons-extended` 的体积与构建耗时问题影响
 * （Google 已明确不推荐该库）。
 *
 * 三个自定义图标例外：[Menu]（对齐 DeepSeek 的双横线）、[Bubble]（品牌标识）、
 * [Stop]（实心圆角方块，停止生成）。
 *
 * 统一约定：24×24 viewport，黑色描边/填充，由 `Icon(tint = ...)` 着色。
 * 几何按 Lucide 原样写；构建时统一过一遍 [crayonized]：线条抖成蜡笔、线宽略加粗（V3 蜡笔手账）。
 */
object AppIcons {

    private fun vector(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build().crayonized()

    /** 直接用 SVG 的 `d` 写描边路径 —— 从 design/ 的 demo 搬图标时不必手转成 builder 调用。 */
    private fun ImageVector.Builder.svgStroke(d: String, width: Float = 2f) {
        addPath(
            pathData = addPathNodes(d),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }

    /** 实心路径。 */
    private fun ImageVector.Builder.solid(block: PathBuilder.() -> Unit) {
        path(fill = SolidColor(Color.Black), pathBuilder = block)
    }

    /** 描边路径（Lucide 风格）。 */
    private fun ImageVector.Builder.stroke(
        width: Float = 2f,
        block: PathBuilder.() -> Unit,
    ) {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }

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

    // ══════════════════════════════════════════════════════
    //  消息操作
    // ══════════════════════════════════════════════════════

    /** 复制（Lucide: copy） */
    val Copy: ImageVector by lazy {
        vector("Copy") {
            stroke {
                moveTo(4f, 16f)
                curveToRelative(-1.1f, 0f, -2f, -0.9f, -2f, -2f)
                verticalLineTo(4f)
                curveToRelative(0f, -1.1f, 0.9f, -2f, 2f, -2f)
                horizontalLineToRelative(10f)
                curveToRelative(1.1f, 0f, 2f, 0.9f, 2f, 2f)
                moveTo(10f, 8f)
                horizontalLineTo(20f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(20f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(10f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(10f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                close()
            }
        }
    }

    /** 重新生成（Lucide: refresh-cw） */
    val Refresh: ImageVector by lazy {
        vector("Refresh") {
            stroke {
                moveTo(3f, 12f)
                arcToRelative(9f, 9f, 0f, false, true, 9f, -9f)
                arcToRelative(9.75f, 9.75f, 0f, false, true, 6.74f, 2.74f)
                lineTo(21f, 8f)
                moveTo(21f, 3f)
                verticalLineToRelative(5f)
                horizontalLineToRelative(-5f)
                moveTo(21f, 12f)
                arcToRelative(9f, 9f, 0f, false, true, -9f, 9f)
                arcToRelative(9.75f, 9.75f, 0f, false, true, -6.74f, -2.74f)
                lineTo(3f, 16f)
                moveTo(8f, 16f)
                horizontalLineTo(3f)
                verticalLineToRelative(5f)
            }
        }
    }

    /** 编辑（Lucide: pencil） */
    val Edit: ImageVector by lazy {
        vector("Edit") {
            stroke {
                moveTo(21.174f, 6.812f)
                arcToRelative(1f, 1f, 0f, false, false, -3.986f, -3.987f)
                lineTo(3.842f, 16.174f)
                arcToRelative(2f, 2f, 0f, false, false, -0.5f, 0.83f)
                lineToRelative(-1.321f, 4.352f)
                arcToRelative(0.5f, 0.5f, 0f, false, false, 0.623f, 0.622f)
                lineToRelative(4.353f, -1.32f)
                arcToRelative(2f, 2f, 0f, false, false, 0.83f, -0.497f)
                close()
                moveTo(15f, 5f)
                lineToRelative(4f, 4f)
            }
        }
    }

    /** 删除（Lucide: trash） */
    val Trash: ImageVector by lazy {
        vector("Trash") {
            stroke {
                moveTo(10f, 11f)
                verticalLineToRelative(6f)
                moveTo(14f, 11f)
                verticalLineToRelative(6f)
                moveTo(19f, 6f)
                verticalLineToRelative(14f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(7f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(6f)
                moveTo(3f, 6f)
                horizontalLineToRelative(18f)
                moveTo(8f, 6f)
                verticalLineTo(4f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                horizontalLineToRelative(4f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineToRelative(2f)
            }
        }
    }

    /** 置顶（Lucide: pin） */
    val Pin: ImageVector by lazy {
        vector("Pin") {
            stroke {
                moveTo(12f, 17f)
                verticalLineToRelative(5f)
                moveTo(9f, 10.76f)
                arcToRelative(2f, 2f, 0f, false, true, -1.11f, 1.79f)
                lineToRelative(-1.78f, 0.9f)
                arcTo(2f, 2f, 0f, false, false, 5f, 15.24f)
                verticalLineTo(16f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, 1f)
                horizontalLineToRelative(12f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, -1f)
                verticalLineToRelative(-0.76f)
                arcToRelative(2f, 2f, 0f, false, false, -1.11f, -1.79f)
                lineToRelative(-1.78f, -0.9f)
                arcTo(2f, 2f, 0f, false, true, 15f, 10.76f)
                verticalLineTo(7f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                arcToRelative(2f, 2f, 0f, false, false, 0f, -4f)
                horizontalLineTo(8f)
                arcToRelative(2f, 2f, 0f, false, false, 0f, 4f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                close()
            }
        }
    }

    /** 取消置顶（Lucide: pin-off） */
    val PinOff: ImageVector by lazy {
        vector("PinOff") {
            stroke {
                moveTo(12f, 17f)
                verticalLineToRelative(5f)
                moveTo(15f, 9.34f)
                verticalLineTo(7f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                arcToRelative(2f, 2f, 0f, false, false, 0f, -4f)
                horizontalLineTo(7.89f)
                moveTo(2f, 2f)
                lineToRelative(20f, 20f)
                moveTo(9f, 9f)
                verticalLineToRelative(1.76f)
                arcToRelative(2f, 2f, 0f, false, true, -1.11f, 1.79f)
                lineToRelative(-1.78f, 0.9f)
                arcTo(2f, 2f, 0f, false, false, 5f, 15.24f)
                verticalLineTo(16f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, 1f)
                horizontalLineToRelative(11f)
            }
        }
    }

    /** 多选（Lucide: list-checks） */
    val ListChecks: ImageVector by lazy {
        vector("ListChecks") {
            stroke {
                moveTo(13f, 5f)
                horizontalLineToRelative(8f)
                moveTo(13f, 12f)
                horizontalLineToRelative(8f)
                moveTo(13f, 19f)
                horizontalLineToRelative(8f)
                moveTo(3f, 17f)
                lineToRelative(2f, 2f)
                lineToRelative(4f, -4f)
                moveTo(3f, 7f)
                lineToRelative(2f, 2f)
                lineToRelative(4f, -4f)
            }
        }
    }

    /** 不参与上下文（Lucide: eye-off） */
    val EyeOff: ImageVector by lazy {
        vector("EyeOff") {
            stroke {
                moveTo(10.733f, 5.076f)
                arcToRelative(10.744f, 10.744f, 0f, false, true, 11.205f, 6.575f)
                arcToRelative(1f, 1f, 0f, false, true, 0f, 0.696f)
                arcToRelative(10.747f, 10.747f, 0f, false, true, -1.444f, 2.49f)
                moveTo(14.084f, 14.158f)
                arcToRelative(3f, 3f, 0f, false, true, -4.242f, -4.242f)
                moveTo(17.479f, 17.499f)
                arcToRelative(10.75f, 10.75f, 0f, false, true, -15.417f, -5.151f)
                arcToRelative(1f, 1f, 0f, false, true, 0f, -0.696f)
                arcToRelative(10.75f, 10.75f, 0f, false, true, 4.446f, -5.143f)
                moveTo(2f, 2f)
                lineToRelative(20f, 20f)
            }
        }
    }

    // ══════════════════════════════════════════════════════
    //  输入区
    // ══════════════════════════════════════════════════════

    val Cake: ImageVector by lazy {
        vector("Cake") {
            svgStroke("M3 20 H21 M4 20 V12 Q4 10 6 10 H18 Q20 10 20 12 V20")
            svgStroke("M4 14 Q6 17 8 14 Q10 17 12 14 Q14 17 16 14 Q18 17 20 14")
            svgStroke("M8 10 V7 M12 10 V6 M16 10 V7 M8 4 V3.5 M12 3 V2.5 M16 4 V3.5")
        }
    }

    /** 小黑板 + 粉笔：用于时间胶囊周刊整理/装订按钮。 */
    val Chalkboard: ImageVector by lazy {
        vector("Chalkboard") {
            svgStroke("M14 4.5 H5 A2 2 0 0 0 3 6.5 V15.5 H21 V10.5")
            svgStroke("M2 15.5 H22")
            svgStroke("M8 15.5 L6.2 20.5")
            svgStroke("M16 15.5 L17.8 20.5")
            svgStroke("M6.5 9.5 H10.5")
            svgStroke("M6.5 12.5 H9.5")
            svgStroke("M13.0 10.6 L18.8 4.8 L20.4 6.4 L14.6 12.2 Z")
        }
    }

    /** 一张纸 + 一支笔：用于记忆整理、划词提问等文字整理入口。 */
    val NotePen: ImageVector by lazy {
        vector("NotePen") {
            svgStroke("M14 3 H6 A2 2 0 0 0 4 5 V19 A2 2 0 0 0 6 21 H16 A2 2 0 0 0 18 19 V14.5")
            svgStroke("M7.5 8.5 H12.5")
            svgStroke("M7.5 12.5 H10.5")
            svgStroke("M7.5 16.5 H13")
            svgStroke("M18.4 4.1 A1.7 1.7 0 0 1 20.8 6.5 L14.2 13.1 L11.2 13.9 L12.0 10.9 Z")
        }
    }

    /** 极简折角便签（与通知/灵动岛 `ic_stat_sticky_note` 同源几何）。 */
    val StickyNote: ImageVector by lazy {
        vector("StickyNote") {
            svgStroke("M15 21 H5 A2 2 0 0 1 3 19 V5 A2 2 0 0 1 5 3 H19 A2 2 0 0 1 21 5 V15 Z")
            svgStroke("M15 21 V17 A2 2 0 0 1 17 15 H21")
            svgStroke("M7.5 9 H16.5")
            svgStroke("M7.5 13.5 H13")
        }
    }

    /** 折角贴纸：用于做贴纸/贴纸收藏。 */
    val Sticker: ImageVector by lazy {
        vector("Sticker") {
            svgStroke("M15 21 H5 A2 2 0 0 1 3 19 V5 A2 2 0 0 1 5 3 H19 A2 2 0 0 1 21 5 V15 Z")
            svgStroke("M15 21 V17 A2 2 0 0 1 17 15 H21")
            svgStroke("M9 10 H9.01")
            svgStroke("M15 10 H15.01")
            svgStroke("M9.5 13.8 C10.3 14.9 12.2 15.1 13.3 14.2")
        }
    }

    /** 手账本：用于图片收进手账菜单。 */
    val JournalBook: ImageVector by lazy {
        vector("JournalBook") {
            svgStroke("M5 3 H18 A2 2 0 0 1 20 5 V19 A2 2 0 0 1 18 21 H5 A1 1 0 0 1 4 20 V4 A1 1 0 0 1 5 3 Z")
            svgStroke("M8 3 V21")
            svgStroke("M13 3 V10 L15 8.5 L17 10 V3")
        }
    }

    /** 画笔 + 油墨板：用于生图确认与奖励图绘制。 */
    val Brush: ImageVector by lazy {
        vector("Brush") {
            svgStroke("M13.0 5.8 A7.6 7.6 0 1 0 12.2 20.4 C13.6 20.2 14.1 19.0 13.6 17.9 C13.1 16.8 14.0 15.8 15.3 15.8 H16.7 A2.0 2.0 0 0 0 18.6 13.6")
            svgStroke("M7.6 9.6 H7.61")
            svgStroke("M6.0 13.2 H6.01")
            svgStroke("M8.0 17.2 H8.01")
            svgStroke("M19.8 3.2 A1.45 1.45 0 0 1 21.85 5.25 L15.2 11.9 L13.15 9.85 Z")
            svgStroke("M13.15 9.85 C11.8 10.3 11.1 11.4 10.9 12.8 C10.7 13.8 10.0 14.4 9.0 14.7 C10.3 15.7 12.4 15.8 13.9 14.7 C14.9 13.9 15.3 12.9 15.2 11.9")
        }
    }

    /** 太阳花边丝带奖章：用于打卡庆祝、连签里程碑与奖励封签。 */
    val Award: ImageVector by lazy {
        vector("Award") {
            svgStroke(
                "M10.12 4.27 A2.05 2.05 0 0 1 13.88 4.27 " +
                    "A2.05 2.05 0 0 1 16.53 6.92 " +
                    "A2.05 2.05 0 0 1 16.53 10.68 " +
                    "A2.05 2.05 0 0 1 13.88 13.33 " +
                    "A2.05 2.05 0 0 1 10.12 13.33 " +
                    "A2.05 2.05 0 0 1 7.47 10.68 " +
                    "A2.05 2.05 0 0 1 7.47 6.92 " +
                    "A2.05 2.05 0 0 1 10.12 4.27 Z",
            )
            svgStroke("M12 11.4 A2.6 2.6 0 1 0 12 6.2 A2.6 2.6 0 1 0 12 11.4 Z")
            svgStroke("M8.8 14.0 L7.2 21.2 L12.0 18.8 L16.8 21.2 L15.2 14.0")
        }
    }

    /** 通知铃铛（Lucide: bell）：用于实时状态通知。 */
    val Bell: ImageVector by lazy {
        vector("Bell") {
            svgStroke("M10.27 21 A2 2 0 0 0 13.73 21")
            svgStroke("M3.26 15.33 A1 1 0 0 0 4 17 H20 A1 1 0 0 0 20.74 15.33 C19.41 13.96 18 12.5 18 8 A6 6 0 0 0 6 8 C6 12.5 4.59 13.96 3.26 15.33 Z")
        }
    }

    /** 云朵 + 空白对话气泡：用于「到点由云端生成问候语」开关。 */
    val CloudChat: ImageVector by lazy {
        vector("CloudChat") {
            // 左后方蓬松三瓣云朵，收口贴合气泡左侧与右上肩，过蜡笔抖动后仍严丝合缝
            svgStroke("M10.0 14.6 H5.9 A3.6 3.6 0 0 1 5.2 7.5 A5.1 5.1 0 0 1 15.0 6.8 A3.9 3.9 0 0 1 20.69 12.07")
            // 右前方空白对话气泡（与底部 TabChat 同一套方圆气泡语言，内部留白）
            svgStroke("M10.0 13.6 A2.0 2.0 0 0 1 12.0 11.6 H19.4 A2.0 2.0 0 0 1 21.4 13.6 V17.2 A2.0 2.0 0 0 1 19.4 19.2 H13.3 L10.0 21.6 Z")
        }
    }

    /** 「快速接入」的闪电。 */
    val Zap: ImageVector by lazy {
        vector("Zap") {
            svgStroke("M14 2 L4 13 H11 L10 22 L20 10 H13 Z")
        }
    }

    /** 双向切换箭头（Lucide: arrow-left-right）：用于换模型重答。 */
    val SwitchArrows: ImageVector by lazy {
        vector("SwitchArrows") {
            svgStroke("M8 4 L4 8 L8 12")
            svgStroke("M4 8 H20")
            svgStroke("M16 12 L20 16 L16 20")
            svgStroke("M20 16 H4")
        }
    }

    /** 打卡进度的手绘火苗。 */
    val Flame: ImageVector by lazy {
        vector("Flame") {
            svgStroke("M10.8 3c1 4.3-4.7 6.8-4.7 11.6a6 6 0 0 0 12 0c0-2.7-1.5-4.6-3.2-6.1.2 2.8-1.3 3.6-1.9 2.8C12 10 15.4 7 10.8 3Z")
        }
    }

    /** Stacked photo cards, following the selected Seedream reference and existing outline style. */
    val StackedImages: ImageVector by lazy {
        vector("StackedImages") {
            stroke {
                moveTo(6f, 6f)
                lineTo(4.5f, 6.5f)
                curveTo(3.5f, 6.8f, 3.1f, 7.6f, 3.4f, 8.6f)
                lineTo(6f, 18.6f)
                moveTo(10f, 4f)
                lineTo(16.8f, 2.1f)
                curveTo(17.8f, 1.8f, 18.6f, 2.3f, 18.9f, 3.3f)
                lineTo(19.1f, 4f)
                moveTo(8f, 4f)
                horizontalLineTo(20f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(20f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(8f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(6f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                close()
                moveTo(9f, 16f)
                lineTo(12f, 12.5f)
                lineTo(14.5f, 15f)
                lineTo(17f, 11.5f)
                lineTo(19f, 16f)
                moveTo(17.8f, 8.8f)
                arcToRelative(1.5f, 1.5f, 0f, true, true, -3f, 0f)
                arcToRelative(1.5f, 1.5f, 0f, true, true, 3f, 0f)
                close()
                moveTo(9f, 18.7f)
                horizontalLineTo(19f)
            }
        }
    }

    /** 添加图片（Lucide: image） */
    val Image: ImageVector by lazy {
        vector("Image") {
            stroke {
                moveTo(21f, 15f)
                lineToRelative(-3.086f, -3.086f)
                arcToRelative(2f, 2f, 0f, false, false, -2.828f, 0f)
                lineTo(6f, 21f)
                moveTo(7f, 9f)
                arcToRelative(2f, 2f, 0f, true, true, 4f, 0f)
                arcToRelative(2f, 2f, 0f, true, true, -4f, 0f)
                close()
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

    /** 全屏看图里的适合屏幕与局部放大。 */
    val ImageZoom: ImageVector by lazy {
        vector("ImageZoom") {
            stroke {
                moveTo(3f, 9f)
                lineTo(3f, 3f)
                lineTo(9f, 3f)
                moveTo(15f, 3f)
                lineTo(21f, 3f)
                lineTo(21f, 9f)
                moveTo(21f, 15f)
                lineTo(21f, 21f)
                lineTo(15f, 21f)
                moveTo(9f, 21f)
                lineTo(3f, 21f)
                lineTo(3f, 15f)
            }
        }
    }

    /** 拍照（Lucide: camera） */
    val Camera: ImageVector by lazy {
        vector("Camera") {
            stroke {
                // 机身 + 顶部取景凸起
                moveTo(14.5f, 4f)
                horizontalLineToRelative(-5f)
                lineTo(7f, 7f)
                horizontalLineTo(4f)
                arcToRelative(2f, 2f, 0f, false, false, -2f, 2f)
                verticalLineToRelative(9f)
                arcToRelative(2f, 2f, 0f, false, false, 2f, 2f)
                horizontalLineToRelative(16f)
                arcToRelative(2f, 2f, 0f, false, false, 2f, -2f)
                verticalLineTo(9f)
                arcToRelative(2f, 2f, 0f, false, false, -2f, -2f)
                horizontalLineToRelative(-3f)
                lineToRelative(-2.5f, -3f)
                close()
                // 镜头。整圆用两段半弧画 —— 与 Circle 那枚同一套写法
                moveTo(15f, 13f)
                arcToRelative(3f, 3f, 0f, true, true, -6f, 0f)
                arcToRelative(3f, 3f, 0f, true, true, 6f, 0f)
                close()
            }
        }
    }

    /** 纯文本文件附件（Lucide: file-text） */
    val FileText: ImageVector by lazy {
        vector("FileText") {
            stroke {
                // 折角纸张
                moveTo(15f, 2f)
                horizontalLineTo(6f)
                arcToRelative(2f, 2f, 0f, false, false, -2f, 2f)
                verticalLineToRelative(16f)
                arcToRelative(2f, 2f, 0f, false, false, 2f, 2f)
                horizontalLineToRelative(12f)
                arcToRelative(2f, 2f, 0f, false, false, 2f, -2f)
                verticalLineTo(7f)
                close()
                // 折角
                moveTo(14f, 2f)
                verticalLineToRelative(4f)
                arcToRelative(2f, 2f, 0f, false, false, 2f, 2f)
                horizontalLineToRelative(4f)
                // 三条文字线
                moveTo(10f, 9f)
                horizontalLineTo(8f)
                moveTo(16f, 13f)
                horizontalLineTo(8f)
                moveTo(16f, 17f)
                horizontalLineTo(8f)
            }
        }
    }

    /** 思考过程 / 长期记忆（Lucide: brain） */
    val Brain: ImageVector by lazy {
        vector("Brain") {
            stroke {
                moveTo(12f, 18f)
                verticalLineTo(5f)
                moveTo(15f, 13f)
                arcToRelative(4.17f, 4.17f, 0f, false, true, -3f, -4f)
                arcToRelative(4.17f, 4.17f, 0f, false, true, -3f, 4f)
                moveTo(17.598f, 6.5f)
                arcTo(3f, 3f, 0f, true, false, 12f, 5f)
                arcToRelative(3f, 3f, 0f, true, false, -5.598f, 1.5f)
                moveTo(17.997f, 5.125f)
                arcToRelative(4f, 4f, 0f, false, true, 2.526f, 5.77f)
                moveTo(18f, 18f)
                arcToRelative(4f, 4f, 0f, false, false, 2f, -7.464f)
                moveTo(19.967f, 17.483f)
                arcTo(4f, 4f, 0f, true, true, 12f, 18f)
                arcToRelative(4f, 4f, 0f, true, true, -7.967f, -0.517f)
                moveTo(6f, 18f)
                arcToRelative(4f, 4f, 0f, false, true, -2f, -7.464f)
                moveTo(6.003f, 5.125f)
                arcToRelative(4f, 4f, 0f, false, false, -2.526f, 5.77f)
            }
        }
    }

    // ══════════════════════════════════════════════════════
    //  模式
    // ══════════════════════════════════════════════════════

    /** 创作模式（Lucide: feather） */
    val Feather: ImageVector by lazy {
        vector("Feather") {
            stroke {
                moveTo(14.086f, 18.412f)
                arcTo(2f, 2f, 0f, false, true, 12.67f, 19f)
                horizontalLineTo(5f)
                verticalLineToRelative(-7.672f)
                arcToRelative(2f, 2f, 0f, false, true, 0.586f, -1.414f)
                lineTo(11.75f, 3.75f)
                arcToRelative(6f, 6f, 0f, true, true, 8.49f, 8.49f)
                close()
                moveTo(16f, 8f)
                lineTo(2f, 22f)
                moveTo(17.488f, 15f)
                horizontalLineTo(9f)
            }
        }
    }

    /** 扮演模式（Lucide: users） */
    val Users: ImageVector by lazy {
        vector("Users") {
            stroke {
                moveTo(16f, 21f)
                verticalLineToRelative(-2f)
                arcToRelative(4f, 4f, 0f, false, false, -4f, -4f)
                horizontalLineTo(6f)
                arcToRelative(4f, 4f, 0f, false, false, -4f, 4f)
                verticalLineToRelative(2f)
                moveTo(16f, 3.128f)
                arcToRelative(4f, 4f, 0f, false, true, 0f, 7.744f)
                moveTo(22f, 21f)
                verticalLineToRelative(-2f)
                arcToRelative(4f, 4f, 0f, false, false, -3f, -3.87f)
                moveTo(5f, 7f)
                arcToRelative(4f, 4f, 0f, true, true, 8f, 0f)
                arcToRelative(4f, 4f, 0f, true, true, -8f, 0f)
                close()
            }
        }
    }

    // ══════════════════════════════════════════════════════
    //  选择控件
    // ══════════════════════════════════════════════════════

    /** 未选中（Lucide: circle） */
    val Circle: ImageVector by lazy {
        vector("Circle") {
            stroke {
                moveTo(2f, 12f)
                arcToRelative(10f, 10f, 0f, true, true, 20f, 0f)
                arcToRelative(10f, 10f, 0f, true, true, -20f, 0f)
                close()
            }
        }
    }

    /** 已选中（Lucide: circle-check） */
    val CircleCheck: ImageVector by lazy {
        vector("CircleCheck") {
            stroke {
                moveTo(16f, 9f)
                lineToRelative(-5.5f, 5.5f)
                lineTo(8f, 12f)
                moveTo(2f, 12f)
                arcToRelative(10f, 10f, 0f, true, true, 20f, 0f)
                arcToRelative(10f, 10f, 0f, true, true, -20f, 0f)
                close()
            }
        }
    }

    // ══════════════════════════════════════════════════════
    //  设置
    // ══════════════════════════════════════════════════════

    /**
     * 外观（Lucide: contrast）
     *
     * 与 Lucide 原图有一处不同：**右半边是填实的**。那边把内层半圆只画了轮廓
     * （r=6，还缩在圆内），21dp 上一个半圆轮廓读不出"一半深一半浅"。
     * 这里填成同半径（r=10，直边正好落在竖直直径上）—— 浅色下就是那个
     * 「半边黑、半边白」的观感。
     */
    val Contrast: ImageVector by lazy {
        vector("Contrast") {
            stroke {
                moveTo(2f, 12f)
                arcToRelative(10f, 10f, 0f, true, true, 20f, 0f)
                arcToRelative(10f, 10f, 0f, true, true, -20f, 0f)
                close()
            }
            solid {
                // 右半边：12 点顺时针走到 6 点，再闭合回 12 点
                moveTo(12f, 2f)
                arcToRelative(10f, 10f, 0f, false, true, 0f, 20f)
                close()
            }
        }
    }

    /** 浅色（Lucide: sun） */
    val Sun: ImageVector by lazy {
        vector("Sun") {
            stroke {
                moveTo(12f, 2f)
                verticalLineToRelative(2f)
                moveTo(12f, 20f)
                verticalLineToRelative(2f)
                moveTo(4.93f, 4.93f)
                lineToRelative(1.41f, 1.41f)
                moveTo(17.66f, 17.66f)
                lineToRelative(1.41f, 1.41f)
                moveTo(2f, 12f)
                horizontalLineToRelative(2f)
                moveTo(20f, 12f)
                horizontalLineToRelative(2f)
                moveTo(6.34f, 17.66f)
                lineToRelative(-1.41f, 1.41f)
                moveTo(19.07f, 4.93f)
                lineToRelative(-1.41f, 1.41f)
                moveTo(8f, 12f)
                arcToRelative(4f, 4f, 0f, true, true, 8f, 0f)
                arcToRelative(4f, 4f, 0f, true, true, -8f, 0f)
                close()
            }
        }
    }

    /** 深色（Lucide: moon） */
    val Moon: ImageVector by lazy {
        vector("Moon") {
            stroke {
                moveTo(20.985f, 12.486f)
                arcToRelative(9f, 9f, 0f, true, true, -9.473f, -9.472f)
                curveToRelative(0.405f, -0.022f, 0.617f, 0.46f, 0.402f, 0.803f)
                arcToRelative(6f, 6f, 0f, false, false, 8.268f, 8.268f)
                curveToRelative(0.344f, -0.215f, 0.825f, -0.004f, 0.803f, 0.401f)
            }
        }
    }

    /** 跟随系统（Lucide: monitor） */
    val Monitor: ImageVector by lazy {
        vector("Monitor") {
            stroke {
                moveTo(4f, 3f)
                horizontalLineTo(20f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(15f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(4f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(5f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                close()
                moveTo(8f, 21f)
                lineTo(16f, 21f)
                moveTo(12f, 17f)
                lineTo(12f, 21f)
            }
        }
    }

    /** 高级参数（Lucide: sliders-horizontal） */
    val Sliders: ImageVector by lazy {
        vector("Sliders") {
            stroke {
                moveTo(10f, 5f)
                horizontalLineTo(3f)
                moveTo(12f, 19f)
                horizontalLineTo(3f)
                moveTo(14f, 3f)
                verticalLineToRelative(4f)
                moveTo(16f, 17f)
                verticalLineToRelative(4f)
                moveTo(21f, 12f)
                horizontalLineToRelative(-9f)
                moveTo(21f, 19f)
                horizontalLineToRelative(-5f)
                moveTo(21f, 5f)
                horizontalLineToRelative(-7f)
                moveTo(8f, 10f)
                verticalLineToRelative(4f)
                moveTo(8f, 12f)
                horizontalLineTo(3f)
            }
        }
    }

    /** 导出（Lucide: download） */
    val Download: ImageVector by lazy {
        vector("Download") {
            stroke {
                moveTo(12f, 15f)
                verticalLineTo(3f)
                moveTo(21f, 15f)
                verticalLineToRelative(4f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(5f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineToRelative(-4f)
                moveTo(7f, 10f)
                lineToRelative(5f, 5f)
                lineToRelative(5f, -5f)
            }
        }
    }

    // ══════════════════════════════════════════════════════
    //  设置 · 一级入口（每个入口一个独立图标，不复用）
    // ══════════════════════════════════════════════════════

    /** 数据管理（Lucide: database） */
    val Database: ImageVector by lazy {
        vector("Database") {
            stroke {
                // 顶面椭圆
                moveTo(3f, 5f)
                arcToRelative(9f, 3f, 0f, true, true, 18f, 0f)
                arcToRelative(9f, 3f, 0f, true, true, -18f, 0f)
                close()
                // 外壳：左壁 → 底弧 → 右壁
                moveTo(3f, 5f)
                verticalLineTo(19f)
                arcToRelative(9f, 3f, 0f, false, false, 18f, 0f)
                verticalLineTo(5f)
                // 中层分隔
                moveTo(3f, 12f)
                arcToRelative(9f, 3f, 0f, false, false, 18f, 0f)
            }
        }
    }

    /** API 配置（Lucide: server） */
    val Server: ImageVector by lazy {
        vector("Server") {
            stroke {
                moveTo(4f, 2f)
                horizontalLineTo(20f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(8f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(4f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(4f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                close()
                moveTo(4f, 14f)
                horizontalLineTo(20f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineToRelative(4f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(4f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(16f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                close()
                moveTo(6f, 6f)
                horizontalLineToRelative(0.01f)
                moveTo(6f, 18f)
                horizontalLineToRelative(0.01f)
            }
        }
    }

    /**
     * 主题色（Lucide: palette）
     *
     * 四个小孔用**描边**而不是填充：`r=0.5` 的填充圆在 21dp 图标上只有
     * 不到 1dp，实际看不见；描边后外径 1.5，才和其它线条一个量级。
     */
    val Palette: ImageVector by lazy {
        vector("Palette") {
            stroke {
                moveTo(12f, 2f)
                curveToRelative(-5.5f, 0f, -10f, 4.5f, -10f, 10f)
                reflectiveCurveToRelative(4.5f, 10f, 10f, 10f)
                curveToRelative(0.926f, 0f, 1.648f, -0.746f, 1.648f, -1.688f)
                curveToRelative(0f, -0.437f, -0.18f, -0.835f, -0.437f, -1.125f)
                curveToRelative(-0.29f, -0.289f, -0.438f, -0.652f, -0.438f, -1.125f)
                arcToRelative(1.64f, 1.64f, 0f, false, true, 1.668f, -1.668f)
                horizontalLineToRelative(1.996f)
                curveToRelative(3.051f, 0f, 5.555f, -2.503f, 5.555f, -5.554f)
                curveTo(21.965f, 6.012f, 17.461f, 2f, 12f, 2f)
                close()
                // 色盘上的四个小孔
                hueDot(13.5f, 6.5f)
                hueDot(17.5f, 10.5f)
                hueDot(8.5f, 7.5f)
                hueDot(6.5f, 12.5f)
            }
        }
    }

    private fun PathBuilder.hueDot(x: Float, y: Float) {
        moveTo(x - 0.5f, y)
        arcToRelative(0.5f, 0.5f, 0f, true, true, 1f, 0f)
        arcToRelative(0.5f, 0.5f, 0f, true, true, -1f, 0f)
        close()
    }

    /** 界面语言（Lucide: globe） */
    val Globe: ImageVector by lazy {
        vector("Globe") {
            stroke {
                moveTo(2f, 12f)
                arcToRelative(10f, 10f, 0f, true, true, 20f, 0f)
                arcToRelative(10f, 10f, 0f, true, true, -20f, 0f)
                close()
                moveTo(2f, 12f)
                lineTo(22f, 12f)
                moveTo(12f, 2f)
                arcToRelative(14.5f, 14.5f, 0f, false, false, 0f, 20f)
                arcToRelative(14.5f, 14.5f, 0f, false, false, 0f, -20f)
            }
        }
    }

    /** 字体大小（Lucide: a-large-small） */
    val FontSize: ImageVector by lazy {
        vector("FontSize") {
            stroke {
                moveTo(15f, 16f)
                lineTo(17.536f, 8.672f)
                arcToRelative(1.02f, 1.02f, 0f, false, true, 1.928f, 0f)
                lineTo(22f, 16f)
                moveTo(15.697f, 14f)
                horizontalLineTo(21.303f)
                moveTo(2f, 16f)
                lineTo(6.039f, 6.31f)
                arcToRelative(0.5f, 0.5f, 0f, false, true, 0.923f, 0f)
                lineTo(11f, 16f)
                moveTo(3.304f, 13f)
                horizontalLineTo(9.696f)
            }
        }
    }

    /**
     * 自动折叠思考内容（Lucide: fold-vertical）
     *
     * 不用 `chevrons-down-up` —— 那个在 21dp 下就是个 X，和"关闭"混淆。
     * 这个带中间的虚线分隔，语义明确是"收起"。
     */
    val Collapse: ImageVector by lazy {
        vector("Collapse") {
            stroke {
                moveTo(12f, 22f)
                verticalLineToRelative(-6f)
                moveTo(12f, 8f)
                verticalLineTo(2f)
                moveTo(4f, 12f)
                horizontalLineTo(2f)
                moveTo(10f, 12f)
                horizontalLineTo(8f)
                moveTo(16f, 12f)
                horizontalLineTo(14f)
                moveTo(22f, 12f)
                horizontalLineTo(20f)
                moveTo(15f, 19f)
                lineTo(12f, 16f)
                lineTo(9f, 19f)
                moveTo(15f, 5f)
                lineTo(12f, 8f)
                lineTo(9f, 5f)
            }
        }
    }

    /**
     * 对话气泡（Lucide: message-square）。**方形**气泡，尾巴在左下。
     *
     * 两处语义共用同一个字形：对话页空态，以及设置页的「预设 / 提示词库」。
     * 字形既然相同就只定义一次 —— 分开写两份，改形状时必然漏掉一处。
     * [Prompt] 是它的语义别名。
     *
     * 与 [Bubble] 的区别：那个是**实心**的品牌标识，属于启动图与 App 图标；
     * 这里是描边的，跟界面其余图标是一套。
     */
    val MessageCircle: ImageVector by lazy {
        vector("MessageCircle") {
            stroke {
                moveTo(21f, 11.5f)
                arcToRelative(8.5f, 8.5f, 0f, false, true, -8.5f, 8.5f)
                arcToRelative(9f, 9f, 0f, false, true, -4f, -1f)
                lineTo(3f, 21f)
                lineTo(5f, 15.5f)
                arcToRelative(9f, 9f, 0f, false, true, -1f, -4f)
                arcToRelative(8.5f, 8.5f, 0f, false, true, 17f, 0f)
                close()
            }
        }
    }

    val MessageSquare: ImageVector by lazy {
        vector("MessageSquare") {
            stroke {
                moveTo(21f, 15f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(7f)
                lineTo(3f, 21f)
                verticalLineTo(5f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                horizontalLineTo(19f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                close()
            }
        }
    }

    /**
     * 「从这里新建对话」（Lucide: message-square-plus）。
     *
     * 气泡里多一个加号 —— 语义正是"把这段对话另起一个"。 */
    val MessageSquarePlus: ImageVector by lazy {
        vector("MessageSquarePlus") {
            stroke {
                moveTo(21f, 15f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(7f)
                lineTo(3f, 21f)
                verticalLineTo(5f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                horizontalLineTo(19f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                close()
                moveTo(12f, 7f)
                verticalLineTo(13f)
                moveTo(9f, 10f)
                horizontalLineTo(15f)
            }
        }
    }

    /**
     * 预设 / 提示词库 —— [MessageSquare] 的语义别名。
     *
     * 描边风格，与设置页其它一级入口（Palette / FontSize / Collapse / Info）
     * 是一套。实心的 [Bubble] 那个是品牌标识，混在描边图标里会显得很重。
     */
    val Prompt: ImageVector get() = MessageSquare

    /** 关于（Lucide: info） */
    val Info: ImageVector by lazy {
        vector("Info") {
            stroke {
                moveTo(2f, 12f)
                arcToRelative(10f, 10f, 0f, true, true, 20f, 0f)
                arcToRelative(10f, 10f, 0f, true, true, -20f, 0f)
                close()
                moveTo(12f, 16f)
                verticalLineTo(12f)
                moveTo(12f, 8f)
                horizontalLineToRelative(0.01f)
            }
        }
    }

    /** 导入（Lucide: upload） */
    val Upload: ImageVector by lazy {
        vector("Upload") {
            stroke {
                moveTo(21f, 15f)
                verticalLineTo(19f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(5f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(15f)
                moveTo(17f, 8f)
                lineTo(12f, 3f)
                lineTo(7f, 8f)
                moveTo(12f, 3f)
                verticalLineTo(15f)
            }
        }
    }

    /** 继续生成（Lucide: play） */
    val Play: ImageVector by lazy {
        vector("Play") {
            stroke {
                moveTo(7f, 4f)
                lineTo(19f, 12f)
                lineTo(7f, 20f)
                close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        vector("Pause") {
            stroke(width = 3.5f) {
                moveTo(8f, 5.5f)
                verticalLineTo(18.5f)
                moveTo(16f, 5.5f)
                verticalLineTo(18.5f)
            }
        }
    }

    /** 朗读（Lucide: volume-2） */
    val Volume: ImageVector by lazy {
        vector("Volume") {
            stroke {
                // 喇叭
                moveTo(11f, 5f)
                lineTo(6f, 9f)
                horizontalLineTo(2f)
                verticalLineTo(15f)
                horizontalLineTo(6f)
                lineTo(11f, 19f)
                close()
                // 两道声波
                moveTo(15.54f, 8.46f)
                arcToRelative(5f, 5f, 0f, false, true, 0f, 7.07f)
                moveTo(19.07f, 4.93f)
                arcToRelative(10f, 10f, 0f, false, true, 0f, 14.14f)
            }
        }
    }

    /** 重新合成朗读（左侧喇叭 + 右侧循环箭头，与「重新生成」区分）。 */
    val VolumeRefresh: ImageVector by lazy {
        vector("VolumeRefresh") {
            stroke {
                // 左侧紧凑喇叭
                moveTo(10f, 6f)
                lineTo(6f, 9.5f)
                horizontalLineTo(2.5f)
                verticalLineTo(14.5f)
                horizontalLineTo(6f)
                lineTo(10f, 18f)
                close()
                // 右侧刷新弧与箭头
                moveTo(15f, 10f)
                arcToRelative(3.5f, 3.5f, 0f, true, true, 0.5f, 4.7f)
                moveTo(15f, 7.2f)
                verticalLineTo(10.2f)
                horizontalLineTo(18f)
            }
        }
    }

    /** 语音聊天（Lucide: phone，聊天顶栏右侧）。 */
    val Phone: ImageVector by lazy {
        vector("Phone") {
            svgStroke(
                "M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6 " +
                    "19.79 19.79 0 0 1-3.07-8.67A2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72c.13.96.36 1.9.7 2.81" +
                    "a2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45" +
                    "c.91.34 1.85.57 2.81.7A2 2 0 0 1 22 16.92z",
            )
        }
    }

    /** 打字输入（Lucide: keyboard）—— 语音通话页里切到文字输入。 */
    val Keyboard: ImageVector by lazy {
        vector("Keyboard") {
            svgStroke(
                "M4 5h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z" +
                    "M6 9h.01M10 9h.01M14 9h.01M18 9h.01M6 13h.01M18 13h.01M10 13h4M7 16h10",
            )
        }
    }

    /** 生成图片（魔法棒，+ 面板里那格高亮的入口）。 */
    val Wand: ImageVector by lazy {
        vector("Wand") {
            svgStroke("M15 4V2M15 16v-2M8 9h2M20 9h2M17.8 11.8L19 13M17.8 6.2L19 5M12.2 6.2L11 5M3 21l9-9")
        }
    }

    /** 聊天顶栏的菜单键：一长一短两道（demo 的 `menu`）。 */
    val MenuShort: ImageVector by lazy {
        vector("MenuShort") {
            svgStroke("M4 8h16M4 16h11")
        }
    }

    /** 发送：竖直向上的箭头（demo 的 `send`）。 */
    val Send: ImageVector by lazy {
        vector("Send") {
            svgStroke("M12 19V5M5.5 11.5L12 5l6.5 6.5", width = 2.4f)
        }
    }

    /** 语音输入（Lucide: mic） */
    val Mic: ImageVector by lazy {
        vector("Mic") {
            stroke {
                moveTo(12f, 2f)
                arcToRelative(3f, 3f, 0f, false, true, 3f, 3f)
                verticalLineTo(12f)
                arcToRelative(3f, 3f, 0f, false, true, -6f, 0f)
                verticalLineTo(5f)
                arcToRelative(3f, 3f, 0f, false, true, 3f, -3f)
                close()
                moveTo(19f, 10f)
                verticalLineTo(12f)
                arcToRelative(7f, 7f, 0f, false, true, -14f, 0f)
                verticalLineTo(10f)
                moveTo(12f, 19f)
                verticalLineTo(22f)
            }
        }
    }

    /** 静音麦克风（Lucide: mic-off） */
    val MicOff: ImageVector by lazy {
        vector("MicOff") {
            stroke {
                moveTo(2f, 2f)
                lineToRelative(20f, 20f)
                moveTo(18.89f, 13.23f)
                arcTo(7.12f, 7.12f, 0f, false, false, 19f, 12f)
                verticalLineToRelative(-2f)
                moveTo(5f, 10f)
                verticalLineToRelative(2f)
                arcToRelative(7f, 7f, 0f, false, false, 12f, 5f)
                moveTo(15f, 9.34f)
                verticalLineTo(5f)
                arcToRelative(3f, 3f, 0f, false, false, -5.68f, -1.33f)
                moveTo(9f, 9f)
                verticalLineToRelative(3f)
                arcToRelative(3f, 3f, 0f, false, false, 5.12f, 2.12f)
                moveTo(12f, 19f)
                verticalLineToRelative(3f)
            }
        }
    }

    /**
     * 模型与密钥（Lucide: key-round）
     *
     * 与「API 配置」的服务器图标分开：设置页每个一级入口各用一个图标，
     * 两个入口共用一枚就分不清哪个是哪个。
     */
    val Key: ImageVector by lazy {
        vector("Key") {
            stroke {
                moveTo(2.586f, 17.414f)
                arcTo(2f, 2f, 0f, false, false, 2f, 18.828f)
                verticalLineTo(21f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, 1f)
                horizontalLineToRelative(3f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, -1f)
                verticalLineToRelative(-1f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                horizontalLineToRelative(1f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, -1f)
                verticalLineToRelative(-1f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                horizontalLineToRelative(0.172f)
                arcToRelative(2f, 2f, 0f, false, false, 1.414f, -0.586f)
                lineToRelative(0.814f, -0.814f)
                arcToRelative(6.5f, 6.5f, 0f, true, false, -4f, -4f)
                close()
                // 钥匙孔：同 Palette 的小孔，描边才看得见
                hueDot(16.5f, 7.5f)
            }
        }
    }

    /** 余额（Lucide: wallet）。设置页「余额」入口专用。 */
    val Wallet: ImageVector by lazy {
        vector("Wallet") {
            stroke {
                moveTo(19f, 7f)
                verticalLineTo(4f)
                arcToRelative(1f, 1f, 0f, false, false, -1f, -1f)
                horizontalLineTo(5f)
                arcToRelative(2f, 2f, 0f, false, false, 0f, 4f)
                horizontalLineToRelative(15f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                verticalLineToRelative(4f)
                horizontalLineToRelative(-3f)
                arcToRelative(2f, 2f, 0f, false, false, 0f, 4f)
                horizontalLineToRelative(3f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, -1f)
                verticalLineToRelative(-2f)
                arcToRelative(1f, 1f, 0f, false, false, -1f, -1f)
            }
            stroke {
                moveTo(3f, 5f)
                verticalLineToRelative(14f)
                arcToRelative(2f, 2f, 0f, false, false, 2f, 2f)
                horizontalLineToRelative(15f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, -1f)
                verticalLineToRelative(-4f)
            }
        }
    }

    /**
     * 网络连接（Lucide: network）
     *
     * 不复用「界面语言」的地球：两者都是一级入口，图标必须各不相同。
     */
    val Network: ImageVector by lazy {
        vector("Network") {
            stroke {
                roundRect(16f, 16f, 6f, 6f, 1f)
                roundRect(2f, 16f, 6f, 6f, 1f)
                roundRect(9f, 2f, 6f, 6f, 1f)
                moveTo(5f, 16f)
                verticalLineToRelative(-3f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                horizontalLineToRelative(12f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                verticalLineToRelative(3f)
                moveTo(12f, 12f)
                verticalLineTo(8f)
            }
        }
    }

    /**
     * 交叉扳手与螺丝刀（设置助手菜单专属图标：双头开口扳手 + 竖纹柄一字螺丝刀交叉）。
     */
    val WrenchScrewdriver: ImageVector by lazy {
        vector("WrenchScrewdriver") {
            // 双头开口扳手（左下 → 右上，在 18dp 菜单尺度保持干练清晰的开口 U 颚）
            stroke(width = 1.95f) {
                // 左下开口 U 颚
                moveTo(2.6f, 16.5f)
                lineTo(4.9f, 15.6f)
                lineTo(6.1f, 17.5f)
                lineTo(4.2f, 19.3f)
                moveTo(2.6f, 16.5f)
                curveTo(3.2f, 14.3f, 5.7f, 13.7f, 7.6f, 14.8f)
                moveTo(4.2f, 19.3f)
                curveTo(6.0f, 20.6f, 8.3f, 19.6f, 8.7f, 17.4f)
                // 中段扳手柄（在螺丝刀后方断开避免杂乱）
                moveTo(7.6f, 14.8f)
                lineTo(9.4f, 13.8f)
                moveTo(8.7f, 17.4f)
                lineTo(10.0f, 16.6f)
                moveTo(13.8f, 11.4f)
                lineTo(15.6f, 10.3f)
                moveTo(14.5f, 13.9f)
                lineTo(16.8f, 12.5f)
                // 右上开口 U 颚
                moveTo(15.6f, 10.3f)
                curveTo(15.4f, 7.9f, 17.2f, 5.8f, 19.6f, 6.0f)
                lineTo(20.8f, 6.6f)
                lineTo(18.7f, 8.4f)
                lineTo(19.7f, 10.3f)
                lineTo(21.8f, 9.2f)
                curveTo(21.6f, 11.7f, 19.3f, 13.2f, 16.8f, 12.5f)
            }
            // 螺丝刀（左上斜竖一字批头 + 圆润防滑手柄，叠在扳手前方）
            stroke(width = 1.95f) {
                // 顶部一字刀头与金属杆
                moveTo(8.5f, 3.0f)
                lineTo(10.5f, 10.6f)
                moveTo(7.4f, 4.4f)
                lineTo(9.8f, 3.8f)
                // 粗圆手柄外廓
                moveTo(8.4f, 11.7f)
                curveTo(8.1f, 10.8f, 12.2f, 9.8f, 12.7f, 10.9f)
                lineTo(15.0f, 18.8f)
                curveTo(15.4f, 20.2f, 11.2f, 21.3f, 10.6f, 19.9f)
                close()
            }
            // 手柄中线防滑刻纹
            stroke(width = 1.4f) {
                moveTo(11.1f, 12.5f)
                lineTo(12.7f, 18.0f)
            }
        }
    }

    /** 两颗交叉小钉子（聊天报错 Banner「帮我排查」按钮专属图标）。 */
    val CrossedNails: ImageVector by lazy {
        vector("CrossedNails") {
            // 第一颗钉子（左上平钉帽 → 右下尖钉尾）
            stroke(width = 2.3f) {
                moveTo(3.8f, 8.0f)
                lineTo(8.0f, 3.8f)
            }
            stroke(width = 1.9f) {
                moveTo(5.9f, 5.9f)
                lineTo(19.2f, 19.2f)
            }
            // 第二颗钉子（右上平钉帽 → 左下尖钉尾）
            stroke(width = 2.3f) {
                moveTo(16.0f, 3.8f)
                lineTo(20.2f, 8.0f)
            }
            stroke(width = 1.9f) {
                moveTo(18.1f, 5.9f)
                lineTo(4.8f, 19.2f)
            }
        }
    }

    /** 六角螺帽（设置助手首页快捷提问行左侧标识）。 */
    val HexNut: ImageVector by lazy {
        vector("HexNut") {
            stroke(width = 1.95f) {
                moveTo(12f, 3.4f)
                lineTo(19.4f, 7.7f)
                lineTo(19.4f, 16.3f)
                lineTo(12f, 20.6f)
                lineTo(4.6f, 16.3f)
                lineTo(4.6f, 7.7f)
                close()
            }
            stroke(width = 1.85f) {
                moveTo(12f, 8.6f)
                arcToRelative(3.4f, 3.4f, 0f, true, true, 0f, 6.8f)
                arcToRelative(3.4f, 3.4f, 0f, true, true, 0f, -6.8f)
                close()
            }
        }
    }

    /** 锁定便签（Lucide: lock） */
    val Lock: ImageVector by lazy {
        vector("Lock") {
            stroke {
                roundRect(3f, 11f, 18f, 11f, 2f)
                moveTo(7f, 11f)
                verticalLineTo(7f)
                arcToRelative(5f, 5f, 0f, false, true, 10f, 0f)
                verticalLineTo(11f)
            }
        }
    }

    /** 未锁定便签（Lucide: lock-open） */
    val Unlock: ImageVector by lazy {
        vector("Unlock") {
            stroke {
                roundRect(3f, 11f, 18f, 11f, 2f)
                moveTo(7f, 11f)
                verticalLineTo(7f)
                arcToRelative(5f, 5f, 0f, false, true, 9.9f, -1f)
            }
        }
    }

    /** 撤回 / 恢复（Lucide: undo-2） */
    val Undo: ImageVector by lazy {
        vector("Undo") {
            stroke {
                moveTo(9f, 14f)
                lineTo(4f, 9f)
                lineTo(9f, 4f)
                moveTo(4f, 9f)
                horizontalLineTo(14.5f)
                arcToRelative(5.5f, 5.5f, 0f, false, true, 5.5f, 5.5f)
                arcToRelative(5.5f, 5.5f, 0f, false, true, -5.5f, 5.5f)
                horizontalLineTo(11f)
            }
        }
    }

    /** 分支（手绘 `⑂` 分叉符号：左侧直干向上，中下段分出右上方弧形支路）。 */
    val Branch: ImageVector by lazy {
        vector("Branch") {
            stroke {
                // 主干直线 + 顶部箭头
                moveTo(8f, 20.5f)
                verticalLineTo(4.5f)
                moveTo(5f, 7.5f)
                lineTo(8f, 4.5f)
                lineTo(11f, 7.5f)
                // 右侧分叉弧线 + 右上箭头
                moveTo(8f, 16.5f)
                curveTo(8f, 12f, 14f, 12f, 18.5f, 6.5f)
                moveTo(15f, 6.5f)
                horizontalLineTo(18.5f)
                verticalLineTo(10f)
            }
        }
    }

    /** 五角星收藏（空心描边）。 */
    val Star: ImageVector by lazy {
        vector("Star") {
            stroke {
                starPath()
            }
        }
    }

    /** 五角星收藏（实心填充 + 描边）。 */
    val StarFilled: ImageVector by lazy {
        vector("StarFilled") {
            path(
                fill = SolidColor(Color.Black),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                starPath()
            }
        }
    }

    private fun PathBuilder.starPath() {
        moveTo(12f, 2.6f)
        lineToRelative(2.9f, 6.1f)
        lineToRelative(6.6f, 0.9f)
        lineToRelative(-4.8f, 4.6f)
        lineToRelative(1.2f, 6.6f)
        lineToRelative(-5.9f, -3.2f)
        lineToRelative(-5.9f, 3.2f)
        lineToRelative(1.2f, -6.6f)
        lineTo(2.5f, 9.6f)
        lineToRelative(6.6f, -0.9f)
        close()
    }

    /** 圆角矩形（Lucide 的 `<rect rx>`）。 */
    private fun PathBuilder.roundRect(x: Float, y: Float, w: Float, h: Float, r: Float) {
        moveTo(x + r, y)
        horizontalLineTo(x + w - r)
        arcToRelative(r, r, 0f, false, true, r, r)
        verticalLineTo(y + h - r)
        arcToRelative(r, r, 0f, false, true, -r, r)
        horizontalLineTo(x + r)
        arcToRelative(r, r, 0f, false, true, -r, -r)
        verticalLineTo(y + r)
        arcToRelative(r, r, 0f, false, true, r, -r)
        close()
    }
}
