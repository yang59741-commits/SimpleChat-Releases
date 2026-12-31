package com.simplechat.app.media

import com.simplechat.app.R
import com.simplechat.app.data.Attachment

internal data class StickerDrawing(
    val design: StickerDesign = StickerDesign(),
    val pose: Attachment? = null,
    val posePrompt: String = "",
    // 只跟随本次提案。方案重存时文件名会更新，同名的旧图不能冒充新方案。
    val template: StickerTemplate? = null,
) {
    fun templateChanged(items: List<StickerTemplate>): Boolean = template != null && template !in items
}

internal class StickerSources(
    val explicit: List<Attachment>,
    val native: List<Attachment>,
    val appearance: Attachment?,
    val rewardPortraits: List<Attachment>,
    val styleCount: Int,
    val selectedStyle: Boolean,
    val originals: List<Int>,
    val limit: Int,
    val background: String?,
    val selectedSubject: Boolean,
    val selectedFaces: List<Int>,
    val singlePng: Boolean,
)

/** 保存原始提案，调节多次也不会叠加旧提示词、重复引用图片或改变用户原图的编号。 */
class StickerPlan internal constructor(
    internal val sources: StickerSources,
    internal val action: String,
    internal val pricingModel: String,
    internal val options: ImageOptions,
    internal val adjustment: StickerDrawing? = null,
)

internal fun PendingImageProposal.prepareSticker(sources: StickerSources?, model: String): PendingImageProposal =
    if (sources == null) this else copy(stickerPlan = StickerPlan(sources, prompt, model, options)).withDrawing(StickerDrawing())

/** 一次性改动随提案保留，切换输入面板再回来时仍能预览，放弃提案时一并丢弃。 */
internal fun PendingImageProposal.adjustSticker(drawing: StickerDrawing): PendingImageProposal {
    val plan = stickerPlan ?: return this
    return withDrawing(drawing).copy(stickerPlan = StickerPlan(plan.sources, plan.action, plan.pricingModel, plan.options, drawing))
}

internal fun PendingImageProposal.withDrawing(drawing: StickerDrawing): PendingImageProposal {
    val plan = stickerPlan ?: return this
    val source = plan.sources
    val design = drawing.design
    val refs = source.explicit.toMutableList()
    val max = source.limit
    val face = if (source.selectedSubject) null else design.character ?: source.appearance
    val portraits = if (face != null) listOf(face) else source.rewardPortraits
    val extras = portraits.size + listOfNotNull(design.style, drawing.pose).size
    if (source.singlePng) mediaRequire(refs.size + extras <= 1, R.string.media_err_transparent_reference)
    mediaRequire(refs.size + extras <= max, R.string.media_err_too_many_references)
    val styles = when {
        design.style != null -> listOf(design.style)
        design.customStyle -> emptyList()
        else -> source.native.take(max - refs.size - extras)
    }
    val styleIndices = styles.map { refs += it; refs.size }
    val faceIndices = portraits.map { refs += it; refs.size }
    val poseIndex = drawing.pose?.let { refs += it; refs.size }
    if (source.singlePng) mediaRequire(refs.singleOrNull()?.mime.equals("image/png", true), R.string.media_err_transparent_reference)
    val faces = source.selectedFaces + faceIndices
    val hasPose = poseIndex != null || drawing.posePrompt.isNotBlank()
    fun numbers(indices: List<Int>) = indices.joinToString("、") { "图$it" }
    val background = stickerBackground(drawing.posePrompt) ?: source.background ?: stickerBackground(design.stylePrompt)
    val removeBackground = background == null
    val options = if (removeBackground) plan.options else plan.options.copy(transparent = false)
    val prefix = buildString {
        if (background != null) append("背景按此要求保留：$background。")
        else if (!options.transparent) append("用纯白底，主体和四周边缘留出完整空白，不画阴影或棋盘格，以便本地抠图。")
        if (source.originals.isNotEmpty()) append("${numbers(source.originals)}是指定原图，保留主体身份与外形特征。")
        if (design.customStyle) {
            if (design.style != null) append("${numbers(styleIndices)}只提供画风、线条、配色与质感，不复制其中的角色或动作。")
            if (design.stylePrompt.isNotBlank()) append("表情画风：${design.stylePrompt.trim()}。")
        } else if (styles.isNotEmpty()) {
            val fixed = styleIndices.take(source.styleCount)
            val moods = styleIndices.drop(source.styleCount)
            if (fixed.isNotEmpty()) append("${numbers(fixed)}是原生聊天表情，统一大圆脸、短粗手臂、厚爪和头身比例。忽略手势、问号与星星。")
            if (moods.isNotEmpty()) append("${numbers(moods)}只示范表情和动作的表现方式，不照搬姿势、道具或装饰符号。")
        }
        if (face != null) {
            append("角色以图${faceIndices.single()}为准，保持该角色的物种与标志性特征，不要照搬原生表情中的角色。")
        } else if (!source.selectedSubject) {
            append("默认画阿烈：灰褐色狼耳、棕色眼睛、奶白短眉、口鼻和胸腹，眉间与脸颊的疤痕位置和方向保持一致。")
        }
        if (!design.customStyle && !source.selectedStyle) {
            if (!hasPose) append("沿用原图的大圆脸、短粗手臂和厚爪，肩腹自然，身体只到腰部。")
            append("深褐蜡笔勾线、轻柔平涂、脸颊短排线和奶白贴纸描边。")
        }
        if (faces.isNotEmpty()) append("${numbers(faces)}只辅助核对五官和毛色分区，忽略其画风、身材比例、场景和服装。")
        if (!design.customStyle) append("指定其他角色或改图时保留指定主体，原生表情只提供画风和比例。")
        if (removeBackground) append("无场景。")
        if (!hasPose) {
            append("除非用户另有要求，单个角色居中、耳朵和双爪完整留边，最多两只手，少量情绪符号，无文字、不拼格。")
            append("重新设计动作，以下是这枚表情的具体要求：\n")
        } else {
            append("只画一枚完整贴纸，主体留边，无文字、不拼格。\n")
        }
    }
    val prompt = buildString {
        append(prefix)
        append(plan.action)
        if (poseIndex != null) append("\n图${poseIndex}仅供参考面部表情、动作姿势、人物大小及画面占位，不沿用其中的角色、画风、服饰或背景。")
        if (drawing.posePrompt.isNotBlank()) append("\n本次表情及构图以此补充为准：${drawing.posePrompt.trim()}")
    }
    return copy(
        prompt = prompt, references = refs, options = options, removeStickerBackground = removeBackground,
        estimatedCostFen = ImageOptions.estimatedCostFen(refs.size, options, plan.pricingModel),
    )
}
