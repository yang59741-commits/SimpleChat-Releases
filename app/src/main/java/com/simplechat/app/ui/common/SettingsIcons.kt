package com.simplechat.app.ui.common

import androidx.compose.ui.graphics.vector.ImageVector

internal object SettingsIcons {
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
}
