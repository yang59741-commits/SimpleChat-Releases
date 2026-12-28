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
     * 4. 内置情绪词精确命中
     * 5. 分组名包含命中 & 内置情绪词包含命中（更长更具体的词、越靠近输入末尾越靠前）
     * 6. 自制贴纸 `sceneHint` 命中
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
        if (query.isEmpty()) return emptyList()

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
        private const val SCORE_EXACT_SCENE_HINT = 240_000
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

                // 2) 内置贴纸中英情绪/场景同义词 + 单字精确触发词
                BUILT_IN_KEYWORDS[sticker.id]?.let { keywords ->
                    for (kw in keywords) {
                        val normKw = normalizeTerm(kw)
                        if (normKw.isEmpty() || normKw == normLabel || normKw == normEnglish) continue
                        addExact(normKw, index, SCORE_EXACT_KEYWORD + normKw.length * 100)
                        addTerm(normKw, TermKind.KEYWORD, index)
                    }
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
                exactMap = exactMap,
                charBuckets = bucketBuilder,
            )
        }

        private data class TermKey(val text: String, val kind: TermKind)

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

        /** 内置贴纸的中英情绪、Emoji 与日常高频触发词（构建期一次性规范化进倒排桶）。 */
        private val BUILT_IN_KEYWORDS: Map<String, List<String>> = mapOf(
            "alie_hug" to listOf(
                "拥抱", "求抱抱", "求抱", "抱一下", "抱一个", "抱住", "抱紧", "贴贴", "安慰",
                "辛苦了", "辛苦啦", "别难过", "心疼", "暖心", "想抱", "来抱", "温暖", "撑不住",
                "hugs", "cuddle", "embrace", "comfort", "hold me", "there there", "🫂",
            ),
            "alie_happy" to listOf(
                "高兴", "快乐", "哈哈", "哈哈哈", "嘿嘿", "嘻嘻", "笑死", "好耶",
                "太好了", "真好", "愉快", "欢乐", "美滋滋", "元气", "大笑", "太棒",
                "早安", "你好", "哈喽", "生日快乐", "恭喜", "欢呼",
                "haha", "hahaha", "hehe", "lol", "lmao", "yay", "joy", "cheerful",
                "glad", "smile", "laugh", "hello", "hi", "hey", "awesome", "hooray",
                "😄", "😁", "😂", "🥳",
            ),
            "alie_pat" to listOf(
                "摸头", "摸摸", "拍拍", "顺毛", "乖乖", "好乖", "真乖", "安抚",
                "不哭", "没事的", "揉揉", "呼呼",
                "pat", "pat pat", "good job", "soothe", "gentle",
            ),
            "alie_cheer" to listOf(
                "加油呀", "打气", "冲鸭", "冲呀", "冲冲冲", "奥利给", "你可以", "你能行", "撑腰", "鼓励",
                "必胜", "好运", "努力", "拼了", "太棒了", "真棒", "好棒", "厉害", "绝了", "棒棒", "干巴爹",
                "cheer", "go for it", "you got this", "fighting", "awesome",
                "bravo", "good luck", "lets go", "let's go", "woohoo", "💪", "🎉",
            ),
            "alie_confused" to listOf(
                "困惑", "问号", "什么情况", "什么意思", "啥意思", "怎么回事", "不懂", "没懂", "不明白", "搞不懂",
                "奇怪", "迷茫", "懵了", "懵", "歪头", "为什么", "为啥", "真的吗", "啊这", "啥", "？？？", "???", "??",
                "confused", "huh", "what", "why", "weird", "strange", "wtf", "wait what", "question", "dunno", "idk", "❓",
            ),
            "alie_smug" to listOf(
                "骄傲", "哼哼", "厉害吧", "小意思", "洒洒水", "那必须", "那是当然", "那当然",
                "轻松", "拿捏", "稳了", "自信", "机智", "聪明", "夸我", "显摆",
                "proud", "heh", "ez", "easy", "nailed it", "cool", "flex", "boss", "clever", "genius", "😏", "😎",
            ),
            "alie_shy" to listOf(
                "脸红", "不好意思", "羞羞", "羞涩", "捂脸", "腼腆", "哎呀", "社恐",
                "讨厌啦", "过奖", "哪里哪里",
                "blush", "blushing", "bashful", "embarrassed", "flustered", "aww", "uwu", "😳", "🫣",
            ),
            "alie_sweat" to listOf(
                "尴尬", "无语", "擦汗", "冷汗", "出汗", "汗颜", "社死", "赔笑", "救命", "绷不住",
                "麻了", "离谱", "完蛋", "糟糕", "失策", "翻车", "挠头", "抱歉", "对不起", "头大", "emmm", "emm",
                "sweat", "sweating", "oops", "uh oh", "yikes", "cringe", "oof", "whew", "phew", "bruh", "sorry", "😅", "😰",
            ),
            "alie_sad" to listOf(
                "难过", "伤心", "呜呜", "呜呜呜", "想哭", "哭了", "大哭", "哭哭",
                "好惨", "太惨", "惨了", "泪目", "破防", "失落", "沮丧", "不开心", "不高兴", "心碎",
                "不太开心", "不太高兴", "不快乐", "高兴不起来", "开心不起来",
                "可怜", "emo", "难受", "求安慰", "郁闷", "酸了", "扎心", "蓝瘦", "嘤嘤",
                "sad", "cry", "crying", "sob", "upset", "lonely",
                "depressed", "pout", "tears", "sigh", "qaq", "😢", "😭", "🥺",
            ),
            "alie_shock" to listOf(
                "惊讶", "惊呆", "天呐", "天哪", "我的天", "卧槽", "我靠", "我天", "哇塞", "哇哦", "哇噻", "不会吧",
                "真的假的", "吓死了", "吓我一跳", "惊了", "离大谱", "居然", "竟然", "吃惊", "不可思议", "好家伙", "炸裂",
                "shock", "omg", "wow", "whoa", "surprised", "no way", "stunned", "jaw drop", "😱", "🤯", "😲",
            ),
            "alie_angry" to listOf(
                "好凶", "凶巴巴", "生气", "气死了", "气死", "好气", "讨厌", "火大",
                "抓狂", "暴躁", "烦死了", "好烦", "太烦", "烦躁", "愤怒", "咬你", "揍你", "不理你", "坏蛋", "过分", "炸毛",
                "angry", "mad", "grr", "hmph", "annoyed", "furious", "rage", "ugh", "pissed", "😡", "😠", "😤",
            ),
            "alie_love" to listOf(
                "爱你", "爱了", "好爱", "超爱", "最爱", "比心", "心动", "贴贴",
                "可爱", "好可爱", "太可爱", "么么哒", "么么", "亲亲", "星星眼",
                "表白", "喜欢你", "真甜", "甜甜", "心心", "谢谢", "谢谢你", "感谢", "多谢", "宝贝",
                "love you", "heart", "cute", "adorable", "crush", "xoxo", "kiss", "sweet", "lovely",
                "thanks", "thank you", "thx", "❤️", "❤", "🥰", "😍", "💕",
            ),
            "alie_sleepy" to listOf(
                "好困", "困了", "困死", "太困", "犯困", "睡觉", "想睡", "睡了",
                "去睡", "熬夜", "打哈欠", "哈欠", "好累", "累了", "累死",
                "休息", "歇会", "躺平", "早点睡", "午睡", "安安",
                "goodnight", "nighty", "gn", "sleepy", "tired", "sleep", "nap",
                "zzz", "yawn", "bedtime", "exhausted", "drowsy", "😴", "🥱", "🌙",
            ),
            "alie_thinking" to listOf(
                "想想", "想一下", "我想想", "想一想", "琢磨", "寻思", "考虑", "研究", "分析",
                "沉思", "思索", "小本本", "记下来", "让我想想", "让我想", "有道理", "原来如此", "细想",
                "think", "hmm", "hmmm", "wonder", "wondering", "ponder", "consider", "curious",
                "let me think", "interesting", "🤔",
            ),
            "alie_ok" to listOf(
                "好的", "好嘞", "好滴", "好哒", "没问题", "可以", "明白", "知道了",
                "了解", "点赞", "超赞", "太赞", "成交", "安排", "okok", "ojbk",
                "遵命", "行吧", "妥妥的", "搞定", "完成", "好的呢", "记住了",
                "ok", "okay", "okey", "roger", "copy", "sure", "deal", "alright", "noted",
                "done", "thumbs up", "nice", "yep", "yup", "👌", "👍",
            ),
            "alie_eat" to listOf(
                "吃饭", "开饭", "恰饭", "饿了", "好饿", "饿死",
                "好吃", "美味", "真香", "馋了", "好馋", "美食", "早饭", "早餐",
                "午饭", "午餐", "晚饭", "晚餐", "宵夜", "夜宵", "外卖",
                "奶茶", "咖啡", "火锅", "烧烤", "零食", "炫饭", "想吃", "吃什么", "吃啥", "投喂",
                "eat", "eating", "food", "hungry", "starving", "yummy", "yum",
                "delicious", "dinner", "lunch", "breakfast", "snack", "coffee", "foodie",
                "🍜", "🍚", "🍔", "☕",
            ),
            "alie_mischief" to listOf("坏笑", "搞怪", "捣蛋", "恶作剧", "prank", "mischievous", "😏"),
            "alie_silly" to listOf("笨蛋", "小笨蛋", "傻乎乎", "呆呆", "goofy", "silly goose", "🤪"),
            "alie_proud" to listOf("墨镜", "耍帅", "帅气", "酷酷", "sunglasses", "looking cool", "😎"),
            "alie_bashful" to listOf("扭捏", "不好意思", "对手指", "羞答答", "embarrassed", "shyly", "👉👈"),
            "alie_bonk" to listOf("敲脑袋", "敲一下", "敲敲头", "脑瓜崩", "head bonk", "boop", "🔨"),
            "alie_defeat" to listOf("输惨", "输了", "失败了", "一败涂地", "defeat", "i lost", "🌧️"),
            "alie_xmas_hug" to listOf("圣诞节", "圣诞快乐", "圣诞拥抱", "xmas hug", "christmas", "🎄"),
            "alie_xmas_heart" to listOf("圣诞爱心", "圣诞快乐", "圣诞节", "xmas heart", "christmas", "🎅"),
            "alie_delighted" to listOf("乐滋滋", "心里美", "喜滋滋", "美滋滋的", "delight", "bliss", "🥰"),
        )
    }
}

/** 顶层便捷入口，等价于 [StickerCatalogIndex.buildRecentRank]。 */
fun buildRecentRank(recentIds: List<String>): Map<String, Int> =
    StickerCatalogIndex.buildRecentRank(recentIds)
