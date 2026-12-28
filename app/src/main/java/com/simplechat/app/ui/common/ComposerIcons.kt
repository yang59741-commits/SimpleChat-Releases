package com.simplechat.app.ui.common

import androidx.compose.ui.graphics.vector.ImageVector

internal object ComposerIcons {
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
}
