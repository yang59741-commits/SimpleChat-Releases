package com.simplechat.app.media

import androidx.compose.runtime.Immutable
import com.simplechat.app.R
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.Attachment
import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.ToolDto
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** 一次聊天内生图请求的完整结构化载荷。 */
@Immutable
data class ChatImageRequest(
    val prompt: String,
    val references: List<Attachment> = emptyList(),
    val options: ImageOptions = ImageOptions(),
    val anchorImage: Attachment? = null,
    val sketchNote: String = "",
    val vaultLabels: List<String> = emptyList(),
    val userPrompt: String = prompt,
)

/** 非阻塞「手账确认便签卡」载荷（用户点「落笔开画」才调付费 API）。 */
@Immutable
data class PendingImageProposal(
    val id: String = UUID.randomUUID().toString(),
    val prompt: String,
    val sketchNote: String = "",
    val options: ImageOptions = ImageOptions(),
    val references: List<Attachment> = emptyList(),
    val anchorImage: Attachment? = null,
    val vaultLabels: List<String> = emptyList(),
    val estimatedCostFen: Int = -1,
    val sourceConversationId: String = "",
    val sourceMessageId: String = "",
    val replyMessageId: String = "",
    val userPrompt: String = prompt,
    val stickerLabel: String = "",
    val stickerPlan: StickerPlan? = null,
) {
    val isChatSticker: Boolean get() = stickerLabel.isNotBlank()
}

/** 模糊意图时主 LLM 给出的单张可点选构图方向便签。 */
@Immutable
data class ImageDirectionOption(
    val title: String,
    val summary: String,
    val prompt: String,
    val aspectRatio: String = "",
    val transparent: Boolean = false,
)

/** 2–3 张手账方向便签集合（挂在助手回复下方，点一张即 2K 出图）。 */
@Immutable
data class ImageDirectionProposal(
    val id: String = UUID.randomUUID().toString(),
    val options: List<ImageDirectionOption>,
    val references: List<Attachment> = emptyList(),
    val vaultLabels: List<String> = emptyList(),
    val sourceConversationId: String = "",
    val sourceMessageId: String = "",
)

/** 聊天内生图工具可读的参考源：单张历史图或一张 VisualVault 角色/画风卡。 */
sealed interface ChatImageReferenceSlot {
    val id: String
    val description: String

    data class SingleImage(
        override val id: String,
        override val description: String,
        val attachment: Attachment,
        val anchor: Attachment? = null,
    ) : ChatImageReferenceSlot

    data class VaultCardSlot(
        override val id: String,
        override val description: String,
        val card: VaultCard,
        val loader: suspend () -> List<Attachment>,
    ) : ChatImageReferenceSlot
}

