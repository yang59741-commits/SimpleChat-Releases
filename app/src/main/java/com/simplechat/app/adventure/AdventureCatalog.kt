package com.simplechat.app.adventure

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 奇遇剧本目录、导入导出解析器与「一句话脑洞生成微剧本」提示词。
 */
internal object AdventureCatalog {
    val builtInStories: List<AdventureBlueprint> = listOf(YiHuiStory.blueprint)

    // 旧 ID 只在解析存档时可用，不能混进书架、随机抽取和新开局。
    private val builtInById: Map<String, AdventureBlueprint> =
        (builtInStories + AdventureLegacyStories.stories).associateBy { it.id }

    fun builtInById(id: String): AdventureBlueprint? = builtInById[id]

    fun legacyCloudStory(): AdventureBlueprint =
        builtInById.getValue(AdventureBlueprint.LEGACY_CLOUD_ID)

    fun matchesForTitle(title: String, customStories: List<AdventureBlueprint>) =
        (builtInById.values + customStories).filter { it.title == title }

    fun resolveForTitle(title: String?, customStories: List<AdventureBlueprint>): AdventureBlueprint {
        val clean = title?.trim().orEmpty()
        if (clean.isNotEmpty()) {
            matchesForTitle(clean, customStories).firstOrNull()?.let { return it }
        }
        return legacyCloudStory()
    }

    /** 导出标准单剧本 JSON，便于用户分享或修改后重新导入。 */
    fun exportJson(blueprint: AdventureBlueprint): String =
        AdventureJson.encodeToString(
            AdventureBlueprint.serializer(),
            blueprint.copy(
                builtIn = false, coverArtId = null, customCoverFile = null,
                nodes = blueprint.nodes.ifEmpty { AdventureBlueprint.defaultDiamondNodes(blueprint.title) },
            ),
        )

    /** 导出空白可填写的模板 JSON（内置注释式示例值，直接改字段即可导入）。 */
    fun sampleTemplateJson(): String = exportJson(
        AdventureBlueprint(
            id = "",
            genre = AdventureGenre.CUSTOM,
            genreLabel = "脑洞",
            title = "示例剧本标题",
            hook = "用一句话概括这个故事最抓人的核心脑洞。",
            background = "100～300 字故事背景：交代世界设定、你与同行者如何卷入其中，以及眼下最直观的反差。",
            goal = "你们在这次奇遇里最初想弄清或完成的目标。",
            firstStepExample = "“先看看四周，我们从哪里查起？”",
            npcs = listOf(AdventureNpc("老陈", "名字简单、性格鲜明的路人或关键配角")),
            scenes = listOf("开场地点", "探索场景一", "核心高潮地点"),
            nodes = AdventureBlueprint.defaultDiamondNodes("示例剧本标题"),
            turns = AdventureBlueprint.DEFAULT_TURNS,
            estimatedMinutes = "15～30 分钟",
            homeTitle = "从《示例剧本标题》回来以后",
            ticketFooter = "翻到这一页，又想起了那场奇妙的冒险。",
        ),
    )

