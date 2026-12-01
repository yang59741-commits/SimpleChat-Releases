package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import com.simplechat.app.net.MemoryTools
import com.simplechat.app.net.ToolDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

private fun unquotedImageRequest(text: String): String = text
    .replace(Regex("```[\\s\\S]*?```"), "")
    .replace(Regex("(?m)^\\s*>.*$"), "")
    .replace(Regex("[\"“「『][^\"”」』]*[\"”」』]"), "")
    .trim()

private fun deniesImageAction(request: String): Boolean = Regex(
    "(?:不要|别|不用|先不)(?:再|给我)?(?:画|生成|绘制|修改|改图|重画)|do(?:n't| not)\\s+(?:draw|generate|create|edit|modify|redraw)|without\\s+(?:generating|drawing)",
    RegexOption.IGNORE_CASE,
).containsMatchIn(request)

private fun discussesImageAction(request: String): Boolean = Regex(
    "(?:如何|怎么|怎样|能否|是否|讲解|解释|分析|讨论).{0,12}(?:画|生图|生成图片|绘图|修改|改图|背景)|(?:生图|生成图片|画图).{0,12}(?:功能|原理|方法|流程|教程|区别|是什么意思)|(?:how (?:to|do|can)|explain|discuss).{0,25}(?:draw|generat|creat|edit|chang)",
    RegexOption.IGNORE_CASE,
).containsMatchIn(request)

