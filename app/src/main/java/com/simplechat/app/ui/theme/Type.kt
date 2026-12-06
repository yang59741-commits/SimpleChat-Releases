package com.simplechat.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.simplechat.app.R
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp

/**
 * 全局排版基准。
 *
 * **「整体都偏大 / 偏小」时唯一该改的地方。**
 *
 * 整套字号（正文、标题、标签、代码块、markdown 各级标题）都由它算出来，
 * 一起等比缩放 —— 逐个手改那二十来个数字，比例会因为四舍五入走样，
 * 下次想再调又得重来一遍。
 *
 * 0.925 = 设置里「字体大小」滑块中「较小」那一档的原值。
 * 换句话说：原来要手动滑一档才舒服，现在把它变成了默认。
 */
private const val TypeScale = 0.925f

/**
 * SimpleChat Kai 是霞鹜文楷（LXGW WenKai）的应用内子集，保留上游署名与 OFL 1.1 许可。
 * 许可证见 `assets/licenses/LXGWWenKai-OFL.txt`。Android 仍通过原有资源 ID 引用字体。
 * Regular（400）和 Medium（500）覆盖相同的 13,027 个码点，缺字交由系统字体回退。
 * 数字 0–9 等宽。更高字重由 Compose 按平台能力合成。
 *
 * 行内代码与代码块仍走系统 Monospace —— 文楷的拉丁字母不等宽，代码对不齐。
 */
val WenKai: FontFamily = FontFamily(
    Font(R.font.lxgw_wenkai_regular, FontWeight.Normal, FontStyle.Normal),
    Font(R.font.lxgw_wenkai_medium, FontWeight.Medium, FontStyle.Normal),
)

/**
 * 一个排版样式的统一构造入口。
 *
 * 传进来的都是**基准值**（缩放前），乘完 [TypeScale] 才是实际字号 ——
 * 所以下面读到的数字就是"设计稿上的数字"，不用心算。
 */
private fun textStyle(
    size: Float,
    lineHeight: Float,
    weight: FontWeight = FontWeight.Normal,
    family: FontFamily = WenKai,
): TextStyle = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontSize = (size * TypeScale).sp,
    lineHeight = (lineHeight * TypeScale).sp,
    letterSpacing = 0.sp,
)

/**
 * 标题的断行：**均衡折行**。
 *
 * 标题折成两行时（大字号、窄屏），默认的贪心断行可能让第二行只剩一两个字，
 * 居中的空态句、弹窗标题尤其难看。均衡折行让两行长短接近；单行时没有任何影响。
 * 只给标题用 —— 正文段落用均衡折行反而会让每行都偏短。
 */
private fun TextStyle.heading(): TextStyle = copy(lineBreak = LineBreak.Heading)

/**
 * 排版规格（基准值，实际渲染会再乘 [TypeScale]）：
 * 正文 17sp / 行高约 1.7，标题 22-18sp Bold，分组小标签 13sp。字体一律 [WenKai]。
 *
 * **十五档全部显式声明。** 没写的档位会漏出 Material 的默认值 —— 不跟 [TypeScale] 缩放、
 * 还带默认字距，和其余字号对不上（字体大小页那个大号「A」就是这么漏的）。
 */