    /**
     * 导入用户自定义剧本：支持
     * 1. 标准 `AdventureBlueprint` 单对象 JSON；
     * 2. JSON 数组（一次导入多本）；
     * 3. 轻量 Markdown 结构化文本（`# 书名` + `题材：` / `背景：` / `NPC：` / `场景：` / `分支：` / `核心事件：` / `结局：`）。
     */
    fun parseImported(raw: String): List<AdventureBlueprint> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val unwrapped = trimmed
            .removePrefix("```json")
            .removePrefix("```markdown")
            .removePrefix("```md")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (unwrapped.startsWith("{") || unwrapped.startsWith("[")) {
            return parseJsonBlueprints(unwrapped)
        }
        return listOfNotNull(parseMarkdownBlueprint(unwrapped))
    }

    private fun parseJsonBlueprints(raw: String): List<AdventureBlueprint> {
        val element = runCatching { AdventureJson.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        val objects = when (element) {
            is JsonObject -> listOf(element)
            is JsonArray -> element.mapNotNull { it as? JsonObject }
            else -> emptyList()
        }
        return objects.mapNotNull { obj ->
            val direct = runCatching {
                AdventureJson.decodeFromJsonElement(AdventureBlueprint.serializer(), obj)
            }.getOrNull()
            val parsed = direct ?: decodeLooseObject(obj)
            if (parsed == null || ("nodes" in obj && parsed.nodes.isEmpty())) return@mapNotNull null
            sanitizeImported(parsed)
        }
    }

    private fun decodeLooseObject(obj: JsonObject): AdventureBlueprint? {
        fun str(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
            (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        }.orEmpty()

        val title = str("title", "name", "故事名称", "书名")
        val background = str("background", "故事背景", "背景")
        if (title.isBlank() || background.isBlank()) return null

        val genreText = str("genreLabel", "genre", "题材")
        val genre = matchGenre(genreText)
        val hook = str("hook", "核心脑洞", "脑洞").ifEmpty { background.take(60) }
        val goal = str("goal", "目标").ifEmpty { "一起探索《$title》并走出属于你们的结局。" }
        val npcs = (obj["npcs"] ?: obj["NPC"])?.let { el ->
            (el as? JsonArray)?.mapNotNull { item ->
                when (item) {
                    is JsonObject -> {
                        val n = (item["name"] as? JsonPrimitive)?.content?.trim().orEmpty()
                        val r = (item["role"] as? JsonPrimitive)?.content?.trim().orEmpty()
                        if (n.isNotEmpty()) AdventureNpc(n, r) else null
                    }
                    is JsonPrimitive -> parseNpcLine(item.content)
                    else -> null
                }
            }
        }.orEmpty()
        val scenes = (obj["scenes"] ?: obj["主要场景"])?.let { el ->
            (el as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty) }
        }.orEmpty()
        // 简写允许省略 nodes，显式给出的节点必须全部能解析，不能丢掉坏节点后补默认剧情。
        val nodes = (obj["nodes"] as? JsonArray)?.map { item ->
            try {
                AdventureJson.decodeFromJsonElement(AdventureNodeDef.serializer(), item)
            } catch (_: IllegalArgumentException) {
                return null
            }
        }.orEmpty()

        return AdventureBlueprint(
            id = str("id"),
            genre = genre,
            genreLabel = genreText.ifEmpty { genre.defaultLabel },
            title = title,
            hook = hook,
            background = background,
            goal = goal,
            firstStepExample = str("firstStepExample", "开场示例"),
            npcs = npcs,
            scenes = scenes,
            nodes = nodes,
            turns = (obj["turns"] as? JsonPrimitive)?.content?.toIntOrNull() ?: AdventureBlueprint.DEFAULT_TURNS,
            homeTitle = str("homeTitle"),
            ticketFooter = str("ticketFooter"),
        )
    }

    private fun parseMarkdownBlueprint(text: String): AdventureBlueprint? {
        var title = ""
        var genreLabel = ""
        var hook = ""
        val background = StringBuilder()
        var goal = ""
        val npcs = mutableListOf<AdventureNpc>()
        val scenes = mutableListOf<String>()
        val branches = mutableListOf<Pair<String, String>>()
        var coreTitle = "核心事件"
        var coreSummary = ""
        val endings = mutableListOf<Triple<String, String, Boolean>>()

        var section = ""
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("# ") && title.isEmpty()) {
                title = line.removePrefix("# ").trim().removeSurrounding("《", "》")
                continue
            }
            val cleaned = line.removePrefix("## ").removePrefix("### ").removePrefix("- ").removePrefix("* ").trim()
            fun splitField(vararg prefixes: String): String? = prefixes.firstNotNullOfOrNull { p ->
                when {
                    cleaned.startsWith("$p：") -> cleaned.removePrefix("$p：").trim()
                    cleaned.startsWith("$p:") -> cleaned.removePrefix("$p:").trim()
                    cleaned == p -> ""
                    else -> null
                }
            }
            splitField("书名", "故事名称", "标题")?.let { if (it.isNotEmpty()) title = it.removeSurrounding("《", "》"); section = ""; continue }
            splitField("题材", "类型")?.let { if (it.isNotEmpty()) genreLabel = it; section = ""; continue }
            splitField("脑洞", "核心脑洞", "一句话简介")?.let { if (it.isNotEmpty()) hook = it; section = "hook"; continue }
            splitField("故事背景", "背景")?.let { if (it.isNotEmpty()) background.appendLine(it); section = "bg"; continue }
            splitField("目标", "共同目标")?.let { if (it.isNotEmpty()) goal = it; section = ""; continue }
            splitField("登场 NPC", "登场NPC", "NPC", "人物")?.let { if (it.isNotEmpty()) parseNpcLine(it)?.let(npcs::add); section = "npc"; continue }
            splitField("主要场景", "场景")?.let { if (it.isNotEmpty()) scenes += it.split("、", "，", ",").map(String::trim).filter(String::isNotEmpty); section = "scene"; continue }
            splitField("关键分支", "分支")?.let { if (it.isNotEmpty()) parseTitledPair(it)?.let(branches::add); section = "branch"; continue }
            splitField("核心事件")?.let {
                if (it.isNotEmpty()) {
                    val p = parseTitledPair(it)
                    if (p != null) { coreTitle = p.first; coreSummary = p.second } else coreSummary = it
                }
                section = "core"; continue
            }
            splitField("故事结局", "结局")?.let { if (it.isNotEmpty()) parseEndingLine(it)?.let(endings::add); section = "ending"; continue }

            when (section) {
                "bg" -> background.appendLine(cleaned)
                "hook" -> if (hook.isEmpty()) hook = cleaned
                "npc" -> parseNpcLine(cleaned)?.let(npcs::add)
                "scene" -> scenes += cleaned
                "branch" -> parseTitledPair(cleaned)?.let(branches::add)
                "core" -> coreSummary = if (coreSummary.isEmpty()) cleaned else "$coreSummary $cleaned"
                "ending" -> parseEndingLine(cleaned)?.let(endings::add)
            }
        }
        if (title.isBlank() || background.isBlank()) return null

        val branchDefs = if (branches.isNotEmpty()) {
            branches.take(3).mapIndexed { idx, (bTitle, bDesc) ->
                AdventureNodeDef(
                    id = "branch_${'a' + idx}",
                    kind = AdventureNodeKind.BRANCH,
                    title = bTitle,
                    summary = bDesc.ifEmpty { bTitle },
                    parentIds = listOf("explore"),
                )
            }
        } else {
            AdventureBlueprint.defaultDiamondNodes(title).filter { it.kind == AdventureNodeKind.BRANCH }
        }
        val branchIds = branchDefs.map { it.id }
        val endingDefs = if (endings.isNotEmpty()) {
            var hiddenCount = 0
            var normalCount = 0
            endings.take(4).map { (eTitle, eDesc, hidden) ->
                val nodeId = if (hidden) {
                    hiddenCount++
                    if (hiddenCount == 1) "ending_hidden" else "ending_hidden_$hiddenCount"
                } else {
                    val suffix = ('a' + normalCount).also { normalCount++ }
                    "ending_$suffix"
                }
                AdventureNodeDef(
                    id = nodeId,
                    kind = AdventureNodeKind.ENDING,
                    title = eTitle,
                    summary = eDesc.ifEmpty { eTitle },
                    parentIds = listOf("core_event"),
                    isHidden = hidden,
                )
            }
        } else {
            AdventureBlueprint.defaultDiamondNodes(title).filter { it.kind == AdventureNodeKind.ENDING }
        }
        val nodes = buildList {
            add(AdventureNodeDef("opening", AdventureNodeKind.OPENING, "故事开端", "踏入《$title》的异样瞬间"))
            add(AdventureNodeDef("explore", AdventureNodeKind.EXPLORE, "初次探索", "观察周围并发现第一批线索", parentIds = listOf("opening")))
            addAll(branchDefs)
            add(AdventureNodeDef("core_event", AdventureNodeKind.CORE_EVENT, coreTitle, coreSummary.ifEmpty { "前期线索汇合的高潮转折" }, parentIds = branchIds))
            addAll(endingDefs)
        }
        val genre = matchGenre(genreLabel)
        return sanitizeImported(
            AdventureBlueprint(
                id = "",
                genre = genre,
                genreLabel = genreLabel.ifEmpty { genre.defaultLabel },
                title = title,
                hook = hook.ifEmpty { background.toString().trim().take(60) },
                background = background.toString().trim(),
                goal = goal,
                npcs = npcs,
                scenes = scenes,
                nodes = nodes,
            ),
        )
    }

    private fun parseNpcLine(raw: String): AdventureNpc? {
        val clean = raw.trim().removePrefix("-").removePrefix("*").trim()
        if (clean.isEmpty()) return null
        val sep = listOf("：", ":", "——", "-", "（").firstOrNull { clean.contains(it) }
        return if (sep != null) {
            val name = clean.substringBefore(sep).trim()
            val role = clean.substringAfter(sep).trim().removeSuffix("）")
            if (name.isNotEmpty()) AdventureNpc(name, role) else null
        } else {
            AdventureNpc(clean.take(10), "")
        }
    }

    private fun parseTitledPair(raw: String): Pair<String, String>? {
        val clean = raw.trim().removePrefix("-").removePrefix("*").trim()
        if (clean.isEmpty()) return null
        val sep = listOf("：", ":", "——", "-").firstOrNull { clean.contains(it) }
        return if (sep != null) {
            clean.substringBefore(sep).trim() to clean.substringAfter(sep).trim()
        } else {
            clean to clean
        }
    }

    private fun parseEndingLine(raw: String): Triple<String, String, Boolean>? {
        val pair = parseTitledPair(raw) ?: return null
        val hidden = pair.first.contains("隐藏") || pair.second.contains("隐藏")
        return Triple(pair.first, pair.second, hidden)
    }

    fun matchGenre(label: String): AdventureGenre {
        val clean = label.trim()
        if (clean.isEmpty()) return AdventureGenre.CUSTOM
        return AdventureGenre.entries.firstOrNull {
            it.defaultLabel == clean || it.name.equals(clean, ignoreCase = true)
        } ?: AdventureGenre.CUSTOM
    }

    private fun sanitizeImported(blueprint: AdventureBlueprint): AdventureBlueprint? {
        val clean = blueprint.forCustomImport() ?: return null
        val palette = listOf(0xFFE8D5BE, 0xFFCDE0C8, 0xFFC6D8EE, 0xFFE3D5F0, 0xFFF1D4DC, 0xFFF5D8A0)
        val color = if (clean.spineColorHex != 0L) clean.spineColorHex
        else palette[Math.floorMod(clean.title.hashCode(), palette.size)]
        return clean.copy(
            spineColorHex = color,
            createdAt = clean.createdAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
        )
    }

    /** 用一句话脑洞请模型生成符合菱形微剧本规格的标准 JSON。 */
    fun aiGeneratorSystemPrompt(): String = """
        你是一位擅长「脑洞微小说」的互动短篇编剧。请根据用户的脑洞想法，生成一部可供双人（用户与熟悉同行角色）游玩 15～30 分钟的菱形微剧本。
        严格遵守以下规模：
        - 故事背景 background：100～300 字，强反差、画面感足，自然说明两人如何一起卷入；
        - 登场 NPC npcs：0～3 人，名字必须简短好记（如老周、小陈、阿婆、阿明），禁止冗长外文名；
        - 主要场景 scenes：2～5 个；
        - 剧情节点 nodes：严格构成菱形结构：
          1 个 OPENING（id="opening"）→ 1 个 EXPLORE（id="explore", parentIds=["opening"]）→ 2～3 个 BRANCH（id="branch_a"/"branch_b", parentIds=["explore"]）→ 1 个 CORE_EVENT（id="core_event", parentIds=各分支id）→ 3 个 ENDING（含 2 个常规结局 "ending_a"/"ending_b" 与 1 个 isHidden=true 的隐藏结局 "ending_hidden"，parentIds=["core_event"]）。
        只输出合法 JSON 对象，不要附加任何解释或 Markdown 代码块，字段名：
        {"genreLabel":"","title":"","hook":"","background":"","goal":"","firstStepExample":"","npcs":[{"name":"","role":""}],"scenes":[""],"nodes":[{"id":"","kind":"OPENING|EXPLORE|BRANCH|CORE_EVENT|ENDING","title":"","summary":"","parentIds":[],"isHidden":false,"triggerHint":""}],"homeTitle":"","ticketFooter":""}
    """.trimIndent()

    fun parseAiGenerated(raw: String): AdventureBlueprint? =
        parseImported(raw).firstOrNull()
}