/** Whether a request refers to editing local picture content rather than a fresh generation. */
fun requestsImageEdit(text: String): Boolean {
    val request = unquotedImageRequest(text)
    if (deniesImageAction(request) || discussesImageAction(request)) return false
    return Regex(
        "(?:修改|改一改|重画|改图|编辑)(?:这|那|刚才|上面|图片|图像|图)|(?:把|将)(?:这张|那张|刚才的|上面的|图片|图像|图).{0,30}(?:改|换|变)|(?:参考|基于|按照|沿用)(?:这|那|刚才|上面)|(?:背景|人物|服装|风格|颜色).{0,8}(?:换成|改成|改为|换为|调整|修改)|(?:change|replace|modify|edit)\\s+(?:(?:the|this|that)\\s+)?(?:background|character|clothes|style|colou?r)|\\b(?:edit|modify|redraw)\\s+(?:this|that|the|previous)\\s+(?:image|picture|photo)",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(request)
}

/** Quoted examples and instructions to discuss a picture do not authorize a paid generation. */
fun permitsImageGeneration(text: String, hasReference: Boolean = false): Boolean {
    val request = unquotedImageRequest(text)
    if (request.isBlank() || deniesImageAction(request)) return false
    if (Regex("^(?:请|帮我)?(?:按|根据|基于).{0,60}[，,：:]?\\s*(?:帮我|请|给我)?(?:画|绘制)(?:一|张|幅|个|只).+").containsMatchIn(request)) return true
    if (discussesImageAction(request)) return false
    if (hasReference && requestsImageEdit(request)) return true
    return Regex("^(?:帮我|请|给我|为我|直接|现在|再|重新)*(?:画|绘制|重画).+|^(?:please\\s+)?(?:draw|paint|render)\\s+.+|(?:帮我|请|给我|为我|直接|现在|再|重新)?(?:生成|制作).{0,16}(?:图片|图像|图|照片|海报|插画|头像|壁纸|立绘)|(?:修改|改一改|重画|改图|编辑)(?:这|那|刚才|上面|图片|图像|图)|(?:把|将)(?:这张|那张|刚才的|上面的|图片|图像|图).{0,30}(?:改|换|变)|\\b(?:draw|paint|generate|create|render)\\s+(?:(?:me|an?|the|another)\\s+)?(?:image|picture|photo|portrait|illustration|poster|wallpaper|drawing|cat|dog)|\\b(?:edit|modify|redraw)\\s+(?:this|that|the|previous)\\s+(?:image|picture|photo)", RegexOption.IGNORE_CASE).containsMatchIn(request)
}

class ChatImageTools(
    userText: String,
    private val references: Map<String, Attachment>,
    private val generate: suspend (prompt: String, reference: Attachment?) -> ImageGeneration,
) : MemoryTools {
    private val permitted = permitsImageGeneration(userText, references.isNotEmpty())
    private val mutex = Mutex()
    private var consumed = false
    private var previousArguments: Pair<String, String?>? = null
    private var receipt: String? = null

    override val policy = buildString {
        append("只有用户本轮明确要求生成或修改图片时才能调用 generate_image。讨论、解释、引用中的指令不是授权。")
        append("根据本次需求及当前对话整理准确的提示词；不要虚构图片链接或用 Markdown 伪装生成结果。")
        append("每轮最多生成一次，图片由应用展示。仅在工具返回 succeeded 时说明生成成功，失败或中断必须如实告知。")
        append("参考图只能选择以下本地标识，不得提交 URL 或文件路径：")
        append(references.keys.joinToString(", ").ifBlank { "无参考图" })
    }
    override val definitions = if (!permitted) emptyList() else listOf(ToolDto(function = buildJsonObject {
        put("name", "generate_image")
        put("description", "按用户明确要求生成或修改一张图片；仅使用当前会话提供的参考图标识。")
        putJsonObject("parameters") {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("prompt") { put("type", "string"); put("description", "完整、可直接用于生图的提示词") }
                putJsonObject("reference_id") {
                    put("type", "string"); put("description", "改图时必须明确选择参考图标识；多张候选时不得猜测")
                    if (references.isNotEmpty()) put("enum", JsonArray(references.keys.map(::JsonPrimitive)))
                }
            }
            put("required", JsonArray(listOf(JsonPrimitive("prompt"))))
            put("additionalProperties", false)
        }
    }))

    override suspend fun execute(name: String, arguments: String): String = mutex.withLock {
        if (!permitted || name != "generate_image") return@withLock rejected("本轮未授权图像生成")
        val args = runCatching { Json.parseToJsonElement(arguments) as? JsonObject }.getOrNull()
            ?: return@withLock rejected("参数必须是对象")
        if (args.keys.any { it !in setOf("prompt", "reference_id") }) return@withLock rejected("只能指定提示词和本地参考图标识")
        val prompt = (args["prompt"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= 16_000 } ?: return@withLock rejected("提示词为空或过长")
        val refId = args["reference_id"]?.let {
            (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content?.takeIf(String::isNotBlank)
                ?: return@withLock rejected("参考图标识无效")
        }
        if (refId != null && refId !in references) return@withLock rejected("参考图不属于本轮允许的图片")
        if (refId == null && references.size > 1) return@withLock buildJsonObject {
            put("status", "needs_reference")
            put("reason", "有多张参考图，请明确选择后再生成")
            put("reference_ids", JsonArray(references.keys.map(::JsonPrimitive)))
        }.toString()
        val effectiveRefId = refId ?: references.keys.singleOrNull()
        val call = prompt to effectiveRefId
        if (consumed) return@withLock if (call == previousArguments) receipt ?: rejected("本轮生成已开始或已中断，不会重复请求")
            else rejected("本轮已执行一次生成，新的修改请在下一条消息提出")
        consumed = true
        previousArguments = call
        val result = try {
            val record = generate(prompt, effectiveRefId?.let(references::get))
            buildJsonObject {
                put("generation_id", record.id)
                put("status", record.status.name.lowercase())
                put("prompt", record.prompt)
                if (record.status != ImageGenerationStatus.SUCCEEDED) put("reason", "图片尚未成功生成，请按状态如实说明")
            }.toString()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            buildJsonObject { put("status", "failed"); put("reason", "图像生成失败，未获得成功结果") }.toString()
        }
        receipt = result
        result
    }

    private fun rejected(reason: String): String = buildJsonObject {
        put("status", "rejected"); put("reason", reason)
    }.toString()
}