val SimpleChatTypography = Typography(
    // 大字：App 内的标题一律走 title*，这两组只为 Material 组件与偶尔的大字形兜底。
    // 字号沿用 Material 的比例，字重保持常规 —— 大字靠尺寸说话，不必再加粗
    displayLarge = textStyle(size = 57f, lineHeight = 64f),
    displayMedium = textStyle(size = 45f, lineHeight = 52f),
    displaySmall = textStyle(size = 36f, lineHeight = 44f),
    headlineLarge = textStyle(size = 32f, lineHeight = 40f),
    headlineMedium = textStyle(size = 28f, lineHeight = 36f),
    headlineSmall = textStyle(size = 24f, lineHeight = 32f),
    // 正文：AI 回复与用户气泡共用，行高宽松，长文阅读友好
    bodyLarge = textStyle(size = 17f, lineHeight = 29f),
    bodyMedium = textStyle(size = 15f, lineHeight = 24f),
    bodySmall = textStyle(size = 13f, lineHeight = 20f),
    // 标题：大、中两档会折行的走均衡断行（见 heading()）；小标题多在行内，不需要
    titleLarge = textStyle(size = 22f, lineHeight = 30f, weight = FontWeight.Bold).heading(),
    titleMedium = textStyle(size = 17f, lineHeight = 24f, weight = FontWeight.SemiBold).heading(),
    titleSmall = textStyle(size = 15f, lineHeight = 22f, weight = FontWeight.Medium),
    // 标签：按钮文字（Material 按钮默认读 labelLarge，与本应用的文字按钮同一档）、分组小标题、页脚提示
    labelLarge = textStyle(size = 15f, lineHeight = 20f, weight = FontWeight.Medium),
    labelMedium = textStyle(size = 13f, lineHeight = 18f),
    labelSmall = textStyle(size = 12f, lineHeight = 16f),
)

// ── Markdown 用样式 ────────────────────────────────────────
//
// 下面这几个**刻意派生自 `SimpleChatTypography`，不再各写一份相同的数值**。
//
// 先前 `MarkdownBodyStyle` 与 `bodyLarge`、`ProcessTextStyle` 与 `bodyMedium`
// 是把一样的数手抄了两遍；哪天改字号忘了同步，表现就是"流式结束的瞬间
// 字号跳一下"——用户看得见，但很难联想到是两处声明不同步。
// 派生之后，这种可能从源头消失。

/**
 * Markdown 正文 = 全局正文 + **按语种分档的行距与断行**（多语言 §4）。
 *
 * 分档按**界面语言**：中文界面走中文档，英文界面走西文档。
 *
 * **中文档：左对齐。** 曾用两端对齐让右侧齐整，但 Compose 的 Justify 只拉伸空格，
 * 中英文 / 数字交界处的空格会被撑出大块空白并伴随末字截断，详见 [MarkdownBodyCjkStyle]。
 *
 * **西文档：左对齐。** 西文的词间空格是天然的断行点，两端对齐会把空格拉得
 * 宽窄不一，右侧齐了、词距反而更乱；左对齐（ragged right）才是西文正文的
 * 常规做法。行高也比中文紧一档 —— 29/17 ≈ 1.7 是给方块字留的呼吸，
 * 西文 1.6 上下就够，长文更紧凑。断行交给 HighQuality 的分词算法
 * （长单词的落点比 Simple 档准；**不开连字符** —— 聊天正文里断词很碍读）。
 *
 * 用派生而不是另起一份样式：字号仍然只有 `bodyLarge` 一个来源，
 * 这里**只声明刻意的差异**（对齐、行高、断行）。
 *
 * 流式阶段与定稿阶段都走这个样式，所以两阶段的排版一致。
 *
 * 两份样式都是**常量**（不是 `get()`）：`.copy` 会新建 TextStyle，挂在组合里的
 * 样式每帧读一次，白白的分配没必要。[MarkdownBlockView] 每块都会读它，
 * 分配一次就该是全部。
 */
fun markdownBodyStyle(cjk: Boolean): TextStyle =
    if (cjk) MarkdownBodyCjkStyle else MarkdownBodyWesternStyle

/**
 * 中文档正文：**左对齐，不再两端对齐。**
 *
 * Compose 的 `Justify` 在 Android 上是「词间」两端对齐：只拉伸**空格**，不拉伸汉字之间。
 * 而模型输出的中文常在中英文 / 数字交界处带空格（`在 2026 年`、`在 7 月`），
 * 一行里就只有这么两三个空格可拉，整行的余量全砸到它们头上 —— 出现「年」「7」前一大段空白；
 * 同一行的末字还会被轻微截断（真机截图：同一消息里走左对齐的列表项间距与末字都正常）。
 * 纯汉字、没有空格的行，`Justify` 本来就什么都不做。所以它在中文里只会帮倒忙。
 */