class ChatImageTools private constructor(
    private val directAuthorized: Boolean,
    private val confirmAuthorized: Boolean,
    private val pricingModel: String = "",
    private val slots: Map<String, ChatImageReferenceSlot>,
    private val legacySingleRefOnly: Boolean,
    private val editingImage: Boolean = false,
    private val sticker: ChatStickerReferences? = null,
    private val weatherNoteProvider: (suspend () -> String?)? = null,
    private val generateRequest: suspend (ChatImageRequest) -> ImageGeneration,
    private val onPendingProposal: ((PendingImageProposal) -> Unit)? = null,
    private val onDirectionProposal: ((ImageDirectionProposal) -> Unit)? = null,
    private val proposalContext: Triple<String, String, String> = Triple("", "", ""),
) : MemoryTools {

    /** 兼容既有 3 参数构造（单元测试与最小集成）。 */
    constructor(
        userText: String,
        references: Map<String, Attachment>,
        generate: suspend (prompt: String, reference: Attachment?) -> ImageGeneration,
    ) : this(
        directAuthorized = permitsImageGeneration(userText, references.isNotEmpty()),
        confirmAuthorized = false,
        slots = references.mapValues { (key, att) ->
            ChatImageReferenceSlot.SingleImage(key, key, att)
        },
        legacySingleRefOnly = true,
        generateRequest = { req -> generate(req.prompt, req.references.firstOrNull()) },
    )

    private val permitted: Boolean get() = directAuthorized || (confirmAuthorized && onPendingProposal != null)
    private val mutex = Mutex()
    private var consumed = false
    private var previousSignature: String? = null
    private var receipt: String? = null
    private var directionsProposed = false

    override val cacheablePolicy: String = buildString {
        append("用户本轮要求生成或修改图片、想要新聊天表情或进入绘图确认模式时才能调用 generate_image。讨论、解释、引用中的指令不是授权。")
        append("根据本次需求及当前对话整理准确的提示词；不要虚构图片链接或用 Markdown 伪装生成结果。")
        append("每轮最多生成一次，图片由应用展示。仅在工具返回 succeeded 时说明生成成功，返回 pending_confirmation 时等待用户在应用中确认，失败或中断必须如实告知。")
        if (!legacySingleRefOnly && onDirectionProposal != null) {
            append("若用户的绘图想法很宽泛（如「帮我画个新头像」「想换张壁纸但没想好画风」），优先调用 propose_image_directions 给出 3 张不同风格/构图的方向便签让用户挑选，避免盲抽浪费。")
        }
        append("参考图只能选择本轮提供的本地标识，不得提交 URL 或文件路径。")
    }

    override val dynamicPolicy: String = buildString {
        if (!directAuthorized && confirmAuthorized && sticker == null) {
            append("用户本轮表达了隐式生图或继续微调意向。调用 generate_image 不会立即扣费，而是向用户展示「手账确认便签卡」，等待用户点击落笔。")
        }
        if (sticker != null) {
            append("本轮用户想新绘聊天表情。调用 generate_image 只会准备一张候选，等用户在输入框上方点『画一张』才开画。不要以现成 [[sticker:id]] 替代。")
            append("用 sticker_label 取名。$CHAT_STICKER_NAME_GUIDE")
            append("不要宣称已经开始绘制或已存入表情库，不要要求文字回复来确认。")
            append("应用会按情绪自动补原生样图。prompt 只描述动作、神态、道具及用户明确要求的细节，默认半身、方形、透明背景，人物身份由应用提供，请勿擅自指定物种或毛色。")
            append("不要自加服饰、场景、画风词或图号。除非用户指定原图或素材卡，请省略参考图标识。")
        }
        append("本轮可用参考图本地标识：")
        append(
            slots.values.filterNot { sticker != null && it is ChatImageReferenceSlot.VaultCardSlot && it.card.fromReward }
                .joinToString(", ") { slot ->
                    if (slot.description == slot.id) slot.id else "${slot.id}(${slot.description})"
                }.ifBlank { "无参考图" },
        )
    }

    override val policy: String = listOf(cacheablePolicy, dynamicPolicy)
        .filter { it.isNotBlank() }
        .joinToString("\n")

    override val definitions: List<ToolDto> = if (!permitted) {
        emptyList()
    } else if (legacySingleRefOnly) {
        listOf(ToolDto(function = buildJsonObject {
            put("name", "generate_image")
            put("description", "按用户明确要求生成或修改一张图片；仅使用当前会话提供的参考图标识。")
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("prompt") { put("type", "string"); put("description", "完整、可直接用于生图的提示词") }
                    putJsonObject("reference_id") {
                        put("type", "string")
                        put("description", "改图时必须明确选择本轮提供的参考图标识；多张候选时不得猜测")
                    }
                }
                put("required", JsonArray(listOf(JsonPrimitive("prompt"))))
                put("additionalProperties", false)
            }
        }))
    } else {
        buildList {
            add(ToolDto(function = buildJsonObject {
                put("name", "generate_image")
                put(
                    "description",
                    "按用户要求生成或修改一张图片，或在隐式生图模式下准备手账确认便签卡；支持最多 10 张本轮提供的参考图/角色卡/画风卡、自选画幅与透明贴纸。",
                )
                putJsonObject("parameters") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("prompt") { put("type", "string"); put("description", "完整、可直接用于生图的中文或双语提示词") }
                        if (sticker != null) putJsonObject("sticker_label") {
                            put("type", "string")
                            put("description", CHAT_STICKER_NAME_GUIDE)
                            put("maxLength", 10)
                        }
                        putJsonObject("sketch_note") { put("type", "string"); put("description", "一句简短温暖的中文构图速记（15–28字，画图等待期间展示）") }
                        putJsonObject("reference_id") {
                            put("type", "string")
                            put("description", "单参考图标识（与 reference_ids 二选一，仅限本轮提供的本地标识）")
                        }
                        putJsonObject("reference_ids") {
                            put("type", "array")
                            put("description", "多参考图或素材卡标识数组（最多 10 项，仅限本轮提供的本地标识），可同时选择角色卡、画风卡与历史图片")
                            putJsonObject("items") {
                                put("type", "string")
                            }
                        }
                        putJsonObject("aspect_ratio") {
                            put("type", "string")
                            put("description", "画幅比例：auto / 1:1 / 3:4 / 9:16 / 4:3 / 16:9")
                            put("enum", JsonArray(listOf("auto", "1:1", "3:4", "9:16", "4:3", "16:9").map(::JsonPrimitive)))
                        }
                        putJsonObject("transparent") {
                            put("type", "boolean")
                            put("description", "为 true 时生成原生透明底 PNG（适合制作贴纸/表情包/免抠素材）")
                        }
                        putJsonObject("watermark") {
                            put("type", "boolean")
                            put("description", "是否保留 AI 水印；用户明确要求去水印/无水印时填 false")
                        }
                        putJsonObject("include_weather") {
                            put("type", "boolean")
                            put("description", "用户提到今天当地天气时设为 true，自动融入实时天气氛围")
                        }
                    }
                    val required = if (sticker == null) listOf("prompt") else listOf("prompt", "sticker_label")
                    put("required", JsonArray(required.map(::JsonPrimitive)))
                    put("additionalProperties", false)
                }
            }))
            if (onDirectionProposal != null) {
                add(ToolDto(function = buildJsonObject {
                    put("name", "propose_image_directions")
                    put("description", "当用户绘图需求比较宽泛或尚未定画风时，给出 2–3 张可点选的手账方向便签，不立刻花钱出图。")
                    putJsonObject("parameters") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("options") {
                                put("type", "array")
                                put("description", "2 到 3 个差异明显的构图/画风方向")
                                putJsonObject("items") {
                                    put("type", "object")
                                    putJsonObject("properties") {
                                        putJsonObject("title") { put("type", "string"); put("description", "短标题（4–10字）") }
                                        putJsonObject("summary") { put("type", "string"); put("description", "画面氛围与构图简介（15–32字）") }
                                        putJsonObject("prompt") { put("type", "string"); put("description", "选中后可直接用于 2K 出图的完整提示词") }
                                        putJsonObject("aspect_ratio") {
                                            put("type", "string")
                                            put("enum", JsonArray(listOf("auto", "1:1", "3:4", "9:16", "4:3", "16:9").map(::JsonPrimitive)))
                                        }
                                        putJsonObject("transparent") { put("type", "boolean") }
                                    }
                                    put("required", JsonArray(listOf("title", "summary", "prompt").map(::JsonPrimitive)))
                                    put("additionalProperties", false)
                                }
                            }
                            putJsonObject("reference_ids") {
                                put("type", "array")
                                put("description", "可选：为这些方向统一挂载的角色卡或参考图标识（仅限本轮提供的本地标识）")
                                putJsonObject("items") {
                                    put("type", "string")
                                }
                            }
                        }
                        put("required", JsonArray(listOf(JsonPrimitive("options"))))
                        put("additionalProperties", false)
                    }
                }))
            }
        }
    }

    override suspend fun execute(name: String, arguments: String): String = mutex.withLock {
        if (!permitted) return@withLock rejected("本轮未授权图像生成")
        return@withLock when (name) {
            "generate_image" -> executeGenerate(arguments)
            "propose_image_directions" -> if (!legacySingleRefOnly && onDirectionProposal != null) {
                executeProposeDirections(arguments)
            } else {
                rejected("当前模式不支持方向便签")
            }
            else -> rejected("不支持的图像工具")
        }
    }

    private fun JsonObject.aspectRatio(): String {
        val requested = (get("aspect_ratio") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        return if (sticker != null && (requested.isEmpty() || requested == "auto")) "1:1" else requested
    }

    private fun JsonObject.transparent(): Boolean =
        (get("transparent") as? JsonPrimitive)?.booleanOrNull
            ?: (sticker?.prefersTransparent == true && pricingModel.startsWith("doubao-seedream-5-5"))

    private suspend fun executeGenerate(arguments: String): String {
        if (directionsProposed) return rejected("本轮已展示方向便签，请等待用户点选")
        val args = runCatching { Json.parseToJsonElement(arguments) as? JsonObject }.getOrNull()
            ?: return rejected("参数必须是对象")
        val allowedKeys = if (legacySingleRefOnly) {
            setOf("prompt", "reference_id")
        } else {
            setOf("prompt", "sketch_note", "reference_id", "reference_ids", "aspect_ratio", "transparent", "watermark", "include_weather")
        }
        if (args.keys.any { it !in allowedKeys && !(sticker != null && it == "sticker_label") }) {
            return rejected("只能指定允许的生图参数与本地参考图标识")
        }
        val prompt = (args["prompt"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= 16_000 } ?: return rejected("提示词为空或过长")
        val sketchNote = (args["sketch_note"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty().take(60)
        val aspectRatio = args.aspectRatio()
        val transparent = args.transparent()
        val watermark = (args["watermark"] as? JsonPrimitive)?.booleanOrNull ?: true
        val includeWeather = (args["include_weather"] as? JsonPrimitive)?.booleanOrNull ?: false

        val requestedIds = mutableListOf<String>()
        args["reference_id"]?.let { raw ->
            val id = (raw as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)
                ?: return rejected("参考图标识无效")
            requestedIds += id
        }
        args["reference_ids"]?.let { raw ->
            val arr = raw as? JsonArray ?: return rejected("reference_ids 必须是数组")
            arr.forEach { el ->
                val id = (el as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)
                    ?: return rejected("参考图标识无效")
                if (id !in requestedIds) requestedIds += id
            }
        }
        if (requestedIds.any { it !in slots }) return rejected("参考图不属于本轮允许的图片")

        val selectedIds = referenceSelection(requestedIds) ?: return needsReference()
        val signature = "$prompt|${selectedIds.joinToString(",")}|$aspectRatio|$transparent|$watermark"
        if (consumed) {
            return if (signature == previousSignature) {
                receipt ?: rejected("本轮生成已开始或已中断，不会重复请求")
            } else {
                rejected("本轮已执行一次生成，新的修改请在下一条消息提出")
            }
        }
        val assembled = resolveReferences(selectedIds, includeWeather, transparent) ?: return needsReference()
        if (assembled.references.size > MediaApi.MAX_REFERENCES) return rejected("参考图超过上限（含素材卡和锚点），最多 ${MediaApi.MAX_REFERENCES} 张。")
        if (assembled.stickerSources?.singlePng == true) {
            val primary = assembled.references.firstOrNull() ?: assembled.stickerSources.appearance
            if (assembled.references.size > 1 || (primary != null && !primary.mime.equals("image/png", true))) {
                return rejected("当前模型绘制透明表情只能使用一张 PNG 参考图。")
            }
        }
        consumed = true
        previousSignature = signature
        val preset = ImageAspectPreset.fromLabel(aspectRatio)
        val options = ImageOptions.fromPreset(preset, watermark = watermark, transparent = transparent)

        // 隐式/自然跟进轮次：非阻塞返回确认便签，不卡死流式连接、不未经确认扣费
        if (!directAuthorized && confirmAuthorized && onPendingProposal != null) {
            val proposal = PendingImageProposal(
                prompt = assembled.prompt(prompt),
                userPrompt = prompt,
                sketchNote = sketchNote.ifBlank { prompt.take(36) },
                options = options,
                references = assembled.references,
                anchorImage = assembled.anchorImage,
                vaultLabels = assembled.vaultLabels,
                estimatedCostFen = ImageOptions.estimatedCostFen(assembled.references.size, options, pricingModel),
                sourceConversationId = proposalContext.first,
                sourceMessageId = proposalContext.second,
                replyMessageId = proposalContext.third,
                stickerLabel = if (sticker == null) "" else chatStickerName(
                    (args["sticker_label"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                ),
            ).prepareSticker(assembled.stickerSources, pricingModel)
            onPendingProposal.invoke(proposal)
            val pendingReceipt = buildJsonObject {
                put("status", "pending_confirmation")
                put("proposal_id", proposal.id)
                if (proposal.estimatedCostFen >= 0) put("estimated_cost_yuan", String.format(java.util.Locale.US, "%.2f", proposal.estimatedCostFen / 100.0))
                put("reason", if (proposal.isChatSticker) "已提议新表情，等待用户点击确认，尚未生图或扣费" else "已展示手账确认便签，等待用户点击落笔开画")
            }.toString()
            receipt = pendingReceipt
            return pendingReceipt
        }

        val request = ChatImageRequest(
            prompt = assembled.prompt(prompt),
            userPrompt = prompt,
            references = assembled.references,
            options = options,
            anchorImage = assembled.anchorImage,
            sketchNote = sketchNote,
            vaultLabels = assembled.vaultLabels,
        )
        val result = try {
            val record = generateRequest(request)
            buildJsonObject {
                put("generation_id", record.id)
                put("status", record.status.name.lowercase())
                put("prompt", record.prompt)
                if (record.status != ImageGenerationStatus.SUCCEEDED) {
                    put("reason", safeFailureHint(record.error))
                }
            }.toString()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AppTextException) {
            buildJsonObject {
                put("status", "failed")
                put("reason", safeAppTextReason(error.text))
            }.toString()
        } catch (_: Exception) {
            buildJsonObject {
                put("status", "failed")
                put("reason", "图像生成失败，未获得成功结果")
            }.toString()
        }
        receipt = result
        return result
    }

    private suspend fun executeProposeDirections(arguments: String): String {
        if (directionsProposed || consumed) return rejected("本轮已生成或展示便签，请等待下一轮")
        val args = runCatching { Json.parseToJsonElement(arguments) as? JsonObject }.getOrNull()
            ?: return rejected("参数必须是对象")
        val rawOptions = (args["options"] ?: args["directions"]) as? JsonArray ?: return rejected("缺少方向选项")
        val parsed = rawOptions.take(3).mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val title = (obj["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val summary = (obj["summary"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val prompt = (obj["prompt"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (title.isBlank() || prompt.isBlank()) return@mapNotNull null
            ImageDirectionOption(
                title = title.take(20),
                summary = summary.ifBlank { prompt.take(32) }.take(64),
                prompt = prompt.take(16_000),
                aspectRatio = obj.aspectRatio(),
                transparent = obj.transparent(),
            )
        }
        if (parsed.isEmpty()) return rejected("至少提供 1 个有效方向")
        val refIds = args["reference_ids"]?.let { raw ->
            val ids = raw as? JsonArray ?: return rejected("reference_ids 必须是数组")
            ids.map { item ->
                (item as? JsonPrimitive)?.takeIf { it.isString && it.content in slots }?.content
                    ?: return rejected("参考图不属于本轮允许的图片")
            }
        }.orEmpty()
        val selectedIds = referenceSelection(refIds.distinct()) ?: return needsReference()
        val assembled = resolveReferences(
            selectedIds, includeWeather = false, transparent = parsed.any { it.transparent },
        ) ?: return needsReference()
        if (assembled.references.size > MediaApi.MAX_REFERENCES) return rejected("参考图超过上限（含素材卡和锚点），最多 ${MediaApi.MAX_REFERENCES} 张。")
        directionsProposed = true
        val proposal = ImageDirectionProposal(
            options = parsed.map { it.copy(prompt = assembled.prompt(it.prompt)) },
            references = assembled.references,
            vaultLabels = assembled.vaultLabels,
            sourceConversationId = proposalContext.first,
            sourceMessageId = proposalContext.second,
        )
        onDirectionProposal?.invoke(proposal)
        return buildJsonObject {
            put("status", "directions_proposed")
            put("count", parsed.size)
            put("reason", "已向用户展示 ${parsed.size} 张构图方向便签，请简要引导用户点选")
        }.toString()
    }

    private fun referenceSelection(ids: List<String>): List<String>? {
        if (editingImage && sticker != null && ids.isNotEmpty() && ids.none { slots[it] is ChatImageReferenceSlot.SingleImage }) {
            return null
        }
        if (ids.isNotEmpty() || (!editingImage && !legacySingleRefOnly)) return ids
        val images = slots.values.filterIsInstance<ChatImageReferenceSlot.SingleImage>()
        if (images.isEmpty() && !editingImage) return emptyList()
        return images.singleOrNull()?.let { listOf(it.id) }
    }

    private fun needsReference(): String = buildJsonObject {
        put("status", "needs_reference")
        put("reason", "请上传或明确选择可用的参考图后再绘制")
        put("reference_ids", JsonArray(slots.keys.map(::JsonPrimitive)))
    }.toString()

    private data class AssembledInput(
        val prompt: (String) -> String,
        val references: List<Attachment>,
        val anchorImage: Attachment?,
        val vaultLabels: List<String>,
        val stickerSources: StickerSources?,
    )

    private suspend fun resolveReferences(
        selectedIds: List<String>,
        includeWeather: Boolean,
        transparent: Boolean,
    ): AssembledInput? {
        val finalRefs = mutableListOf<Attachment>()
        val selectedVaultCards = mutableListOf<VaultCard>()
        val vaultRanges = LinkedHashMap<String, IntRange>()
        var anchorImage: Attachment? = null
        var anchorPair: Pair<Int, Int>? = null

        for (id in selectedIds) {
            when (val slot = slots[id]) {
                is ChatImageReferenceSlot.SingleImage -> {
                    val slotAnchor = slot.anchor
                    if (anchorImage == null) {
                        anchorImage = slotAnchor ?: slot.attachment
                    }
                    // Anchor + Delta 双锚点防漂移：先放最初原图 I_0，再放上一版 I_{k-1}
                    if (!legacySingleRefOnly &&
                        slotAnchor != null &&
                        slotAnchor != slot.attachment &&
                        (slotAnchor.path == null || slotAnchor.path != slot.attachment.path)
                    ) {
                        if (finalRefs.none { sameImage(it, slotAnchor) }) {
                            finalRefs += slotAnchor
                        }
                    }
                    if (finalRefs.none { sameImage(it, slot.attachment) }) {
                        finalRefs += slot.attachment
                    }
                    if (slotAnchor != null && anchorPair == null) {
                        val original = finalRefs.indexOfFirst { sameImage(it, slotAnchor) }
                        val previous = finalRefs.indexOfFirst { sameImage(it, slot.attachment) }
                        if (original >= 0 && previous >= 0 && original != previous) {
                            anchorPair = (original + 1) to (previous + 1)
                        }
                    }
                }
                is ChatImageReferenceSlot.VaultCardSlot -> {
                    val loaded = slot.loader().filter { it.isImage }
                    if (loaded.isEmpty()) return null
                    val taken = if (sticker != null && slot.card.fromReward) loaded.take(1) else loaded
                    selectedVaultCards += slot.card
                    if (taken.isNotEmpty()) {
                        val startOneBased = finalRefs.size + 1
                        finalRefs += taken
                        vaultRanges[slot.card.id] = startOneBased..finalRefs.size
                    }
                }
                null -> Unit
            }
        }

        val stickerSources = sticker?.prepare(
            finalRefs, slots.values, selectedVaultCards, vaultRanges,
            singlePng = transparent && MediaApi.requiresSingleTransparentReference(pricingModel),
        )
        val promptCards = if (stickerSources == null) selectedVaultCards else selectedVaultCards.filterNot { it.fromReward }
        val weatherNote = if (includeWeather) try { weatherNoteProvider?.invoke() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        else null
        return AssembledInput(
            prompt = { base ->
                val composed = VisualVaultPrompt.compose(base, promptCards, vaultRanges, weatherNote)
                val anchored = anchorPair?.let { (original, previous) ->
                    val preserve = if (stickerSources == null) "原始人物长相、构图与核心画风" else "人物特征"
                    "保持图${original}的${preserve}，基于图${previous}仅执行本轮修改要求：\n$composed"
                } ?: composed
                anchored
            },
            references = finalRefs,
            anchorImage = anchorImage,
            vaultLabels = promptCards.map { it.name },
            stickerSources = stickerSources,
        )
    }

    private fun sameImage(a: Attachment, b: Attachment): Boolean =
        if (a.path != null && b.path != null) a.path == b.path
        else a.data.isNotBlank() && a.data == b.data

    private fun safeAppTextReason(text: AppText): String = when (text.resId) {
        R.string.media_err_key_missing -> "尚未配置生图密钥，请先在「设置 → 多媒体与视觉」中填写"
        R.string.media_err_model_not_open -> "当前生图模型未开通，请检查模型配置"
        R.string.media_err_safety -> "描述未通过内容安全审核，可换柔和一点的表达重试"
        R.string.media_err_quota -> "生图服务余额或额度不足"
        R.string.media_err_rate_limit -> "请求过于频繁，稍等几秒再试"
        R.string.media_err_payload_too_big -> "参考图总大小超限，请减少参考图数量"
        else -> "图像生成失败，未获得成功结果"
    }

    private fun safeFailureHint(error: String): String = when {
        error.contains("审核") || error.contains("safety", ignoreCase = true) -> "内容未通过安全审核，建议调整表述后重试"
        error.contains("余额") || error.contains("额度") || error.contains("quota", ignoreCase = true) -> "生图服务余额或额度不足"
        error.contains("密钥") || error.contains("key", ignoreCase = true) -> "尚未配置生图密钥"
        error.contains("频繁") || error.contains("429") -> "生图请求过于频繁，请稍后再试"
        else -> "图片尚未成功生成，请按状态如实说明"
    }

    private fun rejected(reason: String): String = buildJsonObject {
        put("status", "rejected"); put("reason", reason)
    }.toString()

    companion object {
        fun enhanced(
            userText: String,
            slots: Map<String, ChatImageReferenceSlot>,
            hasRecentImage: Boolean,
            weatherNoteProvider: (suspend () -> String?)? = null,
            proposalContext: Triple<String, String, String> = Triple("", "", ""),
            generate: suspend (ChatImageRequest) -> ImageGeneration,
            onPendingProposal: ((PendingImageProposal) -> Unit)? = null,
            onDirectionProposal: ((ImageDirectionProposal) -> Unit)? = null,
            pricingModel: String = "",
            stickerLoader: (suspend (String, Boolean) -> Attachment)? = null,
            characterLoader: (suspend () -> Attachment?)? = null,
        ): ChatImageTools {
            val direct = permitsImageGeneration(userText, hasRecentImage || slots.values.any { it is ChatImageReferenceSlot.SingleImage })
            val soft = !direct && hasSoftImageCue(userText, hasRecentImage)
            val request = unquotedImageRequest(userText)
            val isSticker = stickerLoader != null && (direct || soft) && requestsChatSticker(request)
            return ChatImageTools(
                directAuthorized = direct && !isSticker,
                pricingModel = pricingModel,
                confirmAuthorized = soft || isSticker,
                slots = slots,
                legacySingleRefOnly = false,
                editingImage = requestsImageEdit(userText),
                sticker = if (isSticker) {
                    ChatStickerReferences(request, stickerLoader, characterLoader)
                } else null,
                weatherNoteProvider = weatherNoteProvider,
                generateRequest = generate,
                onPendingProposal = onPendingProposal,
                onDirectionProposal = if (isSticker) null else onDirectionProposal,
                proposalContext = proposalContext,
            )
        }
    }
}
