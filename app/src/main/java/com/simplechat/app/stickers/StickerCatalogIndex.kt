package com.simplechat.app.stickers

import java.util.Locale

/**
 * 贴纸目录与检索快照索引（纯 JVM、不可变、线程安全）。
 *
 * 仅在贴纸目录变化（[AlieStickers.setCustomStickers]）时构建一次，同时服务两个热路径：
 * 1. **表情面板分组切换**：[customByGroup] / [stickersForGroup] 提供 O(1) 分组查表，避免切组时重复遍历过滤。
 * 2. **输入框表情联想（≤ 15 字）**：通过预规范化的 [exactMap]、[groupNameMap] 与首字符倒排桶 [charBuckets]，
 *    在按键时仅扫描输入中实际出现字符对应的极小词桶（无正则、无全库扫描、未命中时零临时集合分配），
 *    同时支持按自制分组名（如「摸鱼」「猫猫」）直接召回对应分组下的贴纸。
 */
class StickerCatalogIndex private constructor(
    private val all: List<AlieSticker>,
    val builtIn: List<AlieSticker>,
    val customAll: List<AlieSticker>,
    val customByGroup: Map<String, List<AlieSticker>>,
    val groupNameMap: Map<String, List<AlieSticker>>,
    private val customNameBuckets: Map<Char, List<Int>>,
    private val exactMap: Map<String, List<IndexedMatch>>,
    private val charBuckets: Map<Char, List<IndexedTerm>>,
) {
    /** O(1) 返回指定分组名下的自制贴纸（`""` 表示未分组）。 */
    fun stickersForGroup(groupName: String): List<AlieSticker> {
        customByGroup[groupName]?.let { return it }
        if (groupName.isNotEmpty() && (groupName.first().isWhitespace() || groupName.last().isWhitespace())) {
            return customByGroup[groupName.trim()].orEmpty()
        }
        return emptyList()
    }

    /**
     * 基于预构建倒排索引的低分配表情联想检索。
     *
     * 排序优先级（由高到低）：
     * 1. 标签精确命中（中文名 / 英文名）
     * 2. 分组名精确命中
     * 3. 标签包含命中 / 标签前缀命中
     * 4. 自制场景词和情绪词精确命中
     * 5. 分组名包含命中 & 内置情绪词包含命中（更长更具体的词、越靠近输入末尾越靠前）
     * 6. 自制贴纸场景词包含命中，其余词项都未命中时查找名称中间的汉字
     * 同分时按 [recentRank]（预构建 Map，O(1) 查表）升序，再按目录顺序升序。
     */
    fun suggest(
        rawQuery: String,
        recentRank: Map<String, Int> = emptyMap(),
        maxResults: Int = DEFAULT_MAX_SUGGESTIONS,
        maxQueryCodePoints: Int = DEFAULT_MAX_QUERY_CODE_POINTS,
    ): List<AlieSticker> {
        if (maxResults <= 0 || rawQuery.isBlank()) return emptyList()
        if (rawQuery.codePointCount(0, rawQuery.length) > maxQueryCodePoints) return emptyList()

        val query = normalizeTerm(rawQuery)
        if (query.isEmpty() || '\n' in query || "://" in query || query.startsWith('/')) return emptyList()

        var bestScores: HashMap<Int, Int>? = null
        fun record(stickerIndex: Int, score: Int) {
            val map = bestScores ?: HashMap<Int, Int>(8).also { bestScores = it }
            val existing = map[stickerIndex]
            if (existing == null || score > existing) {
                map[stickerIndex] = score
            }
        }

        // 1) O(1) 精确命中（精确标签 / 精确分组 / 精确内置关键词 / 精确 sceneHint 词项）
        exactMap[query]?.let { matches ->
            for (i in matches.indices) {
                val match = matches[i]
                record(match.stickerIndex, match.score)
            }
        }

        // 2) 首字符倒排桶扫描：仅检查输入文本实际出现的字符（长度 ≤ maxQueryCodePoints）
        val queryLen = query.length
        val allowPrefix = queryLen >= MIN_PREFIX_LENGTH &&
            (queryLen >= MIN_ASCII_PREFIX_LENGTH || !isAsciiOnly(query))
        var lastAsciiStart = -1
        if (queryLen > 0 && isAsciiWordChar(query[queryLen - 1])) {
            var s = queryLen - 1
            while (s > 0 && isAsciiWordChar(query[s - 1])) s--
            if (queryLen - s >= MIN_ASCII_PREFIX_LENGTH) {
                lastAsciiStart = s
            }
        }
        for (pos in 0 until queryLen) {
            val bucket = charBuckets[query[pos]] ?: continue
            for (b in bucket.indices) {
                val term = bucket[b]
                val termText = term.text
                val termLen = termText.length

                // 2a) 输入包含词项（子串匹配；起止若为 ASCII 字母/数字则校验词边界，防 "book" 误命中 "ok" 或 "主题组1" 误命中 "主题组12"）
                if (pos + termLen <= queryLen && query.regionMatches(pos, termText, 0, termLen)) {
                    val end = pos + termLen
                    val leftOk = !term.startsAsciiWord || pos == 0 || !isAsciiWordChar(query[pos - 1])
                    val rightOk = !term.endsAsciiWord || end == queryLen || !isAsciiWordChar(query[end])
                    if (leftOk && rightOk && !isExcludedContextMatch(termText, query, pos, end)) {
                        val score = containsScore(term.kind, termLen, end)
                        val indices = term.stickerIndices
                        for (k in indices.indices) {
                            record(indices[k], score)
                        }
                    }
                }

                // 2b) 中文标签或组名可用两字前缀。英文沿用下方的三字母门槛，完整短词仍可精确命中。
                if (pos == 0 && allowPrefix &&
                    term.supportsPrefix &&
                    queryLen < termLen &&
                    termText.regionMatches(0, query, 0, queryLen)
                ) {
                    val score = prefixScore(term.kind, queryLen)
                    val indices = term.stickerIndices
                    for (k in indices.indices) {
                        record(indices[k], score)
                    }
                }

                // 2c) 末尾英文单词前缀匹配（至少 3 个 ASCII 字母，如 "hap" / "so sleep"）
                if (pos == lastAsciiStart &&
                    term.startsAsciiWord &&
                    (queryLen - pos) < termLen &&
                    termText.regionMatches(0, query, pos, queryLen - pos) &&
                    !isExcludedContextMatch(termText, query, pos, queryLen)
                ) {
                    val prefixLen = queryLen - pos
                    val score = asciiWordPrefixScore(term.kind, prefixLen)
                    val indices = term.stickerIndices
                    for (k in indices.indices) {
                        record(indices[k], score)
                    }
                }
            }
        }

        // 词表以外的短语也可以从自制名称中间查找。只查首字命中桶，跳过单字和英文碎片。
        if (bestScores == null && queryLen >= 2 && query.all { it in '\u4e00'..'\u9fff' }) {
            for (index in customNameBuckets[query.first()].orEmpty()) {
                val sticker = all[index]
                if (query in sticker.label || query in sticker.englishLabel || query in sticker.group) record(index, 1)
            }
        }
        val scores = bestScores ?: return emptyList()
        if (scores.size == 1) {
            val onlyIndex = scores.keys.first()
            return listOf(all[onlyIndex])
        }

        val ranked = ArrayList<Int>(scores.size)
        for (idx in scores.keys) {
            ranked.add(idx)
        }
        ranked.sortWith { a, b ->
            val scoreCmp = scores.getValue(b).compareTo(scores.getValue(a))
            if (scoreCmp != 0) return@sortWith scoreCmp
            val rankA = recentRank[all[a].id] ?: Int.MAX_VALUE
            val rankB = recentRank[all[b].id] ?: Int.MAX_VALUE
            val recentCmp = rankA.compareTo(rankB)
            if (recentCmp != 0) return@sortWith recentCmp
            a.compareTo(b)
        }

        val limit = minOf(maxResults, ranked.size)
        val result = ArrayList<AlieSticker>(limit)
        for (i in 0 until limit) {
            result.add(all[ranked[i]])
        }
        return result
    }

    internal enum class TermKind {
        LABEL,
        GROUP,
        GROUP_TOKEN,
        KEYWORD,
        SCENE_HINT,
    }

    internal class IndexedMatch(
        val stickerIndex: Int,
        val score: Int,
    )

    internal class IndexedTerm(
        val text: String,
        val kind: TermKind,
        val startsAsciiWord: Boolean,
        val endsAsciiWord: Boolean,
        val stickerIndices: IntArray,
    ) {
        val supportsPrefix: Boolean get() = kind == TermKind.LABEL || kind == TermKind.GROUP
    }

    companion object {
        const val DEFAULT_MAX_SUGGESTIONS: Int = 6
        const val DEFAULT_MAX_QUERY_CODE_POINTS: Int = 15

        private const val MIN_PREFIX_LENGTH = 2
        private const val MIN_ASCII_PREFIX_LENGTH = 3

        private const val SCORE_EXACT_LABEL = 600_000
        private const val SCORE_EXACT_GROUP = 520_000
        private const val SCORE_LABEL_CONTAINS = 480_000
        private const val SCORE_LABEL_PREFIX = 440_000
        private const val SCORE_EXACT_KEYWORD = 420_000
        private const val SCORE_GROUP_CONTAINS = 360_000
        private const val SCORE_KEYWORD_CONTAINS = 350_000
        private const val SCORE_GROUP_PREFIX = 330_000
        private const val SCORE_GROUP_TOKEN = 310_000
        private const val SCORE_ASCII_PREFIX = 280_000
        private const val SCORE_EXACT_SCENE_HINT = 430_000
        private const val SCORE_SCENE_HINT_CONTAINS = 200_000

        /** 预构建「贴纸 ID → 最近使用位次」映射，供 Compose 通过 `remember(recentStickerIds)` 复用。 */
        fun buildRecentRank(recentIds: List<String>): Map<String, Int> {
            if (recentIds.isEmpty()) return emptyMap()
            val map = HashMap<String, Int>(recentIds.size * 2)
            for (i in recentIds.indices) {
                map.putIfAbsent(recentIds[i], i)
            }
            return map
        }

        /** 按给定完整贴纸列表（内置 + 自制）一次性构建不可变检索与分组快照。 */
        fun build(stickers: List<AlieSticker>): StickerCatalogIndex {
            val seenIds = HashSet<String>(stickers.size * 2)
            val allList = ArrayList<AlieSticker>(stickers.size)
            for (s in stickers) {
                if (seenIds.add(s.id)) allList.add(s)
            }
            val builtInList = ArrayList<AlieSticker>()
            val customList = ArrayList<AlieSticker>()
            val byGroupBuilder = LinkedHashMap<String, MutableList<AlieSticker>>()
            val normGroupStickers = LinkedHashMap<String, MutableList<AlieSticker>>()
            val normGroupIndices = LinkedHashMap<String, MutableList<Int>>()

            val customNames = mutableMapOf<Char, MutableList<Int>>()
            val exactBuilder = HashMap<String, LinkedHashMap<Int, Int>>()
            val termBuilder = LinkedHashMap<TermKey, MutableList<Int>>()

            fun addExact(term: String, stickerIndex: Int, score: Int) {
                if (term.isEmpty()) return
                val perSticker = exactBuilder.getOrPut(term) { LinkedHashMap() }
                val prev = perSticker[stickerIndex]
                if (prev == null || score > prev) {
                    perSticker[stickerIndex] = score
                }
            }

            fun addTerm(term: String, kind: TermKind, stickerIndex: Int) {
                if (term.isEmpty()) return
                val list = termBuilder.getOrPut(TermKey(term, kind)) { ArrayList(2) }
                // 同一贴纸的标签和场景词连续加入。分组词先去重、组间成员互斥，无需遍历整个桶。
                if (list.lastOrNull() != stickerIndex) list.add(stickerIndex)
            }

            for (index in allList.indices) {
                val sticker = allList[index]
                if (sticker.isCustom) {
                    customList.add(sticker)
                    val trimmedGroup = sticker.group.trim()
                    byGroupBuilder.getOrPut(trimmedGroup) { ArrayList() }.add(sticker)
                    if (trimmedGroup.isNotEmpty()) {
                        val normGroup = normalizeTerm(trimmedGroup)
                        if (normGroup.isNotEmpty()) {
                            normGroupStickers.getOrPut(normGroup) { ArrayList() }.add(sticker)
                            normGroupIndices.getOrPut(normGroup) { ArrayList() }.add(index)
                        }
                    }
                } else {
                    builtInList.add(sticker)
                }

                // 1) 主标签与英文标签
                val normLabel = normalizeTerm(sticker.label)
                if (normLabel.isNotEmpty()) {
                    addExact(normLabel, index, SCORE_EXACT_LABEL)
                    addTerm(normLabel, TermKind.LABEL, index)
                }
                val normEnglish = normalizeTerm(sticker.englishLabel)
                if (normEnglish.isNotEmpty() && normEnglish != normLabel) {
                    addExact(normEnglish, index, SCORE_EXACT_LABEL)
                    addTerm(normEnglish, TermKind.LABEL, index)
                }

                // 2) 自制名称与分组在建索引时展开同义词，不把分组、联想词传给模型。
                val keywords = if (sticker.isCustom) {
                    val names = setOf(normLabel, normEnglish, normalizeTerm(sticker.group))
                    for (name in names) for (ch in name) {
                        if (ch !in '\u4e00'..'\u9fff') continue
                        val indices = customNames.getOrPut(ch) { mutableListOf() }
                        if (indices.lastOrNull() != index) indices.add(index)
                    }
                    customKeywords(names)
                } else BUILT_IN_KEYWORDS[sticker.id].orEmpty()
                for (kw in keywords) {
                    val normKw = normalizeTerm(kw)
                    if (normKw == normLabel || normKw == normEnglish) continue
                    if (sticker.isCustom && normKw.singleOrNull()?.isLetterOrDigit() == true) continue
                    val inName = normKw in normLabel || normKw in normEnglish
                    addExact(normKw, index, SCORE_EXACT_KEYWORD + normKw.length * 100 + if (inName) 1 else 0)
                    addTerm(normKw, TermKind.KEYWORD, index)
                }
                BUILT_IN_EXACT_ONLY[sticker.id]?.let { exactWords ->
                    for (kw in exactWords) {
                        val normKw = normalizeTerm(kw)
                        if (normKw.isEmpty() || normKw == normLabel || normKw == normEnglish) continue
                        addExact(normKw, index, SCORE_EXACT_KEYWORD + normKw.length * 100)
                    }
                }

                // 3) 自制贴纸的 sceneHint 分词
                if (sticker.sceneHint.isNotBlank()) {
                    val normFullHint = normalizeTerm(sticker.sceneHint)
                    val tokens = splitTokens(sticker.sceneHint)
                    if (normFullHint.isNotEmpty() && normFullHint.length <= 12) {
                        addExact(normFullHint, index, SCORE_EXACT_SCENE_HINT + normFullHint.length * 100)
                        if (tokens.size <= 1) {
                            addTerm(normFullHint, TermKind.SCENE_HINT, index)
                        }
                    }
                    for (token in tokens) {
                        val ascii = isAsciiOnly(token)
                        // 跳过单字母 ASCII 碎片；单字中文仅在整条提示只有一个词时保留
                        if (ascii && token.length < 2) continue
                        if (!ascii && token.length < 2 && tokens.size > 1) continue
                        addExact(token, index, SCORE_EXACT_SCENE_HINT + token.length * 100)
                        addTerm(token, TermKind.SCENE_HINT, index)
                    }
                }
            }

            // 4) 分组级倒排：每个分组名仅注册一条词项，避免同组多张贴纸重复建项
            for ((normGroup, indices) in normGroupIndices) {
                for (i in indices.indices) {
                    val stickerIndex = indices[i]
                    addExact(normGroup, stickerIndex, SCORE_EXACT_GROUP)
                    addTerm(normGroup, TermKind.GROUP, stickerIndex)
                }
                val groupTokens = splitTokens(normGroup)
                if (groupTokens.size > 1) {
                    for (token in groupTokens.distinct()) {
                        if (token == normGroup || token.length < 2) continue
                        for (i in indices.indices) {
                            val stickerIndex = indices[i]
                            addExact(token, stickerIndex, SCORE_GROUP_TOKEN + token.length * 100)
                            addTerm(token, TermKind.GROUP_TOKEN, stickerIndex)
                        }
                    }
                }
            }

            val exactMap = HashMap<String, List<IndexedMatch>>(exactBuilder.size * 2)
            for ((term, perSticker) in exactBuilder) {
                val list = ArrayList<IndexedMatch>(perSticker.size)
                for ((stickerIndex, score) in perSticker) {
                    list.add(IndexedMatch(stickerIndex, score))
                }
                exactMap[term] = list
            }

            val bucketBuilder = HashMap<Char, MutableList<IndexedTerm>>()
            for ((key, indices) in termBuilder) {
                val arr = IntArray(indices.size) { indices[it] }
                val indexedTerm = IndexedTerm(
                    text = key.text,
                    kind = key.kind,
                    startsAsciiWord = isAsciiWordChar(key.text[0]),
                    endsAsciiWord = isAsciiWordChar(key.text[key.text.lastIndex]),
                    stickerIndices = arr,
                )
                bucketBuilder.getOrPut(key.text[0]) { ArrayList() }.add(indexedTerm)
            }

            val customByGroupImmutable = LinkedHashMap<String, List<AlieSticker>>(byGroupBuilder.size)
            for ((k, v) in byGroupBuilder) {
                customByGroupImmutable[k] = v.toList()
            }
            val groupNameMapImmutable = LinkedHashMap<String, List<AlieSticker>>(normGroupStickers.size)
            for ((k, v) in normGroupStickers) {
                groupNameMapImmutable[k] = v.toList()
            }

            return StickerCatalogIndex(
                all = allList,
                builtIn = builtInList,
                customAll = customList,
                customByGroup = customByGroupImmutable,
                groupNameMap = groupNameMapImmutable,
                customNameBuckets = customNames,
                exactMap = exactMap,
                charBuckets = bucketBuilder,
            )
        }

        private data class TermKey(val text: String, val kind: TermKind)

        private fun customKeywords(names: Set<String>): Set<String> = buildSet {
            for (raw in names) {
                val name = raw.take(40)
                for (start in name.indices) {
                    if (start > 0 && isAsciiWordChar(name[start - 1]) && isAsciiWordChar(name[start])) continue
                    val limit = minOf(name.length, start + DEFAULT_MAX_QUERY_CODE_POINTS)
                    for (end in start + 1..limit) {
                        if (end < name.length && isAsciiWordChar(name[end - 1]) && isAsciiWordChar(name[end])) continue
                        val word = name.substring(start, end)
                        val related = relatedStickerWords[word] ?: continue
                        if (!isExcludedContextMatch(word, name, start, end)) addAll(related)
                    }
                }
            }
        }

        private fun containsScore(kind: TermKind, termLen: Int, endPos: Int): Int {
            val base = when (kind) {
                TermKind.LABEL -> SCORE_LABEL_CONTAINS
                TermKind.GROUP -> SCORE_GROUP_CONTAINS
                TermKind.KEYWORD -> SCORE_KEYWORD_CONTAINS
                TermKind.GROUP_TOKEN -> SCORE_GROUP_TOKEN
                TermKind.SCENE_HINT -> SCORE_SCENE_HINT_CONTAINS
            }
            return base + termLen * 100 + endPos * 10
        }

        private fun prefixScore(kind: TermKind, queryLen: Int): Int {
            val base = when (kind) {
                TermKind.LABEL -> SCORE_LABEL_PREFIX
                TermKind.GROUP -> SCORE_GROUP_PREFIX
                else -> SCORE_SCENE_HINT_CONTAINS
            }
            return base + queryLen * 100
        }

        private fun asciiWordPrefixScore(kind: TermKind, prefixLen: Int): Int {
            val base = when (kind) {
                TermKind.LABEL -> SCORE_LABEL_PREFIX
                TermKind.GROUP -> SCORE_GROUP_PREFIX
                TermKind.KEYWORD -> SCORE_ASCII_PREFIX
                else -> SCORE_SCENE_HINT_CONTAINS
            }
            return base + prefixLen * 100
        }

        private fun normalizeTerm(raw: String): String =
            raw.trim().lowercase(Locale.ROOT)

        private val negationPrefixes = listOf("不", "不太", "不怎么", "不再", "没那么", "并非")
        private val englishNegations = listOf("not ", "not very ", "not so ", "don't ", "don’t ")

        /** 只看紧邻情绪词的否定，保留同一句里其他独立的正向表达和自定义标签。 */
        private fun isExcludedContextMatch(
            termText: String,
            query: String,
            pos: Int,
            end: Int,
        ): Boolean = when (termText) {
            "开心", "高兴", "快乐", "愉快", "喜欢", "喜欢你", "爱你", "可爱", "心动" ->
                query.startsWith("不起来", end) ||
                    negationPrefixes.any { query.startsWith(it, pos - it.length) }
            "happy", "joy", "glad", "love", "love you", "cute" -> englishNegations.any { prefix ->
                val start = pos - prefix.length
                query.startsWith(prefix, start) && (start == 0 || !isAsciiWordChar(query[start - 1]))
            }
            "好困", "太困" -> end < query.length &&
                (query[end] == '难' || query[end] == '扰' || query[end] == '惑')
            else -> false
        }

        private fun isAsciiOnly(text: String): Boolean {
            for (i in text.indices) {
                if (text[i].code > 0x7F) return false
            }
            return true
        }

        private fun isAsciiWordChar(ch: Char): Boolean =
            ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9'

        private fun isTokenDelimiter(ch: Char): Boolean =
            ch.isWhitespace() || ch in ",，、。.;；·/|｜!！?？()（）-_:：~～\"'「」【】[]+"

        private fun splitTokens(raw: String): List<String> {
            val out = ArrayList<String>(4)
            var start = -1
            for (i in raw.indices) {
                val ch = raw[i]
                if (isTokenDelimiter(ch)) {
                    if (start >= 0) {
                        out.add(raw.substring(start, i).lowercase(Locale.ROOT))
                        start = -1
                    }
                } else if (start < 0) {
                    start = i
                }
            }
            if (start >= 0) {
                out.add(raw.substring(start).lowercase(Locale.ROOT))
            }
            return out
        }

        /** 仅精确输入单字时触发，防止普通长句里的普通字误触（如「好困难」「麻烦帮我」）。 */
        private val BUILT_IN_EXACT_ONLY: Map<String, List<String>> = mapOf(
            "alie_hug" to listOf("抱"),
            "alie_sigh" to listOf("唉"),
            "alie_happy" to listOf("耶", "爽", "乐"),
            "alie_pat" to listOf("乖"),
            "alie_cheer" to listOf("赞", "冲", "棒"),
            "alie_shy" to listOf("羞"),
            "alie_sweat" to listOf("汗"),
            "alie_sad" to listOf("哭", "惨"),
            "alie_shock" to listOf("哇"),
            "alie_angry" to listOf("凶", "哼", "怒", "滚"),
            "alie_love" to listOf("爱"),
            "alie_sleepy" to listOf("困", "睡"),
            "alie_ok" to listOf("行", "妥", "懂"),
            "alie_eat" to listOf("饿", "馋"),
        )
    }
}

/** 顶层便捷入口，等价于 [StickerCatalogIndex.buildRecentRank]。 */
fun buildRecentRank(recentIds: List<String>): Map<String, Int> =
    StickerCatalogIndex.buildRecentRank(recentIds)