private val MarkdownBodyCjkStyle: TextStyle =
    SimpleChatTypography.bodyLarge.copy(textAlign = TextAlign.Start)

/** 西文档正文：左对齐、行高紧一档、断行走 HighQuality（长单词落点更准，仍不开连字符）。 */
private val MarkdownBodyWesternStyle: TextStyle =
    SimpleChatTypography.bodyLarge.copy(
        textAlign = TextAlign.Start,
        lineHeight = (SimpleChatTypography.bodyLarge.lineHeight.value * 0.93f).sp,
        lineBreak = LineBreak.Paragraph,
    )

/**
 * 等宽数字（OpenType `tnum`），叠加用：`style.merge(TabularNumbers)`。
 *
 * 只给**会变的数字**用 —— 字数计数、语速、录音时长、进度。默认的比例数字里
 * 「1」比「8」窄一截，数值一变，整串就左右抖、右对齐的数字还会把左边的字推来推去。
 * 不改字号字重，只换字形宽度；正文里的数字保持比例数字（更好读）。
 */
val TabularNumbers: TextStyle = TextStyle(fontFeatureSettings = "tnum")

/** 过程面板（思考区）文字 = 全局次级文字。 */
val ProcessTextStyle: TextStyle get() = SimpleChatTypography.bodyMedium

/**
 * Markdown 的六级标题。
 *
 * 刻意比 Material 的 `headlineLarge` 那一套**小一大截** ——
 * 聊天窗口里 32sp 的 H1 比正文还抢眼，读起来像文档而不像对话。
 * 这里让 H1 只比正文大一档。
 *
 * **六级一律 `Bold`**：层级靠字号递减表达，不再靠字重分级。
 * 早先 H1–H3 用 Bold、H4–H5 用 SemiBold、H6 用 Medium，
 * 小标题在长文里显得发灰、认不出是标题。
 */
val MarkdownHeadingStyles: List<TextStyle> = listOf(
    textStyle(size = 20f, lineHeight = 30f, weight = FontWeight.Bold),
    textStyle(size = 19f, lineHeight = 28f, weight = FontWeight.Bold),
    textStyle(size = 18f, lineHeight = 27f, weight = FontWeight.Bold),
    textStyle(size = 17f, lineHeight = 26f, weight = FontWeight.Bold),
    textStyle(size = 16f, lineHeight = 25f, weight = FontWeight.Bold),
    textStyle(size = 16f, lineHeight = 25f, weight = FontWeight.Bold),
)

/** 表格内文字：比正文小一档，否则窄屏下三列就挤爆了。 */
val MarkdownTableStyle: TextStyle = textStyle(size = 15f, lineHeight = 22f)

/**
 * 列表项目符号与序号（`bullet` / `ordered`）。
 *
 * ⚠️ 库里这两档样式**只作用于符号本身**，不影响列表项正文 —— 所以可以放心放大：
 * 正文是 CJK，`•` 与 `1.` 按正文字号排出来只有几个像素，几乎看不见。
 * 行高与正文对齐，符号才会落在首行文字的中线上。
 */
val MarkdownMarkerStyle: TextStyle = textStyle(size = 21f, lineHeight = 29f)

/** 行内代码：比代码块略大一档，视觉重量才跟正文接近。 */
val MarkdownInlineCodeStyle: TextStyle =
    textStyle(size = 15f, lineHeight = 22f, family = FontFamily.Monospace)

/** 代码块等宽样式。 */
val CodeTextStyle: TextStyle =
    textStyle(size = 14f, lineHeight = 22f, family = FontFamily.Monospace)
